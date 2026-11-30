package com.example.dpc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class OfflineAutoLockAlarmReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent?) {
    DpcController.evaluateOfflineDeadlineAndEnforce(context)
  }
}
