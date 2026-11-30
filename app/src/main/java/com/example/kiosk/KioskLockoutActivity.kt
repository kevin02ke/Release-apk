package com.example.kiosk

import android.annotation.SuppressLint
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.MainActivity
import com.example.dpc.DpcController
import com.example.model.LockState
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.MainViewModel

class KioskLockoutActivity : ComponentActivity() {

  private val viewModel: MainViewModel by viewModels()

  private val closeReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action == DpcController.ACTION_CLOSE_KIOSK) {
          exitKioskAndReturn()
        }
      }
    }

  @SuppressLint("UnspecifiedRegisterReceiverFlag")
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    configureLockScreenVisibility()

    val filter = IntentFilter(DpcController.ACTION_CLOSE_KIOSK)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      registerReceiver(closeReceiver, filter, RECEIVER_NOT_EXPORTED)
    } else {
      registerReceiver(closeReceiver, filter)
    }

    setContent {
      MyApplicationTheme {
        val snapshot by viewModel.storeState.collectAsStateWithLifecycle()
        val feedback by viewModel.uiFeedback.collectAsStateWithLifecycle()

        // Never allow back button to exit Kiosk Lockout.
        BackHandler(enabled = true) {}

        LaunchedEffect(snapshot.lockState) {
          if (snapshot.lockState != LockState.KIOSK_LOCKED) {
            exitKioskAndReturn()
          }
        }

        KioskLockoutScreen(
          snapshot = snapshot,
          feedback = feedback,
          onCallCustomerCare = { phone -> viewModel.dialNumber(phone) },
          onDialEmergency = { number -> viewModel.dialNumber(number) },
          onVerifyPayment = { ref -> viewModel.verifyPaymentOnPortal(ref) },
          onAttemptStaffRelease = { code -> viewModel.attemptStaffRelease(code) },
          onDismissBanner = { viewModel.clearBanners() },
        )
      }
    }
  }

  override fun onResume() {
    super.onResume()
    val dpm = getSystemService(DevicePolicyManager::class.java)
    if (dpm != null && runCatching { dpm.isLockTaskPermitted(packageName) }.getOrDefault(false)) {
      runCatching { startLockTask() }
    }
  }

  override fun onDestroy() {
    runCatching { unregisterReceiver(closeReceiver) }
    super.onDestroy()
  }

  private fun configureLockScreenVisibility() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
      setShowWhenLocked(true)
      setTurnScreenOn(true)
    } else {
      @Suppress("DEPRECATION")
      window.addFlags(
        WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
          WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
          WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
      )
    }
  }

  private fun exitKioskAndReturn() {
    runCatching { stopLockTask() }
    startActivity(
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
    )
    finish()
  }
}
