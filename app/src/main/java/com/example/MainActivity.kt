package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.dpc.DpcController
import com.example.dpc.FinGuardDeviceAdminReceiver
import com.example.kiosk.KioskLockoutScreen
import com.example.model.LockState
import com.example.ui.DashboardScreen
import com.example.ui.OnboardingScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {

  private val viewModel: MainViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    handleProvisioningExtrasIfPresent(intent)
    DpcController.evaluateOfflineDeadlineAndEnforce(this)

    setContent {
      MyApplicationTheme {
        val snapshot by viewModel.storeState.collectAsStateWithLifecycle()
        val feedback by viewModel.uiFeedback.collectAsStateWithLifecycle()

        LaunchedEffect(snapshot.lockState) {
          if (snapshot.lockState == LockState.KIOSK_LOCKED) {
            DpcController.launchKioskLockoutScreen(this@MainActivity)
          }
        }

        when (snapshot.lockState) {
          LockState.KIOSK_LOCKED -> {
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
          LockState.ACTIVE_UNLOCKED,
          LockState.OVERDUE_NOTICE -> {
            DashboardScreen(
              snapshot = snapshot,
              feedback = feedback,
              onCallCustomerCare = { phone -> viewModel.dialNumber(phone) },
              onVerifyPayment = { viewModel.verifyPaymentOnPortal() },
              onRunCheckIn = { viewModel.triggerImmediateCheckIn() },
              onRetryFcm = { viewModel.refreshFcmTokenIfNeeded() },
              onAttemptStaffRelease = { code -> viewModel.attemptStaffRelease(code) },
              onSavePortalUrl = { url -> viewModel.updatePortalBaseUrl(url) },
              onGoogleSignedIn = { email, uid -> viewModel.onGoogleSignedIn(email, uid) },
              onGoogleAuthError = { msg -> viewModel.onGoogleAuthError(msg) },
              onBeforeSignOut = { viewModel.detachFirestoreListenerBeforeSignOut() },
              onGoogleSignedOut = { viewModel.onGoogleSignedOut() },
              onDismissBanner = { viewModel.clearBanners() },
            )
          }
          LockState.UNPAIRED,
          LockState.RELEASED -> {
            OnboardingScreen(
              snapshot = snapshot,
              feedback = feedback,
              onEnrollToken = { token -> viewModel.enrollWithPairingToken(token) },
              onSavePortalUrl = { url -> viewModel.updatePortalBaseUrl(url) },
              onGoogleSignedIn = { email, uid -> viewModel.onGoogleSignedIn(email, uid) },
              onGoogleAuthError = { msg -> viewModel.onGoogleAuthError(msg) },
              onBeforeSignOut = { viewModel.detachFirestoreListenerBeforeSignOut() },
              onGoogleSignedOut = { viewModel.onGoogleSignedOut() },
              onDismissBanner = { viewModel.clearBanners() },
            )
          }
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handleProvisioningExtrasIfPresent(intent)
  }

  private fun handleProvisioningExtrasIfPresent(intent: Intent?) {
    val extras = FinGuardDeviceAdminReceiver.extractAdminExtras(intent) ?: return
    DpcController.enrollFromProvisioningExtras(this, extras)
  }
}
