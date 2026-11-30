package com.example.dpc

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.os.SystemClock
import android.os.UserManager
import android.telecom.TelecomManager
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.crypto.DeviceKeystoreManager
import com.example.crypto.PairingTokenParser
import com.example.kiosk.KioskLockoutActivity
import com.example.model.EnrollmentMetadata
import com.example.model.LockState
import com.example.model.OfflineDeadlineState
import com.example.storage.DirectBootSecureStore
import com.example.worker.DeviceCheckInWorker
import com.example.worker.OfflineAutoLockWatchdogWorker
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.tasks.await

object DpcController {

  private const val TAG = "DpcController"
  const val ACTION_CLOSE_KIOSK = "com.example.action.CLOSE_KIOSK"
  private const val WORK_WATCHDOG_NAME = "z3x_offline_autolock_watchdog"
  private const val WORK_CHECKIN_NAME = "z3x_immediate_checkin"
  private const val WORK_PERIODIC_CHECKIN_NAME = "z3x_periodic_checkin"
  private const val ALARM_REQ_ELAPSED = 7101
  private const val ALARM_REQ_RTC = 7102

  fun adminComponent(context: Context): ComponentName =
    ComponentName(context.applicationContext, FinGuardDeviceAdminReceiver::class.java)

  fun isDeviceOwnerActive(context: Context): Boolean {
    val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return false
    return runCatching { dpm.isDeviceOwnerApp(context.packageName) }.getOrDefault(false)
  }

  fun enrollFromPairingToken(context: Context, rawToken: String): Result<EnrollmentMetadata> {
    val normalizedToken =
      rawToken.trim().let {
        if (it.startsWith("z3x1:", ignoreCase = true)) "Z3X1:" + it.substring(5) else it
      }
    val now = System.currentTimeMillis()
    return when (val parsed = PairingTokenParser.parseAndVerify(normalizedToken, now)) {
      is PairingTokenParser.ParseResult.Failure -> Result.failure(IllegalArgumentException(parsed.reason))
      is PairingTokenParser.ParseResult.Success -> {
        val fingerprint = DeviceKeystoreManager.ensureSigningKeyPairAndGetFingerprint()
        val enriched = parsed.enrollment.copy(publicKeyFingerprint = fingerprint)
        val store = DirectBootSecureStore.getInstance(context)
        store.saveEnrollment(enriched, LockState.ACTIVE_UNLOCKED)
        store.appendAuditLog(
          eventType = "ENROLL_TOKEN",
          summary = "Enrolled contract ${enriched.contractId} (${enriched.deviceId})",
          verified = true,
          nowEpochMs = now,
        )
        applyBaselineProtections(context)
        schedulePeriodicWatchdog(context)
        triggerImmediateCheckIn(context)
        Result.success(enriched)
      }
    }
  }

