package com.example.storage

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.BuildConfig
import com.example.model.AuditLogEntry
import com.example.model.DpcStoreSnapshot
import com.example.model.EnrollmentMetadata
import com.example.model.LockState
import com.example.model.OfflineDeadlineState
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class DirectBootSecureStore private constructor(context: Context) {

  private val deviceContext: Context =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
      context.createDeviceProtectedStorageContext()
    } else {
      context
    }

  private val prefs: SharedPreferences =
    deviceContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  private val lock = Any()
  private val _state = MutableStateFlow(loadSnapshotInternal())
  val state: StateFlow<DpcStoreSnapshot> = _state.asStateFlow()

  fun currentSnapshot(): DpcStoreSnapshot = synchronized(lock) { loadSnapshotInternal() }

  fun saveEnrollment(enrollment: EnrollmentMetadata, initialLockState: LockState = LockState.ACTIVE_UNLOCKED) {
    synchronized(lock) {
      val json =
        JSONObject().apply {
          put("userId", enrollment.userId)
          put("deviceId", enrollment.deviceId)
          put("contractId", enrollment.contractId)
          put("customerName", enrollment.customerName)
          put("customerPhone", enrollment.customerPhone)
          put("customerCarePhone", enrollment.customerCarePhone)
          put("lenderName", enrollment.lenderName)
          put("pairingCode", enrollment.pairingCode)
          put("depositCents", enrollment.depositCents)
          put("loanCents", enrollment.loanCents)
          put("dailyCents", enrollment.dailyCents)
          put("paidCents", enrollment.paidCents)
          put("publicKeyFingerprint", enrollment.publicKeyFingerprint)
          put("enrolledAtEpochMs", enrollment.enrolledAtEpochMs)
        }
      prefs
        .edit()
        .putString(KEY_ENROLLMENT_ENC, encryptString(json.toString()))
        .putString(KEY_LOCK_STATE, initialLockState.name)
        .commit()
      emitFreshSnapshot()
    }
  }

  fun updateLockState(newState: LockState, noticeText: String? = null) {
    synchronized(lock) {
      val editor = prefs.edit().putString(KEY_LOCK_STATE, newState.name)
      if (noticeText != null) {
        editor.putString(KEY_NOTICE_TEXT_ENC, encryptString(noticeText.take(300)))
      }
      if (newState == LockState.KIOSK_LOCKED || newState == LockState.RELEASED) {
        // Clear pending unlock deadline once locked or released so stale deadline does not re-trigger.
        if (newState == LockState.RELEASED) {
          clearDeadlineFields(editor)
          editor.remove(KEY_NOTICE_TEXT_ENC)
        }
      }
      editor.commit()
      emitFreshSnapshot()
    }
  }

  fun saveOfflineDeadline(deadline: OfflineDeadlineState) {
    synchronized(lock) {
      prefs
        .edit()
        .putLong(KEY_UNLOCKED_AT_EPOCH_MS, deadline.unlockedAtEpochMs)
        .putLong(KEY_LOCK_AT_EPOCH_MS, deadline.lockAtEpochMs)
        .putLong(KEY_NEXT_DUE_EPOCH_MS, deadline.nextDueDateEpochMs)
        .putLong(KEY_UNLOCK_DURATION_HOURS, deadline.unlockDurationHours)
        .putBoolean(KEY_OFFLINE_AUTO_LOCK, deadline.offlineAutoLock)
        .putLong(KEY_LOCK_AT_ELAPSED_MS, deadline.lockAtElapsedRealtimeMs)
        .putLong(KEY_ACCUMULATED_ELAPSED_MS, deadline.accumulatedElapsedMs)
        .putLong(KEY_LAST_CHECKPOINT_ELAPSED_MS, deadline.lastCheckpointElapsedMs)
        .putLong(KEY_LAST_CHECKPOINT_WALL_MS, deadline.lastCheckpointWallMs)
        .commit()
      emitFreshSnapshot()
    }
  }

  fun updateMonotonicCheckpoint(
    accumulatedElapsedMs: Long,
    lastCheckpointElapsedMs: Long,
    lastCheckpointWallMs: Long,
  ) {
    synchronized(lock) {
      prefs
        .edit()
        .putLong(KEY_ACCUMULATED_ELAPSED_MS, accumulatedElapsedMs)
        .putLong(KEY_LAST_CHECKPOINT_ELAPSED_MS, lastCheckpointElapsedMs)
        .putLong(KEY_LAST_CHECKPOINT_WALL_MS, lastCheckpointWallMs)
        .commit()
      emitFreshSnapshot()
    }
  }

  fun saveFcmToken(token: String) {
    synchronized(lock) {
      prefs.edit().putString(KEY_FCM_TOKEN_ENC, encryptString(token)).commit()
      emitFreshSnapshot()
    }
  }

  fun savePortalBaseUrl(url: String) {
    synchronized(lock) {
      prefs.edit().putString(KEY_PORTAL_URL_ENC, encryptString(url.trim().trimEnd('/'))).commit()
      emitFreshSnapshot()
    }
  }

  fun saveCheckInResult(timestampEpochMs: Long, status: String) {
    synchronized(lock) {
      prefs
        .edit()
        .putLong(KEY_LAST_CHECKIN_EPOCH_MS, timestampEpochMs)
        .putString(KEY_LAST_CHECKIN_STATUS, status)
        .commit()
      emitFreshSnapshot()
    }
  }

  fun appendAuditLog(eventType: String, summary: String, verified: Boolean = true, nowEpochMs: Long = System.currentTimeMillis()) {
    synchronized(lock) {
      val currentLogs = loadAuditLogsInternal().toMutableList()
      currentLogs.add(0, AuditLogEntry(nowEpochMs, eventType, summary, verified))
      val capped = currentLogs.take(MAX_AUDIT_LOGS)
      val arr = JSONArray()
      capped.forEach { entry ->
        arr.put(
          JSONObject().apply {
            put("timestampEpochMs", entry.timestampEpochMs)
            put("eventType", entry.eventType)
            put("summary", entry.summary)
            put("verified", entry.verified)
          }
        )
      }
      prefs.edit().putString(KEY_AUDIT_LOGS, arr.toString()).commit()
      emitFreshSnapshot()
    }
  }

  fun clearAllOnRelease() {
    synchronized(lock) {
      val portalUrl = prefs.getString(KEY_PORTAL_URL_ENC, null)
      val fcmToken = prefs.getString(KEY_FCM_TOKEN_ENC, null)
      val logs = prefs.getString(KEY_AUDIT_LOGS, null)
      prefs.edit().clear().apply {
        putString(KEY_LOCK_STATE, LockState.RELEASED.name)
        if (portalUrl != null) putString(KEY_PORTAL_URL_ENC, portalUrl)
        if (fcmToken != null) putString(KEY_FCM_TOKEN_ENC, fcmToken)
        if (logs != null) putString(KEY_AUDIT_LOGS, logs)
      }.commit()
      emitFreshSnapshot()
    }
  }

  private fun clearDeadlineFields(editor: SharedPreferences.Editor) {
    editor
      .remove(KEY_UNLOCKED_AT_EPOCH_MS)
      .remove(KEY_LOCK_AT_EPOCH_MS)
      .remove(KEY_NEXT_DUE_EPOCH_MS)
      .remove(KEY_UNLOCK_DURATION_HOURS)
      .remove(KEY_OFFLINE_AUTO_LOCK)
      .remove(KEY_LOCK_AT_ELAPSED_MS)
      .remove(KEY_ACCUMULATED_ELAPSED_MS)
      .remove(KEY_LAST_CHECKPOINT_ELAPSED_MS)
      .remove(KEY_LAST_CHECKPOINT_WALL_MS)
  }

  private fun emitFreshSnapshot() {
    _state.value = loadSnapshotInternal()
  }

  private fun loadSnapshotInternal(): DpcStoreSnapshot {
    val lockStateName = prefs.getString(KEY_LOCK_STATE, LockState.UNPAIRED.name)
    val lockState =
      runCatching { LockState.valueOf(lockStateName ?: LockState.UNPAIRED.name) }
        .getOrDefault(LockState.UNPAIRED)

    val enrollment =
      prefs.getString(KEY_ENROLLMENT_ENC, null)?.let { enc ->
        runCatching {
          val json = JSONObject(decryptString(enc))
          EnrollmentMetadata(
            userId = json.optString("userId", ""),
            deviceId = json.optString("deviceId", ""),
            contractId = json.optString("contractId", ""),
            customerName = json.optString("customerName", ""),
            customerPhone = json.optString("customerPhone", ""),
            customerCarePhone = json.optString("customerCarePhone", ""),
            lenderName = json.optString("lenderName", "Z3X Finance"),
            pairingCode = json.optString("pairingCode", ""),
            depositCents = json.optLong("depositCents", 0L),
            loanCents = json.optLong("loanCents", 0L),
            dailyCents = json.optLong("dailyCents", 0L),
            paidCents = json.optLong("paidCents", 0L),
            publicKeyFingerprint = json.optString("publicKeyFingerprint", ""),
            enrolledAtEpochMs = json.optLong("enrolledAtEpochMs", 0L),
          )
        }.getOrNull()
      }

    val deadline =
      OfflineDeadlineState(
        unlockedAtEpochMs = prefs.getLong(KEY_UNLOCKED_AT_EPOCH_MS, 0L),
        lockAtEpochMs = prefs.getLong(KEY_LOCK_AT_EPOCH_MS, 0L),
        nextDueDateEpochMs = prefs.getLong(KEY_NEXT_DUE_EPOCH_MS, 0L),
        unlockDurationHours = prefs.getLong(KEY_UNLOCK_DURATION_HOURS, 0L),
        offlineAutoLock = prefs.getBoolean(KEY_OFFLINE_AUTO_LOCK, true),
        lockAtElapsedRealtimeMs = prefs.getLong(KEY_LOCK_AT_ELAPSED_MS, 0L),
        accumulatedElapsedMs = prefs.getLong(KEY_ACCUMULATED_ELAPSED_MS, 0L),
        lastCheckpointElapsedMs = prefs.getLong(KEY_LAST_CHECKPOINT_ELAPSED_MS, 0L),
        lastCheckpointWallMs = prefs.getLong(KEY_LAST_CHECKPOINT_WALL_MS, 0L),
      )

    val noticeText =
      prefs.getString(KEY_NOTICE_TEXT_ENC, null)?.let { runCatching { decryptString(it) }.getOrNull() }.orEmpty()
    val fcmToken =
      prefs.getString(KEY_FCM_TOKEN_ENC, null)?.let { runCatching { decryptString(it) }.getOrNull() }.orEmpty()
    val buildPortalUrl =
      BuildConfig.PORTAL_BASE_URL.trim().trimEnd('/').takeUnless { it == "UNCONFIGURED" }.orEmpty()
    val lastBuildPortalUrl = prefs.getString(KEY_LAST_BUILD_PORTAL_URL, "").orEmpty()
    if (buildPortalUrl.isNotBlank() && buildPortalUrl != lastBuildPortalUrl) {
      prefs
        .edit()
        .putString(KEY_PORTAL_URL_ENC, encryptString(buildPortalUrl))
        .putString(KEY_LAST_BUILD_PORTAL_URL, buildPortalUrl)
        .commit()
    }
    val storedPortalUrl =
      prefs.getString(KEY_PORTAL_URL_ENC, null)?.let { runCatching { decryptString(it) }.getOrNull() }.orEmpty()
    val effectivePortalUrl = storedPortalUrl.ifBlank { buildPortalUrl }

    return DpcStoreSnapshot(
      lockState = lockState,
      enrollment = enrollment,
      deadline = deadline,
      noticeText = noticeText,
      fcmToken = fcmToken,
      portalBaseUrl = effectivePortalUrl,
      lastCheckInEpochMs = prefs.getLong(KEY_LAST_CHECKIN_EPOCH_MS, 0L),
      lastCheckInStatus = prefs.getString(KEY_LAST_CHECKIN_STATUS, "Pending") ?: "Pending",
      auditLogs = loadAuditLogsInternal(),
    )
  }

  private fun loadAuditLogsInternal(): List<AuditLogEntry> {
    val raw = prefs.getString(KEY_AUDIT_LOGS, null) ?: return emptyList()
    return runCatching {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.getJSONObject(i)
          add(
            AuditLogEntry(
              timestampEpochMs = obj.optLong("timestampEpochMs", 0L),
              eventType = obj.optString("eventType", "EVENT"),
              summary = obj.optString("summary", ""),
              verified = obj.optBoolean("verified", true),
            )
          )
        }
      }
    }.getOrDefault(emptyList())
  }

  private fun encryptString(plaintext: String): String {
    val key = getOrCreateStorageKey() ?: return "PLAIN:${Base64.encodeToString(plaintext.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)}"
    return try {
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.ENCRYPT_MODE, key)
      val iv = cipher.iv
      val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
      val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
      val ctB64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
      "ENC:$ivB64:$ctB64"
    } catch (_: Exception) {
      "PLAIN:${Base64.encodeToString(plaintext.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)}"
    }
  }

  private fun decryptString(encoded: String): String {
    if (encoded.startsWith("PLAIN:")) {
      val bytes = Base64.decode(encoded.removePrefix("PLAIN:"), Base64.NO_WRAP)
      return String(bytes, Charsets.UTF_8)
    }
    if (encoded.startsWith("ENC:")) {
      val parts = encoded.removePrefix("ENC:").split(":", limit = 2)
      if (parts.size == 2) {
        val key = getOrCreateStorageKey() ?: throw IllegalStateException("Keystore unavailable")
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
      }
    }
    return encoded
  }

  private fun getOrCreateStorageKey(): SecretKey? {
    return try {
      val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
      (ks.getKey(STORAGE_KEY_ALIAS, null) as? SecretKey)?.let { return it }
      val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
      val spec =
        KeyGenParameterSpec.Builder(
            STORAGE_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
          )
          .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
          .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
          .setKeySize(256)
          .setUnlockedDeviceRequired(false)
          .build()
      keyGen.init(spec)
      keyGen.generateKey()
    } catch (_: Exception) {
      null
    }
  }

  companion object {
    private const val PREFS_NAME = "z3x_dpc_direct_boot_store"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val STORAGE_KEY_ALIAS = "z3x_dpc_storage_aes256"

    private const val KEY_ENROLLMENT_ENC = "enrollment_enc"
    private const val KEY_LOCK_STATE = "lock_state"
    private const val KEY_NOTICE_TEXT_ENC = "notice_text_enc"
    private const val KEY_FCM_TOKEN_ENC = "fcm_token_enc"
    private const val KEY_PORTAL_URL_ENC = "portal_url_enc"
    private const val KEY_LAST_BUILD_PORTAL_URL = "last_build_portal_url"
    private const val KEY_LAST_CHECKIN_EPOCH_MS = "last_checkin_epoch_ms"
    private const val KEY_LAST_CHECKIN_STATUS = "last_checkin_status"
    private const val KEY_AUDIT_LOGS = "audit_logs"

    private const val KEY_UNLOCKED_AT_EPOCH_MS = "unlocked_at_epoch_ms"
    private const val KEY_LOCK_AT_EPOCH_MS = "lock_at_epoch_ms"
    private const val KEY_NEXT_DUE_EPOCH_MS = "next_due_epoch_ms"
    private const val KEY_UNLOCK_DURATION_HOURS = "unlock_duration_hours"
    private const val KEY_OFFLINE_AUTO_LOCK = "offline_auto_lock"
    private const val KEY_LOCK_AT_ELAPSED_MS = "lock_at_elapsed_ms"
    private const val KEY_ACCUMULATED_ELAPSED_MS = "accumulated_elapsed_ms"
    private const val KEY_LAST_CHECKPOINT_ELAPSED_MS = "last_checkpoint_elapsed_ms"
    private const val KEY_LAST_CHECKPOINT_WALL_MS = "last_checkpoint_wall_ms"
    private const val MAX_AUDIT_LOGS = 40

    @Volatile private var instance: DirectBootSecureStore? = null

    fun getInstance(context: Context): DirectBootSecureStore {
      return instance
        ?: synchronized(this) {
          instance ?: DirectBootSecureStore(context.applicationContext).also { instance = it }
        }
    }
  }
}
