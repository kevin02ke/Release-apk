package com.example.dpc

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import com.example.MainActivity

class FinGuardDeviceAdminReceiver : DeviceAdminReceiver() {

  override fun onEnabled(context: Context, intent: Intent) {
    super.onEnabled(context, intent)
    DpcController.applyBaselineProtections(context)
    DpcController.schedulePeriodicWatchdog(context)
  }

  override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
    super.onProfileProvisioningComplete(context, intent)
    val extras = extractAdminExtras(intent)
    DpcController.enrollFromProvisioningExtras(context, extras)
    DpcController.applyBaselineProtections(context)

    val launchIntent =
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        if (extras != null) {
          putExtra(DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE, extras)
        }
      }
    runCatching { context.startActivity(launchIntent) }
  }

  override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
    return "Device administration is protected by Z3X Finance contract financing."
  }

  companion object {
    @Suppress("DEPRECATION")
    fun extractAdminExtras(intent: Intent?): PersistableBundle? {
      if (intent == null) return null
      return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableExtra(
          DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE,
          PersistableBundle::class.java,
        )
      } else {
        intent.getParcelableExtra(DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE)
      }
    }
  }
}