  suspend fun enrollFromShortPairingCode(
    context: Context,
    rawCode: String,
  ): Result<EnrollmentMetadata> {
    val code = rawCode.trim().uppercase()
    if (!code.matches(Regex("^[A-Z0-9_-]{4,24}$"))) {
      return Result.failure(
        IllegalArgumentException(
          "Invalid input. Paste the full Z3X1:... signed pairing token from the portal (or scan the pairing QR)."
        )
      )
    }

    val store = DirectBootSecureStore.getInstance(context)
    val portalUrl = store.currentSnapshot().portalBaseUrl

    // 1. Try Portal HTTP pairing endpoint if Portal URL is configured.
    if (portalUrl.isNotBlank()) {
      val apiRes = com.example.network.PortalApiClient.resolvePairingCode(portalUrl, code)
      apiRes.getOrNull()?.let { json ->
        val token = json.optString("token", json.optString("pairingToken", "")).trim()
        if (token.startsWith("Z3X1:", ignoreCase = true)) {
          return enrollFromPairingToken(context, token)
        }
        val deviceId = json.optString("deviceId", "").trim()
        val ownerUid = json.optString("ownerUid", json.optString("userId", "")).trim()
        val contractId = json.optString("contractId", "").trim()
        if (deviceId.isNotBlank() && ownerUid.isNotBlank() && contractId.isNotBlank()) {
          return enrollFromResolvedFields(
            context = context,
            code = code,
            deviceId = deviceId,
            ownerUid = ownerUid,
            contractId = contractId,
            customerName = json.optString("customerName", ""),
            customerPhone = json.optString("customerPhone", ""),
            carePhone = json.optString("carePhone", json.optString("customerCarePhone", "")),
            lenderName = json.optString("lenderName", "Z3X Finance"),
            depositCents = json.optLong("depositCents", 0L),
            loanCents = json.optLong("loanCents", 0L),
            dailyCents = json.optLong("dailyCents", 0L),
            paidCents = json.optLong("paidCents", 0L),
          )
        }
      }
    }

    // 2. Try looking up pairing code in the portal's named Firestore database.
    try {
      val dbId = context.getString(com.example.R.string.portal_firestore_database_id)
      val firestore = com.google.firebase.firestore.FirebaseFirestore.getInstance(dbId)
      val queries =
        listOf(
          firestore.collection("devices").whereEqualTo("pairingCode", code).limit(1),
          firestore.collection("devices").whereEqualTo("code", code).limit(1),
        )
      for (q in queries) {
        val snap = q.get().await()
        val doc = snap.documents.firstOrNull()
        if (doc != null) {
          val token = (doc.getString("pairingToken") ?: doc.getString("token") ?: "").trim()
          if (token.startsWith("Z3X1:", ignoreCase = true)) {
            return enrollFromPairingToken(context, token)
          }
          val deviceId = (doc.getString("deviceId") ?: doc.id).trim()
          val ownerUid = (doc.getString("ownerUid") ?: doc.getString("userId") ?: "").trim()
          val contractId = (doc.getString("contractId") ?: code).trim()
          if (deviceId.isNotBlank() && ownerUid.isNotBlank()) {
            return enrollFromResolvedFields(
              context = context,
              code = code,
              deviceId = deviceId,
              ownerUid = ownerUid,
              contractId = contractId,
              customerName = doc.getString("customerName").orEmpty(),
              customerPhone = doc.getString("customerPhone").orEmpty(),
              carePhone =
                (doc.getString("carePhone") ?: doc.getString("customerCarePhone")).orEmpty(),
              lenderName = doc.getString("lenderName")?.ifBlank { "Z3X Finance" } ?: "Z3X Finance",
              depositCents = doc.getLong("depositCents") ?: 0L,
              loanCents = doc.getLong("loanCents") ?: 0L,
              dailyCents = doc.getLong("dailyCents") ?: 0L,
              paidCents = doc.getLong("paidCents") ?: 0L,
            )
          }
        }
      }
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Firestore pairing code lookup unavailable for $code: ${e.message}")
    }

    return Result.failure(
      IllegalArgumentException(
        "\"$code\" is a short pairing code and could not be resolved online. Paste the full signed \"Z3X1:...\" token from your Z3X Finance Portal (or scan the QR code)."
      )
    )
  }

  private fun enrollFromResolvedFields(
    context: Context,
    code: String,
    deviceId: String,
    ownerUid: String,
    contractId: String,
    customerName: String,
    customerPhone: String,
    carePhone: String,
    lenderName: String,
    depositCents: Long,
    loanCents: Long,
    dailyCents: Long,
    paidCents: Long,
  ): Result<EnrollmentMetadata> {
    val now = System.currentTimeMillis()
    val fingerprint = DeviceKeystoreManager.ensureSigningKeyPairAndGetFingerprint()
    val enrollment =
      EnrollmentMetadata(
        userId = ownerUid,
        deviceId = deviceId,
        contractId = contractId,
        customerName = customerName,
        customerPhone = customerPhone,
        customerCarePhone = carePhone,
        lenderName = lenderName.ifBlank { "Z3X Finance" },
        pairingCode = code,
        depositCents = depositCents,
        loanCents = loanCents,
        dailyCents = dailyCents,
        paidCents = paidCents,
        publicKeyFingerprint = fingerprint,
        enrolledAtEpochMs = now,
      )
    val store = DirectBootSecureStore.getInstance(context)
    store.saveEnrollment(enrollment, LockState.ACTIVE_UNLOCKED)
    store.appendAuditLog(
      eventType = "ENROLL_CODE",
      summary = "Enrolled contract $contractId via pairing code $code",
      verified = true,
      nowEpochMs = now,
    )
    applyBaselineProtections(context)
    schedulePeriodicWatchdog(context)
    triggerImmediateCheckIn(context)
    return Result.success(enrollment)
  }

