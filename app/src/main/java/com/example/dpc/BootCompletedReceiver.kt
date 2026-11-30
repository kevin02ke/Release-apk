package com.example.dpc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.example.model.LockState
import com.example.storage.DirectBootSecureStore

class BootCompletedReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent?) {
    val action = intent?.action ?: return
    val store = DirectBootSecureStore.getInstance(context)
    val snapshot = store.currentSnapshot()

    if (action == Intent.ACTION_SHUTDOWN) {
      if (
        snapshot.deadline.hasActiveDeadline &&
          (snapshot.lockState == LockState.ACTIVE_UNLOCKED ||
            snapshot.lockState == LockState.OVERDUE_NOTICE)
      ) {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val eval =
          OfflineAutoLockEngine.evaluateDeadline(
            lockState = snapshot.lockState,
            deadline = snapshot.deadline,
            nowWallMs = nowWall,
            nowElapsedMs = nowElapsed,
          )
        store.updateMonotonicCheckpoint(eval.updatedAccumulatedElapsedMs, nowElapsed, nowWall)
      }
      return
    }

    if (
      action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
        action == Intent.ACTION_BOOT_COMPLETED ||
        action == Intent.ACTION_MY_PACKAGE_REPLACED ||
        action == Intent.ACTION_TIME_CHANGED ||
        action == Intent.ACTION_TIMEZONE_CHANGED
    ) {
      if (snapshot.lockState != LockState.UNPAIRED && snapshot.lockState != LockState.RELEASED) {
        DpcController.schedulePeriodicWatchdog(context)
        DpcController.evaluateOfflineDeadlineAndEnforce(context)
      }
    }
  }
}
