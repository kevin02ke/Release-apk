package com.example.crypto

import android.util.Base64
import com.example.model.EnrollmentMetadata
import java.security.MessageDigest
import org.json.JSONObject

object PairingTokenParser {

  private const val PREFIX = "Z3X1:"

  sealed interface ParseResult {
    data class Success(val enrollment: EnrollmentMetadata) : ParseResult

    data class Failure(val reason: String) : ParseResult
  }

  fun parseAndVerify(rawInput: String, nowEpochMs: Long = System.currentTimeMillis()): ParseResult {
    val trimmed = rawInput.trim()
    if (!trimmed.startsWith(PREFIX)) {
      return ParseResult.Failure("Token must start with $PREFIX")
    }
    val encodedPayload = trimmed.removePrefix(PREFIX).trim()
    if (encodedPayload.isEmpty()) {
      return ParseResult.Failure("Pairing token payload is empty")
    }

    val jsonString =
      try {
        val bytes = Base64.decode(encodedPayload, Base64.URL_SAFE or Base64.NO_WRAP)
        String(bytes, Charsets.UTF_8)
      } catch (e: Exception) {
        return ParseResult.Failure("Invalid Base64URL encoding: ${e.message}")
      }

    return try {
      val json = JSONObject(jsonString)
      val code = json.optString("code", "").trim()
      val deviceId = json.optString("deviceId", "").trim()
      val ownerUid = json.optString("ownerUid", "").trim()
      val contractId = json.optString("contractId", "").trim()
      val customerName = json.optString("customerName", "").trim()
      val customerPhone = json.optString("customerPhone", "").trim()
      val carePhone = json.optString("carePhone", "").trim()
      val lenderName = json.optString("lenderName", "Z3X Finance").ifBlank { "Z3X Finance" }
      val depositCents = json.optLong("depositCents", 0L)
      val loanCents = json.optLong("loanCents", 0L)
      val dailyCents = json.optLong("dailyCents", 0L)
      val paidCents = json.optLong("paidCents", 0L)
      val sig = json.optString("sig", "").trim()

      if (code.isBlank() || deviceId.isBlank() || ownerUid.isBlank() || contractId.isBlank()) {
        return ParseResult.Failure(
          "Missing required pairing fields (code, deviceId, ownerUid, contractId)"
        )
      }

      val canonicalString =
        "${code}|${deviceId}|${ownerUid}|${contractId}|${depositCents}|${loanCents}|${dailyCents}|${paidCents}"
      val expectedSig = computeTokenSignature(canonicalString)

      if (!constantTimeEquals(sig, expectedSig)) {
        return ParseResult.Failure("Invalid Z3X1 token signature")
      }

      ParseResult.Success(
        EnrollmentMetadata(
          userId = ownerUid,
          deviceId = deviceId,
          contractId = contractId,
          customerName = customerName,
          customerPhone = customerPhone,
          customerCarePhone = carePhone,
          lenderName = lenderName,
          pairingCode = code,
          depositCents = depositCents,
          loanCents = loanCents,
          dailyCents = dailyCents,
          paidCents = paidCents,
          enrolledAtEpochMs = nowEpochMs,
        )
      )
    } catch (e: Exception) {
      ParseResult.Failure("Malformed pairing JSON: ${e.message}")
    }
  }

  fun computeTokenSignature(canonicalString: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(canonicalString.toByteArray(Charsets.UTF_8))
    return digest.toLowerHex().substring(0, 16)
  }

  private fun ByteArray.toLowerHex(): String =
    joinToString(separator = "") { byte -> "%02x".format(byte) }

  private fun constantTimeEquals(a: String, b: String): Boolean {
    if (a.length != b.length) return false
    var diff = 0
    for (i in a.indices) {
      diff = diff or (a[i].code xor b[i].code)
    }
    return diff == 0
  }
}
