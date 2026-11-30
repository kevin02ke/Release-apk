package com.example.worker

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.R
import com.example.crypto.DeviceKeystoreManager
import com.example.dpc.DpcController
import com.example.model.DeviceTelemetrySnapshot
import com.example.model.LockState
import com.example.network.PortalApiClient
import com.example.storage.DirectBootSecureStore
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

class DeviceCheckInWorker(
  appContext: Context,
  workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

  override suspend fun doWork(): Result {
    val store = DirectBootSecureStore.getInstance(applicationContext)
    val snapshot = store.currentSnapshot()
    val enrollment = snapshot.enrollment
    if (
      enrollment == null ||
        snapshot.lockState == LockState.UNPAIRED ||
        snapshot.lockState == LockState.RELEASED
    ) {
      return Result.success()
    }

    val fcmToken = resolveFcmToken(store, snapshot.fcmToken)
    val batteryPct = readBatteryPct(applicationContext)
    val networkType = readNetworkType(applicationContext)
    val simState = readSimState(applicationContext)
    val deviceOwnerActive = DpcController.isDeviceOwnerActive(applicationContext)
    val fingerprint =
      enrollment.publicKeyFingerprint.ifBlank {
        DeviceKeystoreManager.ensureSigningKeyPairAndGetFingerprint()
      }
    val now = System.currentTimeMillis()
    val lockStateName = snapshot.lockState.name
    val nextDue = snapshot.deadline.nextDueDateEpochMs

    val canonical =
      "${enrollment.userId}|${enrollment.deviceId}|${enrollment.contractId}|$lockStateName|$nextDue|$batteryPct|$networkType|$simState|$now"
    val signature = DeviceKeystoreManager.signPayload(canonical.toByteArray(Charsets.UTF_8))

    val telemetry =
      DeviceTelemetrySnapshot(
        userId = enrollment.userId,
        deviceId = enrollment.deviceId,
        contractId = enrollment.contractId,
        batteryPct = batteryPct,
        networkType = networkType,
        simState = simState,
        deviceOwnerActive = deviceOwnerActive,
        publicKeyFingerprint = fingerprint,
        fcmToken = fcmToken,
        lockState = lockStateName,
        nextDueDateEpochMs = nextDue,
        timestampEpochMs = now,
        signature = signature,
      )

    var anySuccess = false
    var portalSuccess = false
    val syncErrors = mutableListOf<String>()

    // 1. Primary sync via Web Portal POST /api/devices/check-in (server queues for authenticated Firestore sync & returns queued commands).
    if (snapshot.portalBaseUrl.isNotBlank()) {
      PortalApiClient.postDeviceCheckIn(snapshot.portalBaseUrl, telemetry)
        .onSuccess { pendingCommands ->
          anySuccess = true
          portalSuccess = true
          pendingCommands.forEach { cmdMap ->
            com.example.dpc.CommandDispatcher.dispatchEncryptedPayload(
              context = applicationContext,
              data = cmdMap,
              source = "PORTAL_POLL",
            )
          }
        }
        .onFailure { err ->
          val msg = err.message ?: err.javaClass.simpleName
          Log.w(TAG, "Portal HTTP check-in failed: $msg")
          syncErrors.add("Portal: $msg")
        }
    } else {
      syncErrors.add("Portal URL unset")
    }

    // 2. Direct Firestore sync when signed in with Google OR as fallback if Portal HTTP failed.
    val signedInUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
    if (signedInUid.isNotBlank() || !portalSuccess) {
      try {
        val dbId = applicationContext.getString(R.string.portal_firestore_database_id)
        val firestore = FirebaseFirestore.getInstance(dbId)
        val docRef = firestore.collection("devices").document(telemetry.deviceId)
        val docData =
          hashMapOf<String, Any>(
            "userId" to telemetry.userId,
            "deviceId" to telemetry.deviceId,
            "contractId" to telemetry.contractId,
            "packageName" to applicationContext.packageName,
            "batteryPct" to telemetry.batteryPct,
            "networkType" to telemetry.networkType,
            "simState" to telemetry.simState,
            "deviceOwnerActive" to telemetry.deviceOwnerActive,
            "publicKeyFingerprint" to telemetry.publicKeyFingerprint,
            "fcmToken" to telemetry.fcmToken,
            "lockState" to telemetry.lockState,
            "nextDueDateEpochMs" to telemetry.nextDueDateEpochMs,
            "lastCheckInEpochMs" to telemetry.timestampEpochMs,
            "signature" to telemetry.signature,
            "updatedAt" to FieldValue.serverTimestamp(),
          ).apply {
            if (signedInUid.isNotBlank()) put("signedInUid", signedInUid)
          }
        docRef.set(docData, SetOptions.merge()).await()
        anySuccess = true

        val remoteDoc = docRef.get().await()
        val pendingRaw = remoteDoc.get("pendingCommand") as? Map<*, *>
        if (pendingRaw != null) {
          val stringMap =
            pendingRaw.entries
              .mapNotNull { (k, v) ->
                val ks = k?.toString() ?: return@mapNotNull null
                val vs = v?.toString() ?: return@mapNotNull null
                ks to vs
              }
              .toMap()
          if (stringMap.containsKey("encrypted_payload")) {
            val ok =
              com.example.dpc.CommandDispatcher.dispatchEncryptedPayload(
                context = applicationContext,
                data = stringMap,
                source = "FIRESTORE_SYNC",
              )
            if (ok) {
              runCatching { docRef.update("pendingCommand", FieldValue.delete()).await() }
            }
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        val msg = e.message ?: e.javaClass.simpleName
        Log.w(TAG, "Firestore named DB check-in failed: $msg")
        syncErrors.add("Firestore: $msg")
      }
    }

    val statusLabel =
      if (anySuccess) {
        "Synced ($networkType, ${batteryPct}%)"
      } else {
        val reason = syncErrors.joinToString("; ").take(110)
        "Local only ($reason)"
      }
    val previousEvent = snapshot.auditLogs.firstOrNull { it.eventType.startsWith("CHECK_IN") }
    val eventType = if (anySuccess) "CHECK_IN" else "CHECK_IN_LOCAL_ONLY"
    val shouldLogAudit =
      previousEvent == null ||
        previousEvent.eventType != eventType ||
        (now - previousEvent.timestampEpochMs) >= 300_000L

    store.saveCheckInResult(now, statusLabel)
    if (shouldLogAudit) {
      store.appendAuditLog(
        eventType = eventType,
        summary = "$statusLabel | SIM=$simState | DPC=$deviceOwnerActive",
        verified = anySuccess,
        nowEpochMs = now,
      )
    }

    return if (anySuccess || snapshot.portalBaseUrl.isBlank()) Result.success() else Result.retry()
  }

  private suspend fun resolveFcmToken(store: DirectBootSecureStore, cached: String): String {
    if (cached.isNotBlank()) return cached
    return try {
      val token = FirebaseMessaging.getInstance().token.await()
      if (!token.isNullOrBlank()) {
        store.saveFcmToken(token)
        token
      } else {
        ""
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      val parts = mutableListOf<String>()
      var cur: Throwable? = e
      var depth = 0
      while (cur != null && depth < 4) {
        val cls = cur.javaClass.simpleName
        val msg = cur.message?.trim().orEmpty()
        parts.add(if (msg.isNotEmpty()) "$cls: $msg" else cls)
        cur = cur.cause
        depth++
      }
      val detail = parts.joinToString(" -> ")
      Log.w(TAG, "FCM token resolution failed: $detail")
      store.appendAuditLog("FCM_TOKEN_ERROR", detail, verified = false)
      ""
    }
  }

  private fun readBatteryPct(context: Context): Int {
    val bm = context.getSystemService(BatteryManager::class.java)
    val prop = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
    if (prop in 0..100) return prop
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    return if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 0
  }

  private fun readNetworkType(context: Context): String {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return "NONE"
    val network = cm.activeNetwork ?: return "NONE"
    val caps = cm.getNetworkCapabilities(network) ?: return "NONE"
    return when {
      caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
      caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELLULAR"
      caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
      else -> "OTHER"
    }
  }

  private fun readSimState(context: Context): String {
    val tm = context.getSystemService(TelephonyManager::class.java) ?: return "UNKNOWN"
    return when (runCatching { tm.simState }.getOrDefault(TelephonyManager.SIM_STATE_UNKNOWN)) {
      TelephonyManager.SIM_STATE_READY -> "READY"
      TelephonyManager.SIM_STATE_ABSENT -> "ABSENT"
      TelephonyManager.SIM_STATE_PIN_REQUIRED -> "PIN_REQUIRED"
      TelephonyManager.SIM_STATE_PUK_REQUIRED -> "PUK_REQUIRED"
      TelephonyManager.SIM_STATE_NETWORK_LOCKED -> "NETWORK_LOCKED"
      TelephonyManager.SIM_STATE_NOT_READY -> "NOT_READY"
      TelephonyManager.SIM_STATE_PERM_DISABLED -> "PERM_DISABLED"
      TelephonyManager.SIM_STATE_CARD_IO_ERROR -> "CARD_IO_ERROR"
      else -> "UNKNOWN"
    }
  }

  companion object {
    private const val TAG = "DeviceCheckInWorker"
  }
}
