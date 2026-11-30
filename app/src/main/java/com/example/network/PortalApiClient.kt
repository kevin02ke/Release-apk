package com.example.network

import com.example.model.DeviceTelemetrySnapshot
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

object PortalApiClient {

  data class PaymentVerificationResult(
    val ok: Boolean,
    val paid: Boolean,
    val state: String,
    val amountKes: Double?,
    val receipt: String,
    val message: String,
  )

  private val client: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(12, TimeUnit.SECONDS)
      .readTimeout(15, TimeUnit.SECONDS)
      .writeTimeout(15, TimeUnit.SECONDS)
      .build()
  }

  private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
  private val mapAdapter by lazy {
    Moshi.Builder()
      .build()
      .adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
      )
  }

  fun parseVerifyPaymentJson(bodyText: String): PaymentVerificationResult {
    val map =
      mapAdapter.fromJson(bodyText)
        ?: throw IllegalStateException("Empty or invalid JSON response from Portal verify API")

    fun str(key: String): String = (map[key] as? String)?.trim().orEmpty()

    val paid = map["paid"] as? Boolean ?: false
    val ok = map["ok"] as? Boolean ?: true
    val rawState = str("state").ifBlank { str("status") }
    val state = rawState.ifBlank { if (paid) "PAID" else "NOT_FOUND" }
    val amountKes = (map["amountKes"] as? Number)?.toDouble()
    val receipt = str("receipt")
    val rawMessage = str("message")
    val message =
      rawMessage.ifBlank {
        when {
          paid -> "Payment confirmed."
          state.equals("NOT_FOUND", ignoreCase = true) ->
            "No confirmed STK payment found yet for this reference."
          else -> "Payment status: $state"
        }
      }
    return PaymentVerificationResult(
      ok = ok,
      paid = paid,
      state = state,
      amountKes = amountKes,
      receipt = receipt,
      message = message,
    )
  }

  suspend fun verifyPayHeroPayment(
    portalBaseUrl: String,
    reference: String,
  ): Result<PaymentVerificationResult> =
    withContext(Dispatchers.IO) {
      val normalizedBase = portalBaseUrl.trim().trimEnd('/')
      if (normalizedBase.isBlank()) {
        return@withContext Result.failure(
          IllegalStateException("Portal URL is not configured yet. Set your public Vercel URL in Portal settings.")
        )
      }
      if (reference.isBlank()) {
        return@withContext Result.failure(IllegalArgumentException("Missing payment reference"))
      }

      runCatching {
        val url =
          "$normalizedBase/api/payhero/agent-verify?reference=${java.net.URLEncoder.encode(reference, "UTF-8")}"
        val request =
          Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
          val bodyText = response.body?.string().orEmpty()
          val trimmed = bodyText.trimStart()
          val contentType = response.header("Content-Type").orEmpty().lowercase()

          if (trimmed.startsWith("<") || contentType.contains("text/html")) {
            throw IllegalStateException(
              "Portal URL returned HTML instead of JSON. Use your public Vercel Portal URL (not an auth-gated ais-dev/ais-pre preview URL)."
            )
          }
          if (!response.isSuccessful) {
            throw IllegalStateException("HTTP ${response.code}: ${bodyText.take(220)}")
          }
          parseVerifyPaymentJson(bodyText)
        }
      }
    }

  suspend fun postDeviceCheckIn(
    portalBaseUrl: String,
    snapshot: DeviceTelemetrySnapshot,
  ): Result<List<Map<String, String>>> =
    withContext(Dispatchers.IO) {
      val normalizedBase = portalBaseUrl.trim().trimEnd('/')
      if (normalizedBase.isBlank()) {
        return@withContext Result.failure(IllegalStateException("Portal URL not configured"))
      }
      runCatching {
        val payload =
          JSONObject().apply {
            put("userId", snapshot.userId)
            put("deviceId", snapshot.deviceId)
            put("contractId", snapshot.contractId)
            put("packageName", "com.dom.manager")
            put("batteryPct", snapshot.batteryPct)
            put("networkType", snapshot.networkType)
            put("simState", snapshot.simState)
            put("deviceOwnerActive", snapshot.deviceOwnerActive)
            put("publicKeyFingerprint", snapshot.publicKeyFingerprint)
            put("fcmToken", snapshot.fcmToken)
            put("lockState", snapshot.lockState)
            put("nextDueDateEpochMs", snapshot.nextDueDateEpochMs)
            put("timestampEpochMs", snapshot.timestampEpochMs)
            put("signature", snapshot.signature)
          }
        val request =
          Request.Builder()
            .url("$normalizedBase/api/devices/check-in")
            .header("Accept", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        client.newCall(request).execute().use { response ->
          val bodyText = response.body?.string().orEmpty()
          val trimmed = bodyText.trimStart()
          val contentType = response.header("Content-Type").orEmpty().lowercase()
          if (trimmed.startsWith("<") || contentType.contains("text/html")) {
            throw IllegalStateException("Portal check-in returned HTML (auth preview URL)")
          }
          if (!response.isSuccessful) {
            throw IllegalStateException("Portal check-in HTTP ${response.code}: ${bodyText.take(180)}")
          }
          if (trimmed.startsWith("{")) {
            com.example.dpc.CommandDispatcher.extractStringMapsFromJson(JSONObject(trimmed))
          } else {
            emptyList()
          }
        }
      }
    }

  suspend fun resolvePairingCode(
    portalBaseUrl: String,
    pairingCode: String,
  ): Result<JSONObject> =
    withContext(Dispatchers.IO) {
      val normalizedBase = portalBaseUrl.trim().trimEnd('/')
      if (normalizedBase.isBlank()) {
        return@withContext Result.failure(IllegalStateException("Portal URL not configured"))
      }
      val cleanCode = pairingCode.trim().uppercase()
      runCatching {
        val url =
          "$normalizedBase/api/devices/pair?code=${java.net.URLEncoder.encode(cleanCode, "UTF-8")}"
        val getReq = Request.Builder().url(url).get().build()
        client.newCall(getReq).execute().use { response ->
          if (response.isSuccessful) {
            return@runCatching JSONObject(response.body?.string().orEmpty())
          }
        }

        val postBody = JSONObject().apply {
          put("code", cleanCode)
          put("pairingCode", cleanCode)
        }
        val postReq =
          Request.Builder()
            .url("$normalizedBase/api/devices/pair")
            .post(postBody.toString().toRequestBody(jsonMediaType))
            .build()
        client.newCall(postReq).execute().use { response ->
          val body = response.body?.string().orEmpty()
          if (!response.isSuccessful) {
            throw IllegalStateException("HTTP ${response.code}: ${body.take(150)}")
          }
          JSONObject(body)
        }
      }
    }
}
