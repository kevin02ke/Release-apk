package com.example

import com.example.crypto.CommandCrypto
import com.example.crypto.PairingTokenParser
import com.example.dpc.OfflineAutoLockEngine
import com.example.model.LockState
import com.example.model.OfflineDeadlineState
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineAutoLockUnitTest {

  @Test
  fun `deriveKeyBytes matches exact SHA-256 specification`() {
    val pkg = "com.dom.manager"
    val uid = "user-123"
    val dev = "device-456"
    val expected =
      MessageDigest.getInstance("SHA-256")
        .digest("FinGuardDPC-AES256-GCM|$pkg|$uid|$dev".toByteArray(Charsets.UTF_8))
    val actual = CommandCrypto.deriveKeyBytes(pkg, uid, dev)
    assertEquals(32, actual.size)
    assertArrayEquals(expected, actual)

    // Verify AES-256-GCM round-trip using standard JVM JCE
    val iv = ByteArray(12) { 7 }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(actual, "AES"), GCMParameterSpec(128, iv))
    cipher.updateAAD("$uid|$dev".toByteArray(Charsets.UTF_8))
    val ct = cipher.doFinal("""{"command":"LOCK"}""".toByteArray(Charsets.UTF_8))

    val dec = Cipher.getInstance("AES/GCM/NoPadding")
    dec.init(Cipher.DECRYPT_MODE, SecretKeySpec(actual, "AES"), GCMParameterSpec(128, iv))
    dec.updateAAD("$uid|$dev".toByteArray(Charsets.UTF_8))
    assertEquals("""{"command":"LOCK"}""", String(dec.doFinal(ct), Charsets.UTF_8))
  }

  @Test
  fun `computeTokenSignature produces first 16 lowercase hex chars of SHA-256`() {
    val canonical = "AB12|dev1|uid1|ctr1|5000|20000|1000|5000"
    val sig = PairingTokenParser.computeTokenSignature(canonical)
    assertEquals(16, sig.length)
    assertEquals(sig.lowercase(), sig)
  }

  @Test
  fun `offline auto-lock engine locks on monotonic deadline even after clock rollback and reboot`() {
    val unlockedAt = 1_700_000_000_000L
    val lockAt = unlockedAt + 86_400_000L
    val deadline =
      OfflineDeadlineState(
        unlockedAtEpochMs = unlockedAt,
        lockAtEpochMs = lockAt,
        nextDueDateEpochMs = lockAt,
        unlockDurationHours = 24L,
        offlineAutoLock = true,
        lockAtElapsedRealtimeMs = 10_000L + 86_400_000L,
        accumulatedElapsedMs = 0L,
        lastCheckpointElapsedMs = 10_000L,
        lastCheckpointWallMs = unlockedAt,
      )

    val rolledBackWall = unlockedAt - 864_000_000L
    val halfwayElapsed = 10_000L + 43_200_000L
    val midEval =
      OfflineAutoLockEngine.evaluateDeadline(
        lockState = LockState.ACTIVE_UNLOCKED,
        deadline = deadline,
        nowWallMs = rolledBackWall,
        nowElapsedMs = halfwayElapsed,
      )
    assertFalse(midEval.shouldLock)
    assertTrue(midEval.clockRollbackDetected)
    assertEquals(43_200_000L, midEval.updatedAccumulatedElapsedMs)

    val afterReboot =
      deadline.copy(
        accumulatedElapsedMs = midEval.updatedAccumulatedElapsedMs,
        lastCheckpointElapsedMs = halfwayElapsed,
        lastCheckpointWallMs = rolledBackWall,
      )
    val postRebootEval =
      OfflineAutoLockEngine.evaluateDeadline(
        lockState = LockState.ACTIVE_UNLOCKED,
        deadline = afterReboot,
        nowWallMs = rolledBackWall + 43_200_000L,
        nowElapsedMs = 43_200_000L,
      )
    assertTrue(postRebootEval.shouldLock)
  }

  @Test
  fun `verify live portal Z3X1 token payload and signature`() {
    val b64 =
      "eyJjb2RlIjoiWjNYS1RGTTgiLCJkZXZpY2VJZCI6ImRldl84ZjAyNjNmODBjZjAiLCJvd25lclVpZCI6Ik13WTVQdW82WXhTRjdhNUFVQjk4bjU5bjJycDIiLCJjb250cmFjdElkIjoiWjNYLTIwMjYtNzc5NSIsImN1c3RvbWVyTmFtZSI6IlRlc3QgbW9kZSIsImN1c3RvbWVyUGhvbmUiOiIrMjU0NzkwMzE3MzQxIiwiY2FyZVBob25lIjoiKzI1NDc4MjE5OTAyMSIsImRlcG9zaXRDZW50cyI6MTAwMDAwLCJsb2FuQ2VudHMiOjQwMDAwMCwiZGFpbHlDZW50cyI6NTAwMCwicGFpZENlbnRzIjowLCJzaWciOiJmOWY4NjU4YTEyYTNmNTE2In0"
    val jsonStr = String(java.util.Base64.getUrlDecoder().decode(b64), Charsets.UTF_8)
    val canonical =
      "Z3XKTFM8|dev_8f0263f80cf0|MwY5Puo6YxSF7a5AUB98n59n2rp2|Z3X-2026-7795|100000|400000|5000|0"
    val expectedSig = PairingTokenParser.computeTokenSignature(canonical)
    assertEquals("f9f8658a12a3f516", expectedSig)
    assertTrue(jsonStr.contains("\"contractId\":\"Z3X-2026-7795\""))

    val newB64 =
      "eyJjb2RlIjoiWjNYTUhMMk0iLCJkZXZpY2VJZCI6ImRldl9lOWRkNGE0M2VhOTciLCJvd25lclVpZCI6IlBFTkRJTkdfT1dORVJfVUlEIiwiY29udHJhY3RJZCI6IlozWC0yMDI2LTExNjMiLCJjdXN0b21lck5hbWUiOiJUZXN0IG1vZGUiLCJjdXN0b21lclBob25lIjoiKzI1NDc4MjE5OTAyMSIsImNhcmVQaG9uZSI6IisyNTQ3MDAwMDAzMzMiLCJkZXBvc2l0Q2VudHMiOjEwMDAwMCwibG9hbkNlbnRzIjozMDAwMCwiZGFpbHlDZW50cyI6MzAwMCwicGFpZENlbnRzIjowLCJzaWciOiI4OWFlN2Y1N2VmYWFkMWE5In0"
    val newJson = String(java.util.Base64.getUrlDecoder().decode(newB64), Charsets.UTF_8)
    val newCanonical = "Z3XMHL2M|dev_e9dd4a43ea97|PENDING_OWNER_UID|Z3X-2026-1163|100000|30000|3000|0"
    assertEquals("89ae7f57efaad1a9", PairingTokenParser.computeTokenSignature(newCanonical))
    assertTrue(newJson.contains("\"contractId\":\"Z3X-2026-1163\""))
  }

  @Test
  fun `payhero agent-verify parser handles NOT_FOUND and confirmed paid responses`() {
    val notFoundJson =
      """{"ok":true,"paid":false,"state":"NOT_FOUND","amountKes":null,"receipt":"","message":"No confirmed STK payment exists yet"}"""
    val notFound = com.example.network.PortalApiClient.parseVerifyPaymentJson(notFoundJson)
    assertTrue(notFound.ok)
    assertFalse(notFound.paid)
    assertEquals("NOT_FOUND", notFound.state)
    assertEquals("No confirmed STK payment exists yet", notFound.message)

    val paidJson =
      """{"ok":true,"paid":true,"state":"CONFIRMED","amountKes":50.0,"receipt":"SLK92ABC12","message":"Payment confirmed"}"""
    val paid = com.example.network.PortalApiClient.parseVerifyPaymentJson(paidJson)
    assertTrue(paid.ok)
    assertTrue(paid.paid)
    assertEquals("CONFIRMED", paid.state)
    assertEquals(50.0, paid.amountKes ?: 0.0, 0.01)
    assertEquals("SLK92ABC12", paid.receipt)
  }
}
