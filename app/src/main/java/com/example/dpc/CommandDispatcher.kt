package com.example.dpc

import android.content.Context
import android.util.Log
import com.example.crypto.CommandCrypto
import com.example.model.LockState
import com.example.storage.DirectBootSecureStore
import org.json.JSONArray
import org.json.JSONObject

object CommandDispatcher {

  private const val TAG = "CommandDispatcher"

  fun dispatchEncryptedPayload(
    context: Context,
    data: Map<String, String>,
    source: String = "FCM",
  ): Boolean {
    if (data.isEmpty()) return false
    val store = DirectBootSecureStore.getInstance(context)
    val snapshot = store.currentSnapshot()
    val enrollment = snapshot.enrollment
    if (
      enrollment == null ||
        snapshot.lockState == LockState.UNPAIRED ||
        snapshot.lockState == LockState.RELEASED
    ) {
      Log.w(TAG, "Ignoring $source command: device is not enrolled.")
      return false
    }

    val normalizedData =
      if (source != "FCM" && (!data.containsKey("userId") || !data.containsKey("deviceId"))) {
        data.toMutableMap().apply {
          putIfAbsent("userId", enrollment.userId)
          putIfAbsent("deviceId", enrollment.deviceId)
        }
      } else {
        data
      }

    return when (
      val decrypted =
        CommandCrypto.decryptAndVerifyCommand(
          packageName = context.packageName,
          enrolledUserId = enrollment.userId,
          enrolledDeviceId = enrollment.deviceId,
          fcmData = normalizedData,
        )
    ) {
      is CommandCrypto.DecryptResult.Failure -> {
        Log.w(TAG, "Rejected $source command: ${decrypted.reason}")
        store.appendAuditLog("${source}_REJECTED", decrypted.reason, verified = false)
        false
      }
      is CommandCrypto.DecryptResult.Success -> {
        val cmd = decrypted.command
        val type = cmd.commandType.ifBlank { cmd.command }.uppercase()
        when (type) {
          "DISPLAY_NOTICE" -> {
            DpcController.executeDisplayNotice(context, cmd.noticeText)
          }
          "LOCK" -> {
            DpcController.executeLock(context, "Verified $source LOCK command")
          }
          "UNLOCK" -> {
            DpcController.executeUnlock(
              context = context,
              unlockedAtEpochMs = cmd.unlockedAtEpochMs,
              lockAtEpochMs = cmd.lockAtEpochMs,
              nextDueDateEpochMs = cmd.nextDueDateEpochMs,
              unlockDurationHours = cmd.unlockDurationHours,
              offlineAutoLock = cmd.offlineAutoLock,
            )
          }
          "RELEASE" -> {
            DpcController.executeRelease(context, "Verified $source RELEASE command")
          }
          "REQUEST_CHECK_IN",
          "SYNC_STATUS",
          "HEARTBEAT" -> {
            store.appendAuditLog(type, "Remote $type ($source) received; dispatching check-in", true)
            DpcController.triggerImmediateCheckIn(context)
          }
          else -> {
            Log.w(TAG, "Unknown verified command from $source: $type")
            store.appendAuditLog("${source}_UNKNOWN", "Unknown command: $type", verified = false)
          }
        }
        true
      }
    }
  }

  fun extractStringMapsFromJson(json: JSONObject): List<Map<String, String>> {
    val results = mutableListOf<Map<String, String>>()
    fun JSONObject.toStringMap(): Map<String, String> {
      val map = mutableMapOf<String, String>()
      val keys = keys()
      while (keys.hasNext()) {
        val k = keys.next()
        val v = opt(k)
        if (v != null && v != JSONObject.NULL && v !is JSONObject && v !is JSONArray) {
          map[k] = v.toString()
        }
      }
      return map
    }

    fun tryAddCommandObject(obj: JSONObject?) {
      if (obj == null) return
      val nested = obj.optJSONObject("data") ?: obj.optJSONObject("payload")
      val candidate = if (obj.has("encrypted_payload")) obj else nested
      if (candidate != null && candidate.has("encrypted_payload") && candidate.has("iv")) {
        val merged = obj.toStringMap().toMutableMap()
        merged.putAll(candidate.toStringMap())
        results.add(merged)
      }
    }

    tryAddCommandObject(json)
    tryAddCommandObject(json.optJSONObject("command"))
    tryAddCommandObject(json.optJSONObject("pendingCommand"))
    val arr = json.optJSONArray("commands") ?: json.optJSONArray("pendingCommands")
    if (arr != null) {
      for (i in 0 until arr.length()) {
        tryAddCommandObject(arr.optJSONObject(i))
      }
    }
    return results
  }
}
