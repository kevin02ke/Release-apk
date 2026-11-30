package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.dpc.DpcController

class OfflineAutoLockWatchdogWorker(
  appContext: Context,
  workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

  override suspend fun doWork(): Result {
    DpcController.evaluateOfflineDeadlineAndEnforce(applicationContext)
    return Result.success()
  }
}
