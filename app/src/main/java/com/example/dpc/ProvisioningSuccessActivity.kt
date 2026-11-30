package com.example.dpc

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import com.example.MainActivity

class ProvisioningSuccessActivity : ComponentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val extras = FinGuardDeviceAdminReceiver.extractAdminExtras(intent)
    DpcController.enrollFromProvisioningExtras(this, extras)
    DpcController.applyBaselineProtections(this)

    startActivity(
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        if (extras != null) {
          putExtra(android.app.admin.DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE, extras)
        }
      }
    )
    setResult(Activity.RESULT_OK)
    finish()
  }
}
