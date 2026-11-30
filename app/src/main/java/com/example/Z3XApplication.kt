package com.example

import android.app.Application
import com.example.dpc.DpcController
import com.example.dpc.NotificationHelper
import com.example.model.LockState
import com.example.storage.DirectBootSecureStore
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging

class Z3XApplication : Application() {

  override fun onCreate() {
    super.onCreate()
    runCatching { FirebaseApp.initializeApp(this) }
    runCatching { FirebaseMessaging.getInstance().isAutoInitEnabled = true }
    NotificationHelper.ensureChannels(this)
    val store = DirectBootSecureStore.getInstance(this)
    val snapshot = store.currentSnapshot()

    if (snapshot.lockState != LockState.UNPAIRED && snapshot.lockState != LockState.RELEASED) {
      DpcController.schedulePeriodicWatchdog(this)
      DpcController.evaluateOfflineDeadlineAndEnforce(this)
    }
  }
}
