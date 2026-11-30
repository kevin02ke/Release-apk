package com.example.fcm

import android.util.Log
import com.example.crypto.CommandCrypto
import com.example.dpc.DpcController
import com.example.model.LockState
import com.example.storage.DirectBootSecureStore
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class FinGuardMessagingService : FirebaseMessagingService() {

  override fun onNewToken(token: String) {
    super.onNewToken(token)
    val store = DirectBootSecureStore.getInstance(applicationContext)
    store.saveFcmToken(token)
    val snapshot = store.currentSnapshot()
    if (
      snapshot.enrollment != null &&
        snapshot.lockState != LockState.UNPAIRED &&
        snapshot.lockState != LockState.RELEASED
    ) {
      store.appendAuditLog("FCM_TOKEN_REFRESH", "Updated FCM registration token", true)
      DpcController.triggerImmediateCheckIn(applicationContext)
    }
  }

  override fun onMessageReceived(remoteMessage: RemoteMessage) {
    super.onMessageReceived(remoteMessage)
    val data = remoteMessage.data
    if (data.isEmpty()) return
    com.example.dpc.CommandDispatcher.dispatchEncryptedPayload(
      context = applicationContext,
      data = data,
      source = "FCM",
    )
  }

  companion object {
    private const val TAG = "FinGuardMessagingSvc"
  }
}
