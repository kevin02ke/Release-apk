package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.auth.GoogleAccountAuthCard
import com.example.model.DpcStoreSnapshot
import com.example.model.LockState
import com.example.viewmodel.AgentUiFeedback

@Composable
fun DashboardScreen(
  snapshot: DpcStoreSnapshot,
  feedback: AgentUiFeedback,
  onCallCustomerCare: (String) -> Unit,
  onVerifyPayment: () -> Unit,
  onRunCheckIn: () -> Unit,
  onRetryFcm: () -> Unit,
  onAttemptStaffRelease: (String) -> Boolean,
  onSavePortalUrl: (String) -> Unit,
  onGoogleSignedIn: (String?, String?) -> Unit,
  onGoogleAuthError: (String) -> Unit,
  onBeforeSignOut: suspend () -> Unit,
  onGoogleSignedOut: () -> Unit,
  onDismissBanner: () -> Unit,
) {
  val context = LocalContext.current
  val clipboardManager = LocalClipboardManager.current
  val enrollment = snapshot.enrollment
  var showStaffReleaseDialog by remember { mutableStateOf(false) }
  var staffCodeInput by remember { mutableStateOf("") }
  var showPortalDialog by remember { mutableStateOf(false) }
  var portalUrlInput by remember(snapshot.portalBaseUrl) { mutableStateOf(snapshot.portalBaseUrl) }

  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

  LaunchedEffect(Unit) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val granted =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
      if (!granted) {
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
      }
    }
  }

  if (showStaffReleaseDialog) {
    AlertDialog(
      onDismissRequest = { showStaffReleaseDialog = false },
      title = { Text("Staff Offline Release") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            "Enter the authorized REL-<code> code to clear Device Owner financing protections and unpair this device.",
            style = MaterialTheme.typography.bodyMedium,
          )
          OutlinedTextField(
            value = staffCodeInput,
            onValueChange = { staffCodeInput = it },
            label = { Text("Staff Release Code (REL-...)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("dashboard_staff_release_input"),
            textStyle = MaterialTheme.typography.labelSmall,
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            if (onAttemptStaffRelease(staffCodeInput)) {
              showStaffReleaseDialog = false
            }
          },
          modifier = Modifier.testTag("dashboard_confirm_staff_release_button"),
        ) {
          Text("Release Device")
        }
      },
      dismissButton = {
        TextButton(onClick = { showStaffReleaseDialog = false }) { Text("Cancel") }
      },
    )
  }

  if (showPortalDialog) {
    AlertDialog(
      onDismissRequest = { showPortalDialog = false },
      title = { Text("Web Portal Base URL") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = portalUrlInput,
            onValueChange = { portalUrlInput = it },
            label = { Text("Public Vercel Portal URL") },
            placeholder = { Text("https://your-portal.vercel.app") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("dashboard_portal_url_input"),
          )
          Text(
            "Use your deployed public Vercel URL (not an auth-gated ais-dev or ais-pre preview URL).",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            onSavePortalUrl(portalUrlInput)
            showPortalDialog = false
          },
          modifier = Modifier.testTag("dashboard_save_portal_url_button"),
        ) {
          Text("Save")
        }
      },
      dismissButton = {
        TextButton(onClick = { showPortalDialog = false }) { Text("Cancel") }
      },
    )
  }

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
  ) { innerPadding ->
    Box(
      modifier = Modifier.fillMaxSize().padding(innerPadding),
      contentAlignment = Alignment.TopCenter,
    ) {
      Column(
        modifier =
          Modifier.widthIn(max = 600.dp)
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        // Top App Header
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              enrollment?.lenderName ?: "Z3X Finance",
              style = MaterialTheme.typography.headlineSmall,
            )
            Text(
              "Contract ${enrollment?.contractId ?: "ACTIVE"}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(
              onClick = { showPortalDialog = true },
              modifier = Modifier.testTag("dashboard_portal_config_button"),
            ) {
              Text("Portal")
            }
            IconButton(
              onClick = { showStaffReleaseDialog = true },
              modifier = Modifier.testTag("dashboard_staff_release_button"),
            ) {
              Icon(
                Icons.Default.AdminPanelSettings,
                contentDescription = "Staff Release",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        // Stage 1: Overdue Notice Persistent Warning Banner
        if (snapshot.lockState == LockState.OVERDUE_NOTICE) {
          Card(
            modifier = Modifier.fillMaxWidth().testTag("overdue_notice_banner"),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.tertiary),
          ) {
            Column(
              modifier = Modifier.fillMaxWidth().padding(18.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                  Icons.Default.Warning,
                  contentDescription = "Overdue Payment Notice",
                  tint = MaterialTheme.colorScheme.tertiary,
                )
                Text(
                  "Payment Overdue Notice",
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
              }
              Text(
                snapshot.noticeText.ifBlank {
                  "Your financing payment is overdue. Please settle your installment to avoid device lockout."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
              )
              val carePhone = enrollment?.customerCarePhone.orEmpty()
              if (carePhone.isNotBlank()) {
                Button(
                  onClick = { onCallCustomerCare(carePhone) },
                  modifier =
                    Modifier.fillMaxWidth()
                      .heightIn(min = 48.dp)
                      .testTag("notice_call_customer_care_button"),
                  colors =
                    ButtonDefaults.buttonColors(
                      containerColor = MaterialTheme.colorScheme.tertiary,
                      contentColor = MaterialTheme.colorScheme.onTertiary,
                    ),
                ) {
                  Icon(Icons.Default.Call, contentDescription = null)
                  Spacer(modifier = Modifier.width(8.dp))
                  Text("Call Customer Care ($carePhone)", fontWeight = FontWeight.Bold)
                }
              }
            }
          }
        }

        val usesAuthPreviewUrl =
          snapshot.portalBaseUrl.contains("ais-pre-", ignoreCase = true) ||
            snapshot.portalBaseUrl.contains("ais-dev-", ignoreCase = true)
        if (usesAuthPreviewUrl) {
          Surface(
            color = MaterialTheme.colorScheme.tertiaryContainer,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.padding(12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = "Portal URL uses an auth-gated preview host. Tap Portal to set your public Vercel URL.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f),
              )
              TextButton(onClick = { showPortalDialog = true }) { Text("Update") }
            }
          }
        }

        AnimatedVisibility(visible = feedback.errorBanner != null || feedback.statusBanner != null) {
          val isError = feedback.errorBanner != null
          Surface(
            color =
              if (isError) MaterialTheme.colorScheme.errorContainer
              else MaterialTheme.colorScheme.primaryContainer,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.padding(12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = feedback.errorBanner ?: feedback.statusBanner.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
              )
              TextButton(onClick = onDismissBanner) { Text("OK") }
            }
          }
        }

        // Contract & Repayment Status Card
        Card(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.large,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                  Icons.Default.Payments,
                  contentDescription = "Contract Status",
                  tint = MaterialTheme.colorScheme.primary,
                )
                Text("Financing Contract", style = MaterialTheme.typography.titleMedium)
              }
              StatusPill(
                label = snapshot.lockState.name,
                active = snapshot.lockState == LockState.ACTIVE_UNLOCKED,
              )
            }

            if (enrollment != null) {
              InfoLine("Customer", enrollment.customerName.ifBlank { "Enrolled Customer" })
              InfoLine("Device ID", enrollment.deviceId)
              if (enrollment.dailyCents > 0L) {
                InfoLine("Daily Installment", Formatters.formatCurrencyFromCents(enrollment.dailyCents))
              }
              if (enrollment.loanCents > 0L) {
                val paidTotal = enrollment.depositCents + enrollment.paidCents
                val progress = (paidTotal.toFloat() / enrollment.loanCents.toFloat()).coerceIn(0f, 1f)
                InfoLine("Remaining Balance", Formatters.formatCurrencyFromCents(enrollment.remainingBalanceCents))
                LinearProgressIndicator(
                  progress = { progress },
                  modifier = Modifier.fillMaxWidth().height(8.dp),
                  color = MaterialTheme.colorScheme.secondary,
                  trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                )
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Button(
                onClick = onVerifyPayment,
                enabled = !feedback.isBusy,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dashboard_verify_payment_button"),
              ) {
                Text("Verify Payment")
              }
              val carePhone = enrollment?.customerCarePhone.orEmpty()
              if (carePhone.isNotBlank()) {
                OutlinedButton(
                  onClick = { onCallCustomerCare(carePhone) },
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dashboard_call_care_button"),
                ) {
                  Icon(Icons.Default.Call, contentDescription = null)
                  Spacer(modifier = Modifier.width(6.dp))
                  Text("Support")
                }
              }
            }
          }
        }

        // Offline Auto-Lock Watchdog Card
        Card(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.large,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                Icons.Default.Timer,
                contentDescription = "Offline Auto-Lock",
                tint = MaterialTheme.colorScheme.primary,
              )
              Text("Offline Auto-Lock Watchdog", style = MaterialTheme.typography.titleMedium)
            }

            if (snapshot.deadline.hasActiveDeadline) {
              Text(
                Formatters.formatCountdown(feedback.remainingAutoLockMs),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
              )
              InfoLine("Lock At (UTC)", Formatters.formatEpochDateTime(snapshot.deadline.lockAtEpochMs))
              InfoLine("Monotonic Guard", "AlarmManager + 15m WorkManager Armed")
              if (feedback.clockRollbackDetected) {
                Text(
                  "Clock rollback guard engaged: monotonic timer enforcing exact duration.",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.tertiary,
                )
              }
            } else {
              Text(
                "No scheduled unlock countdown active. Device awaits remote UNLOCK or stays in standby.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        // Protection & Keystore Telemetry Card
        Card(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.large,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                  Icons.Default.Security,
                  contentDescription = "Hardware Security",
                  tint = MaterialTheme.colorScheme.secondary,
                )
                Text("Hardware & Sync Telemetry", style = MaterialTheme.typography.titleMedium)
              }
              StatusPill(
                label = if (feedback.isDeviceOwnerActive) "DPC Active" else "Standby",
                active = feedback.isDeviceOwnerActive,
              )
            }

            InfoLine("Package ID", context.packageName)
            InfoLine(
              "FCM Push",
              when {
                snapshot.fcmToken.isNotBlank() -> "Registered (${snapshot.fcmToken.take(10)}...)"
                !feedback.fcmStatusDetail.isNullOrBlank() -> "Registration Failed"
                else -> "Awaiting Token"
              },
            )
            if (snapshot.fcmToken.isBlank() && !feedback.fcmStatusDetail.isNullOrBlank()) {
              Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                  Text(
                    text = feedback.fcmStatusDetail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                  )
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                  ) {
                    TextButton(
                      onClick = onRetryFcm,
                      modifier = Modifier.testTag("retry_fcm_button"),
                    ) {
                      Text("Retry FCM")
                    }
                  }
                }
              }
            }
            InfoLine(
              "Portal URL",
              snapshot.portalBaseUrl.removePrefix("https://").removePrefix("http://").ifBlank { "Not configured" },
            )
            InfoLine("Last Check-In", snapshot.lastCheckInStatus)

            val fp = enrollment?.publicKeyFingerprint.orEmpty()
            if (fp.isNotBlank()) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    "ECDSA P-256 Fingerprint",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  Text(
                    fp.take(32) + "...",
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                IconButton(
                  onClick = { clipboardManager.setText(AnnotatedString(fp)) },
                  modifier = Modifier.testTag("copy_fingerprint_button"),
                ) {
                  Icon(Icons.Default.ContentCopy, contentDescription = "Copy fingerprint")
                }
              }
            }

            OutlinedButton(
              onClick = onRunCheckIn,
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("run_checkin_button"),
            ) {
              Icon(Icons.Default.Refresh, contentDescription = null)
              Spacer(modifier = Modifier.width(8.dp))
              Text("Run Signed Check-In Now")
            }
          }
        }

        GoogleAccountAuthCard(
          authEmail = feedback.authEmail,
          authUid = feedback.authUid,
          onSignedIn = onGoogleSignedIn,
          onAuthError = onGoogleAuthError,
          onBeforeSignOut = onBeforeSignOut,
          onSignedOut = onGoogleSignedOut,
        )

        // Security & Command Audit Log
        Card(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.large,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                Icons.Default.History,
                contentDescription = "Command Audit Log",
                tint = MaterialTheme.colorScheme.primary,
              )
              Text("Command & Security Audit", style = MaterialTheme.typography.titleMedium)
            }

            if (snapshot.auditLogs.isEmpty()) {
              Text(
                "No command events recorded yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            } else {
              snapshot.auditLogs.take(8).forEach { entry ->
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                  verticalAlignment = Alignment.Top,
                ) {
                  Icon(
                    imageVector =
                      if (entry.verified) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = if (entry.verified) "Verified" else "Rejected",
                    tint =
                      if (entry.verified) MaterialTheme.colorScheme.secondary
                      else MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 2.dp),
                  )
                  Column(modifier = Modifier.weight(1f)) {
                    Row(
                      modifier = Modifier.fillMaxWidth(),
                      horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                      Text(entry.eventType, style = MaterialTheme.typography.labelLarge)
                      Text(
                        Formatters.formatShortTime(entry.timestampEpochMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                    }
                    Text(
                      entry.summary,
                      style = MaterialTheme.typography.bodyMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun InfoLine(label: String, value: String) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      label,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.width(12.dp))
    Text(value, style = MaterialTheme.typography.labelLarge)
  }
}
