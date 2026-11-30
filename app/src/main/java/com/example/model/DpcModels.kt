package com.example.model

enum class LockState {
  UNPAIRED,
  ACTIVE_UNLOCKED,
  OVERDUE_NOTICE,
  KIOSK_LOCKED,
  RELEASED,
}

data class EnrollmentMetadata(
  val userId: String,
  val deviceId: String,
  val contractId: String,
  val customerName: String = "",
  val customerPhone: String = "",
  val customerCarePhone: String = "",
  val lenderName: String = "Z3X Finance",
  val pairingCode: String = "",
  val depositCents: Long = 0L,
  val loanCents: Long = 0L,
  val dailyCents: Long = 0L,
  val paidCents: Long = 0L,
  val publicKeyFingerprint: String = "",
  val enrolledAtEpochMs: Long = 0L,
) {
  val remainingBalanceCents: Long
    get() = (loanCents - depositCents - paidCents).coerceAtLeast(0L)

  val expectedReleaseCode: String
    get() = "REL-${pairingCode.trim().uppercase()}"
}

data class OfflineDeadlineState(
  val unlockedAtEpochMs: Long = 0L,
  val lockAtEpochMs: Long = 0L,
  val nextDueDateEpochMs: Long = 0L,
  val unlockDurationHours: Long = 0L,
  val offlineAutoLock: Boolean = true,
  val lockAtElapsedRealtimeMs: Long = 0L,
  val accumulatedElapsedMs: Long = 0L,
  val lastCheckpointElapsedMs: Long = 0L,
  val lastCheckpointWallMs: Long = 0L,
) {
  val hasActiveDeadline: Boolean
    get() = offlineAutoLock && lockAtEpochMs > 0L

  val unlockDurationMs: Long
    get() =
      when {
        lockAtEpochMs > 0L && unlockedAtEpochMs > 0L ->
          (lockAtEpochMs - unlockedAtEpochMs).coerceAtLeast(0L)
        unlockDurationHours > 0L -> unlockDurationHours * 3_600_000L
        else -> 0L
      }
}

data class AuditLogEntry(
  val timestampEpochMs: Long,
  val eventType: String,
  val summary: String,
  val verified: Boolean = true,
)

data class DpcStoreSnapshot(
  val lockState: LockState = LockState.UNPAIRED,
  val enrollment: EnrollmentMetadata? = null,
  val deadline: OfflineDeadlineState = OfflineDeadlineState(),
  val noticeText: String = "",
  val fcmToken: String = "",
  val portalBaseUrl: String = "",
  val lastCheckInEpochMs: Long = 0L,
  val lastCheckInStatus: String = "Pending",
  val auditLogs: List<AuditLogEntry> = emptyList(),
)

data class DecryptedFcmCommand(
  val command: String,
  val commandType: String,
  val deviceId: String,
  val userId: String,
  val noticeText: String,
  val issuedAtEpochMs: Long,
  val unlockedAtEpochMs: Long,
  val lockAtEpochMs: Long,
  val nextDueDateEpochMs: Long,
  val unlockDurationHours: Long,
  val offlineAutoLock: Boolean,
)

data class DeviceTelemetrySnapshot(
  val userId: String,
  val deviceId: String,
  val contractId: String,
  val batteryPct: Int,
  val networkType: String,
  val simState: String,
  val deviceOwnerActive: Boolean,
  val publicKeyFingerprint: String,
  val fcmToken: String,
  val lockState: String,
  val nextDueDateEpochMs: Long,
  val timestampEpochMs: Long,
  val signature: String,
)
