package com.example.dpc

import com.example.model.LockState
import com.example.model.OfflineDeadlineState

object OfflineAutoLockEngine {

  private const val CLOCK_ROLLBACK_TOLERANCE_MS = 120_000L

  data class EvaluationResult(
    val shouldLock: Boolean,
    val reason: String,
    val clockRollbackDetected: Boolean,
    val updatedAccumulatedElapsedMs: Long,
    val totalElapsedSinceUnlockMs: Long,
    val remainingMs: Long,
  )

  fun evaluateDeadline(
    lockState: LockState,
    deadline: OfflineDeadlineState,
    nowWallMs: Long,
    nowElapsedMs: Long,
  ): EvaluationResult {
    if (lockState == LockState.KIOSK_LOCKED) {
      return EvaluationResult(
        shouldLock = true,
        reason = "Device is already in KIOSK_LOCKED state",
        clockRollbackDetected = false,
        updatedAccumulatedElapsedMs = deadline.accumulatedElapsedMs,
        totalElapsedSinceUnlockMs = deadline.accumulatedElapsedMs,
        remainingMs = 0L,
      )
    }

    if (
      (lockState != LockState.ACTIVE_UNLOCKED && lockState != LockState.OVERDUE_NOTICE) ||
        !deadline.hasActiveDeadline
    ) {
      return EvaluationResult(
        shouldLock = false,
        reason = "No active offline auto-lock deadline",
        clockRollbackDetected = false,
        updatedAccumulatedElapsedMs = deadline.accumulatedElapsedMs,
        totalElapsedSinceUnlockMs = deadline.accumulatedElapsedMs,
        remainingMs = Long.MAX_VALUE,
      )
    }

    val rebootDetected = nowElapsedMs < deadline.lastCheckpointElapsedMs
    val deltaElapsed =
      if (rebootDetected) {
        // After reboot, elapsedRealtime restarts at 0; add elapsed uptime since boot.
        // If wall clock plausibly moved forward while powered off, also credit that offline span.
        val wallOffDelta =
          if (deadline.lastCheckpointWallMs > 0L && nowWallMs > deadline.lastCheckpointWallMs) {
            nowWallMs - deadline.lastCheckpointWallMs
          } else {
            0L
          }
        maxOf(nowElapsedMs, wallOffDelta)
      } else {
        (nowElapsedMs - deadline.lastCheckpointElapsedMs).coerceAtLeast(0L)
      }

    val totalElapsedSinceUnlock = (deadline.accumulatedElapsedMs + deltaElapsed).coerceAtLeast(0L)
    val unlockDurationMs = deadline.unlockDurationMs

    val clockRollbackDetected =
      (deadline.lastCheckpointWallMs > 0L &&
        nowWallMs + CLOCK_ROLLBACK_TOLERANCE_MS < deadline.lastCheckpointWallMs) ||
        (deadline.unlockedAtEpochMs > 0L &&
          nowWallMs + CLOCK_ROLLBACK_TOLERANCE_MS < deadline.unlockedAtEpochMs)

    val wallDeadlineReached = deadline.lockAtEpochMs > 0L && nowWallMs >= deadline.lockAtEpochMs
    val monotonicDeadlineReached =
      unlockDurationMs > 0L && totalElapsedSinceUnlock >= unlockDurationMs
    val zeroDurationExpired = deadline.lockAtEpochMs > 0L && unlockDurationMs == 0L

    val wallRemaining =
      if (deadline.lockAtEpochMs > 0L) (deadline.lockAtEpochMs - nowWallMs).coerceAtLeast(0L)
      else Long.MAX_VALUE
    val monotonicRemaining =
      if (unlockDurationMs > 0L) (unlockDurationMs - totalElapsedSinceUnlock).coerceAtLeast(0L)
      else Long.MAX_VALUE

    val effectiveRemaining = minOf(wallRemaining, monotonicRemaining)

    val shouldLock = wallDeadlineReached || monotonicDeadlineReached || zeroDurationExpired
    val reason =
      when {
        wallDeadlineReached -> "Offline UTC lockAtEpochMs deadline reached"
        monotonicDeadlineReached ->
          "Monotonic elapsed duration (${totalElapsedSinceUnlock}ms >= ${unlockDurationMs}ms) exceeded"
        zeroDurationExpired -> "Zero-duration unlock deadline expired"
        clockRollbackDetected -> "Manual clock rollback detected; monotonic guard active"
        else -> "Deadline active"
      }

    return EvaluationResult(
      shouldLock = shouldLock,
      reason = reason,
      clockRollbackDetected = clockRollbackDetected,
      updatedAccumulatedElapsedMs = totalElapsedSinceUnlock,
      totalElapsedSinceUnlockMs = totalElapsedSinceUnlock,
      remainingMs = effectiveRemaining,
    )
  }
}