  fun enrollFromProvisioningExtras(context: Context, extras: PersistableBundle?): Boolean {
    if (extras == null) return false
    val contractId = extras.getString("contract_id")?.trim().orEmpty()
    val pairingCode = extras.getString("pairing_code")?.trim().orEmpty()
    val lenderName = extras.getString("lender_name")?.trim().orEmpty().ifBlank { "Z3X Finance" }
    val carePhone = extras.getString("customer_care_phone")?.trim().orEmpty()
    val customerName = extras.getString("customer_name")?.trim().orEmpty()
    val deviceId =
      extras.getString("device_id")?.trim().orEmpty().ifBlank { "qr-${pairingCode.ifBlank { "device" }}" }
    val userId =
      extras.getString("owner_uid")?.trim().orEmpty()
        .ifBlank { extras.getString("user_id")?.trim().orEmpty() }
        .ifBlank { "enterprise-qr" }
    val portalUrl = extras.getString("portal_url")?.trim().orEmpty()

    if (contractId.isBlank() && pairingCode.isBlank()) {
      return false
    }

    val now = System.currentTimeMillis()
    val fingerprint = DeviceKeystoreManager.ensureSigningKeyPairAndGetFingerprint()
    val store = DirectBootSecureStore.getInstance(context)
    if (portalUrl.isNotBlank()) {
      store.savePortalBaseUrl(portalUrl)
    }
    val enrollment =
      EnrollmentMetadata(
        userId = userId,
        deviceId = deviceId,
        contractId = contractId.ifBlank { pairingCode },
        customerName = customerName,
        customerCarePhone = carePhone,
        lenderName = lenderName,
        pairingCode = pairingCode,
        depositCents = extras.getLong("deposit_cents", 0L),
        loanCents = extras.getLong("loan_cents", 0L),
        dailyCents = extras.getLong("daily_cents", 0L),
        paidCents = extras.getLong("paid_cents", 0L),
        publicKeyFingerprint = fingerprint,
        enrolledAtEpochMs = now,
      )
    store.saveEnrollment(enrollment, LockState.ACTIVE_UNLOCKED)
    store.appendAuditLog(
      eventType = "ENROLL_QR_6TAP",
      summary = "Provisioned via Android Enterprise QR (${enrollment.contractId})",
      verified = true,
      nowEpochMs = now,
    )
    applyBaselineProtections(context)
    schedulePeriodicWatchdog(context)
    triggerImmediateCheckIn(context)
    return true
  }

