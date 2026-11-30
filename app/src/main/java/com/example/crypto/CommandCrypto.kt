package com.example.crypto

import android.util.Base64
import com.example.model.DecryptedFcmCommand
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

object CommandCrypto {

  private const val KEY_PREFIX = "FinGuardDPC-AES256-GCM"
  private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
  private const val GCM_TAG_BITS = 128
  private const val GCM_IV_BYTES = 12

  sealed interface DecryptResult {
    data class Success(val command: DecryptedFcmCommand) : DecryptResult

    data class Failure(val reason: String) : DecryptResult
  }

  fun deriveKeyBytes(packageName: String, userId: String, deviceId: String): ByteArray {
    val material = "${KEY_PREFIX}|${packageName}|${userId}|${deviceId}"
    return MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
  }

  fun decryptAndVerifyCommand(
    packageName: String,
    enrolledUserId: String,
    enrolledDeviceId: String,
    fcmData: Map<String, String>,
  ): DecryptResult {
    val outerUserId = fcmData["userId"]?.trim().orEmpty()
    val outerDeviceId = fcmData["deviceId"]?.trim().orEmpty()
    val encryptedPayloadB64 = fcmData["encrypted_payload"]?.trim().orEmpty()
    val ivB64 = fcmData["iv"]?.trim().orEmpty()

    if (outerUserId.isBlank() || outerDeviceId.isBlank()) {
      return DecryptResult.Failure("Missing userId or deviceId in FCM payload")
    }
    if (outerUserId != enrolledUserId || outerDeviceId != enrolledDeviceId) {
      return DecryptResult.Failure("Outer FCM userId/deviceId does not match enrolled device")
    }
    if (encryptedPayloadB64.isBlank() || ivB64.isBlank()) {
      return DecryptResult.Failure("Missing encrypted_payload or iv in FCM payload")
    }

    val ivBytes =
      try {
        Base64.decode(ivB64, Base64.DEFAULT)
      } catch (e: Exception) {
        return DecryptResult.Failure("Invalid Base64 IV: ${e.message}")
      }
    if (ivBytes.size != GCM_IV_BYTES) {
      return DecryptResult.Failure("Invalid GCM IV length: ${ivBytes.size} bytes (expected 12)")
    }

    val cipherBytes =
      try {
        Base64.decode(encryptedPayloadB64, Base64.DEFAULT)
      } catch (e: Exception) {
        return DecryptResult.Failure("Invalid Base64 encrypted_payload: ${e.message}")
      }
    if (cipherBytes.size <= 16) {
      return DecryptResult.Failure("Encrypted payload too short to contain GCM tag")
    }

    val plaintextJson =
      try {
        val keyBytes = deriveKeyBytes(packageName, outerUserId, outerDeviceId)
        val secretKey = SecretKeySpec(keyBytes, "AES")
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, ivBytes))
        val aad = "${outerUserId}|${outerDeviceId}".toByteArray(Charsets.UTF_8)
        cipher.updateAAD(aad)
        val plainBytes = cipher.doFinal(cipherBytes)
        String(plainBytes, Charsets.UTF_8)
      } catch (e: Exception) {
        return DecryptResult.Failure("AES-256-GCM decryption/authentication failed: ${e.message}")
      }

    return try {
      val json = JSONObject(plaintextJson)
      val command = json.optString("command", "").trim()
      val commandType = json.optString("commandType", command).trim().ifBlank { command }
      val deviceId = json.optString("deviceId", "").trim()
      val userId = json.optString("userId", "").trim()
      val noticeText =
        json.optString("noticeText", fcmData["noticeText"] ?: "").trim().take(300)
      val issuedAtEpochMs = parseFlexibleLong(json, "issuedAtEpochMs", 0L)
      val unlockedAtEpochMs =
        parseFlexibleLong(json, "unlockedAtEpochMs", fcmData["unlockedAtEpochMs"]?.toLongOrNull() ?: 0L)
      val lockAtEpochMs =
        parseFlexibleLong(json, "lockAtEpochMs", fcmData["lockAtEpochMs"]?.toLongOrNull() ?: 0L)
      val nextDueDateEpochMs =
        parseFlexibleLong(
          json,
          "nextDueDateEpochMs",
          fcmData["nextDueDateEpochMs"]?.toLongOrNull() ?: lockAtEpochMs,
        )
      val unlockDurationHours =
        parseFlexibleLong(
          json,
          "unlockDurationHours",
          fcmData["unlockDurationHours"]?.toLongOrNull() ?: 0L,
        )
      val offlineAutoLock =
        if (json.has("offlineAutoLock")) {
          json.optBoolean("offlineAutoLock", true)
        } else {
          fcmData["offlineAutoLock"]?.equals("true", ignoreCase = true) ?: true
        }

      if (deviceId != enrolledDeviceId || userId != enrolledUserId) {
        return DecryptResult.Failure(
          "Decrypted JSON deviceId/userId mismatch (expected $enrolledDeviceId/$enrolledUserId, got $deviceId/$userId)"
        )
      }
      if (command.isBlank() && commandType.isBlank()) {
        return DecryptResult.Failure("Decrypted payload has no command")
      }

      DecryptResult.Success(
        DecryptedFcmCommand(
          command = command.ifBlank { commandType },
          commandType = commandType.ifBlank { command },
          deviceId = deviceId,
          userId = userId,
          noticeText = noticeText,
          issuedAtEpochMs = issuedAtEpochMs,
          unlockedAtEpochMs = unlockedAtEpochMs,
          lockAtEpochMs = lockAtEpochMs,
          nextDueDateEpochMs = nextDueDateEpochMs,
          unlockDurationHours = unlockDurationHours,
          offlineAutoLock = offlineAutoLock,
        )
      )
    } catch (e: Exception) {
      DecryptResult.Failure("Malformed decrypted JSON: ${e.message}")
    }
  }

  /** Helper used for cryptographic parity testing with the portal's AES-256-GCM contract. */
  fun encryptCommandForTest(
    packageName: String,
    userId: String,
    deviceId: String,
    plaintextJson: String,
    ivBytes: ByteArray,
  ): String {
    require(ivBytes.size == GCM_IV_BYTES) { "IV must be 12 bytes" }
    val keyBytes = deriveKeyBytes(packageName, userId, deviceId)
    val secretKey = SecretKeySpec(keyBytes, "AES")
    val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, ivBytes))
    cipher.updateAAD("${userId}|${deviceId}".toByteArray(Charsets.UTF_8))
    val encrypted = cipher.doFinal(plaintextJson.toByteArray(Charsets.UTF_8))
    return Base64.encodeToString(encrypted, Base64.NO_WRAP)
  }

  private fun parseFlexibleLong(json: JSONObject, key: String, fallback: Long): Long {
    if (!json.has(key) || json.isNull(key)) return fallback
    val raw = json.opt(key)
    return when (raw) {
      is Number -> raw.toLong()
      is String -> raw.toLongOrNull() ?: fallback
      else -> fallback
    }
  }
}