  fun applyBaselineProtections(context: Context) {
    if (!isDeviceOwnerActive(context)) return
    val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return
    val admin = adminComponent(context)
    val restrictions =
      listOf(
        UserManager.DISALLOW_FACTORY_RESET,
        UserManager.DISALLOW_SAFE_BOOT,
        UserManager.DISALLOW_ADD_USER,
        UserManager.DISALLOW_USB_FILE_TRANSFER,
        UserManager.DISALLOW_DEBUGGING_FEATURES,
      )
    restrictions.forEach { restriction ->
      runCatching { dpm.addUserRestriction(admin, restriction) }
        .onFailure { Log.w(TAG, "Failed to add restriction $restriction", it) }
    }
    runCatching { dpm.setUninstallBlocked(admin, context.packageName, true) }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      runCatching { dpm.setUserControlDisabledPackages(admin, listOf(context.packageName)) }
    }
  }

  fun executeDisplayNotice(context: Context, noticeText: String) {
    val store = DirectBootSecureStore.getInstance(context)
    val snapshot = store.currentSnapshot()
    if (snapshot.lockState == LockState.KIOSK_LOCKED) {
      // Do not downgrade an active kiosk lockout back to notice via DISPLAY_NOTICE.
      store.appendAuditLog("DISPLAY_NOTICE_IGNORED", "Ignored notice while KIOSK_LOCKED", true)
      return
    }
    val safeNotice = noticeText.trim().take(300).ifBlank {
      "Your Z3X Finance installment is overdue. Please complete payment or contact Customer Care."
    }
    store.updateLockState(LockState.OVERDUE_NOTICE, safeNotice)
    store.appendAuditLog("DISPLAY_NOTICE", safeNotice, true)
    NotificationHelper.showOverdueNoticeNotification(
      context = context,
      noticeText = safeNotice,
      customerCarePhone = snapshot.enrollment?.customerCarePhone.orEmpty(),
    )
  }

  fun executeLock(context: Context, reason: String) {
    val store = DirectBootSecureStore.getInstance(context)
    val snapshot = store.currentSnapshot()
    store.updateLockState(LockState.KIOSK_LOCKED)
    store.appendAuditLog("LOCK", reason, true)

    applyBaselineProtections(context)
    configureLockTaskWhitelist(context)

    val contractId = snapshot.enrollment?.contractId ?: "ACTIVE"
    val carePhone = snapshot.enrollment?.customerCarePhone.orEmpty()
    NotificationHelper.showKioskLockNotification(context, contractId, carePhone)

    launchKioskLockoutScreen(context)
  }

  fun executeUnlock(
    context: Context,
    unlockedAtEpochMs: Long,
    lockAtEpochMs: Long,
    nextDueDateEpochMs: Long,
    unlockDurationHours: Long,
    offlineAutoLock: Boolean,
  ) {
    val nowWall = System.currentTimeMillis()
    val nowElapsed = SystemClock.elapsedRealtime()
    val effectiveUnlockedAt = if (unlockedAtEpochMs > 0L) unlockedAtEpochMs else nowWall
    val effectiveLockAt =
      when {
        lockAtEpochMs > 0L -> lockAtEpochMs
        nextDueDateEpochMs > 0L -> nextDueDateEpochMs
        unlockDurationHours > 0L -> effectiveUnlockedAt + unlockDurationHours * 3_600_000L
        else -> 0L
      }
    val durationMs = (effectiveLockAt - effectiveUnlockedAt).coerceAtLeast(0L)
    val lockAtElapsed = if (effectiveLockAt > 0L) nowElapsed + durationMs else 0L

    val deadline =
      OfflineDeadlineState(
        unlockedAtEpochMs = effectiveUnlockedAt,
        lockAtEpochMs = effectiveLockAt,
        nextDueDateEpochMs = if (nextDueDateEpochMs > 0L) nextDueDateEpochMs else effectiveLockAt,
        unlockDurationHours = unlockDurationHours,
        offlineAutoLock = offlineAutoLock,
        lockAtElapsedRealtimeMs = lockAtElapsed,
        accumulatedElapsedMs = 0L,
        lastCheckpointElapsedMs = nowElapsed,
        lastCheckpointWallMs = nowWall,
      )

    val store = DirectBootSecureStore.getInstance(context)
    store.saveOfflineDeadline(deadline)
    store.updateLockState(LockState.ACTIVE_UNLOCKED, "")
    store.appendAuditLog(
      eventType = "UNLOCK",
      summary = "Unlocked (${unlockDurationHours}h); offlineAutoLock=$offlineAutoLock, lockAt=$effectiveLockAt",
      verified = true,
      nowEpochMs = nowWall,
    )

    NotificationHelper.cancelAllAlerts(context)
    applyBaselineProtections(context)

    // Notify active KioskLockoutActivity to exit LockTask and finish.
    context.sendBroadcast(Intent(ACTION_CLOSE_KIOSK).setPackage(context.packageName))

    if (deadline.hasActiveDeadline) {
      scheduleOfflineLockAlarms(context, deadline)
      schedulePeriodicWatchdog(context)
      evaluateOfflineDeadlineAndEnforce(context)
    } else {
      cancelOfflineLockAlarms(context)
    }
  }

  fun executeRelease(context: Context, reason: String) {
    if (isDeviceOwnerActive(context)) {
      val dpm = context.getSystemService(DevicePolicyManager::class.java)
      val admin = adminComponent(context)
      if (dpm != null) {
        val restrictions =
          listOf(
            UserManager.DISALLOW_FACTORY_RESET,
            UserManager.DISALLOW_SAFE_BOOT,
            UserManager.DISALLOW_ADD_USER,
            UserManager.DISALLOW_USB_FILE_TRANSFER,
            UserManager.DISALLOW_DEBUGGING_FEATURES,
          )
        restrictions.forEach { runCatching { dpm.clearUserRestriction(admin, it) } }
        runCatching { dpm.setUninstallBlocked(admin, context.packageName, false) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          runCatching { dpm.setUserControlDisabledPackages(admin, emptyList()) }
        }
        runCatching { dpm.setLockTaskPackages(admin, emptyArray()) }
      }
    }

    cancelOfflineLockAlarms(context)
    runCatching { WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_WATCHDOG_NAME) }
    runCatching { WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_PERIODIC_CHECKIN_NAME) }
    NotificationHelper.cancelAllAlerts(context)
    context.sendBroadcast(Intent(ACTION_CLOSE_KIOSK).setPackage(context.packageName))

    val store = DirectBootSecureStore.getInstance(context)
    store.appendAuditLog("RELEASE", reason, true)
    store.clearAllOnRelease()
  }

  fun verifyAndReleaseWithStaffCode(context: Context, inputCode: String): Result<Unit> {
    val store = DirectBootSecureStore.getInstance(context)
    val enrollment =
      store.currentSnapshot().enrollment
        ?: return Result.failure(IllegalStateException("Device is not currently enrolled."))
    val expected = enrollment.expectedReleaseCode
    if (enrollment.pairingCode.isBlank()) {
      return Result.failure(IllegalStateException("No pairing code stored for offline release."))
    }
    if (inputCode.trim().uppercase() != expected) {
      store.appendAuditLog("STAFF_RELEASE_DENIED", "Invalid offline staff release code entered", false)
      return Result.failure(IllegalArgumentException("Invalid staff release code. Expected format REL-<CODE>."))
    }
    executeRelease(context, "Released via verified offline staff code")
    return Result.success(Unit)
  }

  fun evaluateOfflineDeadlineAndEnforce(context: Context) {
    val store = DirectBootSecureStore.getInstance(context)
    val snapshot = store.currentSnapshot()
    if (snapshot.lockState == LockState.UNPAIRED || snapshot.lockState == LockState.RELEASED) {
      return
    }
    if (snapshot.lockState == LockState.KIOSK_LOCKED) {
      launchKioskLockoutScreen(context)
      return
    }

    val nowWall = System.currentTimeMillis()
    val nowElapsed = SystemClock.elapsedRealtime()
    val eval =
      OfflineAutoLockEngine.evaluateDeadline(
        lockState = snapshot.lockState,
        deadline = snapshot.deadline,
        nowWallMs = nowWall,
        nowElapsedMs = nowElapsed,
      )

    if (snapshot.deadline.hasActiveDeadline) {
      store.updateMonotonicCheckpoint(
        accumulatedElapsedMs = eval.updatedAccumulatedElapsedMs,
        lastCheckpointElapsedMs = nowElapsed,
        lastCheckpointWallMs = nowWall,
      )
    }

    if (eval.clockRollbackDetected) {
      store.appendAuditLog(
        eventType = "CLOCK_ROLLBACK_GUARD",
        summary = "Clock rollback detected; monotonic duration=${eval.totalElapsedSinceUnlockMs}ms",
        verified = true,
        nowEpochMs = nowWall,
      )
    }

    if (eval.shouldLock) {
      executeLock(context, "Offline auto-lock triggered: ${eval.reason}")
    } else if (snapshot.deadline.hasActiveDeadline) {
      scheduleOfflineLockAlarms(context, snapshot.deadline, eval.remainingMs)
    }
  }

  fun scheduleOfflineLockAlarms(
    context: Context,
    deadline: OfflineDeadlineState,
    overrideRemainingMs: Long? = null,
  ) {
    if (!deadline.hasActiveDeadline) return
    val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
    val remainingMs =
      overrideRemainingMs
        ?: (deadline.lockAtEpochMs - System.currentTimeMillis()).coerceAtLeast(1_000L)

    val elapsedIntent =
      PendingIntent.getBroadcast(
        context,
        ALARM_REQ_ELAPSED,
        Intent(context, OfflineAutoLockAlarmReceiver::class.java).apply {
          putExtra("alarm_kind", "ELAPSED_REALTIME_WAKEUP")
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val rtcIntent =
      PendingIntent.getBroadcast(
        context,
        ALARM_REQ_RTC,
        Intent(context, OfflineAutoLockAlarmReceiver::class.java).apply {
          putExtra("alarm_kind", "RTC_WAKEUP")
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val triggerElapsed = SystemClock.elapsedRealtime() + remainingMs.coerceAtLeast(1_000L)
    val triggerRtc = deadline.lockAtEpochMs.coerceAtLeast(System.currentTimeMillis() + 1_000L)

    scheduleExactCompat(alarmManager, AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerElapsed, elapsedIntent)
    scheduleExactCompat(alarmManager, AlarmManager.RTC_WAKEUP, triggerRtc, rtcIntent)
  }

  private fun scheduleExactCompat(
    alarmManager: AlarmManager,
    type: Int,
    triggerAtMillis: Long,
    operation: PendingIntent,
  ) {
    try {
      val canExact =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          alarmManager.canScheduleExactAlarms()
        } else {
          true
        }
      if (canExact) {
        alarmManager.setExactAndAllowWhileIdle(type, triggerAtMillis, operation)
      } else {
        alarmManager.setAndAllowWhileIdle(type, triggerAtMillis, operation)
      }
    } catch (se: SecurityException) {
      Log.w(TAG, "Exact alarm denied, falling back to setAndAllowWhileIdle", se)
      runCatching { alarmManager.setAndAllowWhileIdle(type, triggerAtMillis, operation) }
    }
  }

  fun cancelOfflineLockAlarms(context: Context) {
    val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
    listOf(ALARM_REQ_ELAPSED, ALARM_REQ_RTC).forEach { reqCode ->
      val pi =
        PendingIntent.getBroadcast(
          context,
          reqCode,
          Intent(context, OfflineAutoLockAlarmReceiver::class.java),
          PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
      if (pi != null) {
        alarmManager.cancel(pi)
        pi.cancel()
      }
    }
  }

  fun schedulePeriodicWatchdog(context: Context) {
    val request =
      PeriodicWorkRequestBuilder<OfflineAutoLockWatchdogWorker>(15, TimeUnit.MINUTES).build()
    val checkInConstraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    val checkInRequest =
      PeriodicWorkRequestBuilder<DeviceCheckInWorker>(15, TimeUnit.MINUTES)
        .setConstraints(checkInConstraints)
        .build()
    runCatching {
      val wm = WorkManager.getInstance(context.applicationContext)
      wm.enqueueUniquePeriodicWork(WORK_WATCHDOG_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
      wm.enqueueUniquePeriodicWork(WORK_PERIODIC_CHECKIN_NAME, ExistingPeriodicWorkPolicy.KEEP, checkInRequest)
    }
  }

  fun triggerImmediateCheckIn(context: Context) {
    val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    val request =
      OneTimeWorkRequestBuilder<DeviceCheckInWorker>()
        .setConstraints(constraints)
        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        .build()
    runCatching {
      WorkManager.getInstance(context.applicationContext)
        .enqueueUniqueWork(WORK_CHECKIN_NAME, ExistingWorkPolicy.REPLACE, request)
    }
  }

  private fun configureLockTaskWhitelist(context: Context) {
    if (!isDeviceOwnerActive(context)) return
    val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return
    val admin = adminComponent(context)
    val packages = linkedSetOf(context.packageName)
    val telecom = context.getSystemService(TelecomManager::class.java)
    runCatching { telecom?.defaultDialerPackage }
      .getOrNull()
      ?.takeIf { it.isNotBlank() }
      ?.let { packages.add(it) }
    runCatching { dpm.setLockTaskPackages(admin, packages.toTypedArray()) }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      runCatching { dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_NONE) }
    }
  }

  fun launchKioskLockoutScreen(context: Context) {
    val intent =
      Intent(context, KioskLockoutActivity::class.java).apply {
        flags =
          Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
      }
    runCatching { context.startActivity(intent) }
      .onFailure { Log.w(TAG, "Unable to launch KioskLockoutActivity directly", it) }
  }
}
