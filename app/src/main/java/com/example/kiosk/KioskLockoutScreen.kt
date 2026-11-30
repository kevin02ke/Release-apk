package com.example.kiosk

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Emergency
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.DpcStoreSnapshot
import com.example.ui.Formatters
import com.example.viewmodel.AgentUiFeedback

@Composable
fun KioskLockoutScreen(
  snapshot: DpcStoreSnapshot,
  feedback: AgentUiFeedback,
  onCallCustomerCare: (String) -> Unit,
  onDialEmergency: (String) -> Unit,
  onVerifyPayment: (String) -> Unit,
  onAttemptStaffRelease: (String) -> Boolean,
  onDismissBanner: () -> Unit,
) {
  val enrollment = snapshot.enrollment
  var paymentRefInput by remember(enrollment?.contractId) {
    mutableStateOf(enrollment?.contractId.orEmpty())
  }
  var showStaffReleaseDialog by remember { mutableStateOf(false) }
  var staffCodeInput by remember { mutableStateOf("") }

  if (showStaffReleaseDialog) {
    AlertDialog(
      onDismissRequest = { showStaffReleaseDialog = false },
      title = { Text("Staff Offline Release") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            "Enter the authorized REL-<code> staff release code to clear Device Owner restrictions and unpair this device offline.",
            style = MaterialTheme.typography.bodyMedium,
          )
          OutlinedTextField(
            value = staffCodeInput,
            onValueChange = { staffCodeInput = it },
            label = { Text("Release Code (REL-...)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("kiosk_staff_release_input"),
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
          modifier = Modifier.testTag("kiosk_confirm_staff_release_button"),
        ) {
          Text("Release Device")
        }
      },
      dismissButton = {
        TextButton(onClick = { showStaffReleaseDialog = false }) { Text("Cancel") }
      },
    )
  }

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
  ) { innerPadding ->
    Box(
      modifier =
        Modifier.fillMaxSize()
          .background(
            Brush.verticalGradient(
              colors =
                listOf(
                  MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                  MaterialTheme.colorScheme.background,
                  MaterialTheme.colorScheme.background,
                )
            )
          )
          .padding(innerPadding),
      contentAlignment = Alignment.TopCenter,
    ) {
      Column(
        modifier =
          Modifier.widthIn(max = 600.dp)
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        // Lockout Hero Header + Protected Staff Release Icon
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Box(
              modifier =
                Modifier.size(48.dp)
                  .clip(CircleShape)
                  .background(MaterialTheme.colorScheme.errorContainer),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                Icons.Default.Lock,
                contentDescription = "Device Locked",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(26.dp),
              )
            }
            Column {
              Text(
                "DEVICE RESTRICTED",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
              )
              Text(
                enrollment?.lenderName ?: "Z3X Finance",
                style = MaterialTheme.typography.headlineSmall,
              )
            }
          }

          IconButton(
            onClick = { showStaffReleaseDialog = true },
            modifier = Modifier.testTag("kiosk_staff_release_trigger"),
          ) {
            Icon(
              Icons.Default.AdminPanelSettings,
              contentDescription = "Staff Release Authorization",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        // Lockout Explanation
        Card(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.large,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              "Financing Payment Required",
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
              "This device is temporarily locked under financing contract ${enrollment?.contractId ?: "ACTIVE"}. Settle your installment using the payment instructions below or call Customer Care.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onErrorContainer,
            )
          }
        }

        AnimatedVisibility(visible = feedback.errorBanner != null || feedback.statusBanner != null) {
          val isError = feedback.errorBanner != null
          Surface(
            color =
              if (isError) MaterialTheme.colorScheme.errorContainer
              else MaterialTheme.colorScheme.secondaryContainer,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.padding(14.dp),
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

        // Repayment Instructions & Verify Payment Card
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
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                Icons.Default.Payments,
                contentDescription = "Payment Instructions",
                tint = MaterialTheme.colorScheme.primary,
              )
              Text("Repayment Instructions", style = MaterialTheme.typography.titleMedium)
            }

            RepaymentRow("Contract / M-Pesa BillRef", enrollment?.contractId ?: "N/A")
            if (enrollment != null && enrollment.dailyCents > 0L) {
              RepaymentRow(
                "Daily Installment",
                Formatters.formatCurrencyFromCents(enrollment.dailyCents),
              )
            }
            if (enrollment != null && enrollment.loanCents > 0L) {
              RepaymentRow(
                "Remaining Balance",
                Formatters.formatCurrencyFromCents(enrollment.remainingBalanceCents),
              )
            }
            RepaymentRow("Customer", enrollment?.customerName?.ifBlank { "Enrolled Customer" } ?: "Enrolled Customer")

            OutlinedTextField(
              value = paymentRefInput,
              onValueChange = { paymentRefInput = it },
              label = { Text("Payment Reference / Contract ID") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("kiosk_payment_reference_input"),
              textStyle = MaterialTheme.typography.labelSmall,
            )

            Button(
              onClick = { onVerifyPayment(paymentRefInput) },
              enabled = !feedback.isBusy,
              modifier =
                Modifier.fillMaxWidth()
                  .heightIn(min = 52.dp)
                  .testTag("kiosk_verify_payment_button"),
            ) {
              if (feedback.isBusy) {
                CircularProgressIndicator(
                  modifier = Modifier.size(18.dp),
                  strokeWidth = 2.dp,
                  color = MaterialTheme.colorScheme.onPrimary,
                )
              } else {
                Icon(Icons.Default.Refresh, contentDescription = null)
              }
              Spacer(modifier = Modifier.width(8.dp))
              Text("Verify Payment", fontWeight = FontWeight.Bold)
            }
          }
        }

        // One-Tap Call Customer Care (Always Allowed)
        val carePhone = enrollment?.customerCarePhone.orEmpty()
        Button(
          onClick = { onCallCustomerCare(carePhone) },
          enabled = carePhone.isNotBlank(),
          modifier =
            Modifier.fillMaxWidth()
              .heightIn(min = 54.dp)
              .testTag("kiosk_call_customer_care_button"),
          colors =
            ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.secondary,
              contentColor = MaterialTheme.colorScheme.onSecondary,
            ),
        ) {
          Icon(Icons.Default.Call, contentDescription = null)
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            if (carePhone.isNotBlank()) "Call Customer Care ($carePhone)"
            else "Customer Care Number Not Set",
            fontWeight = FontWeight.Bold,
          )
        }

        // Emergency Dialer (Always Allowed: 112 / 999 / 911)
        Card(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.large,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                Icons.Default.Emergency,
                contentDescription = "Emergency Dialer",
                tint = MaterialTheme.colorScheme.error,
              )
              Text("Emergency Calls Always Allowed", style = MaterialTheme.typography.titleMedium)
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              listOf("112", "999", "911").forEach { number ->
                OutlinedButton(
                  onClick = { onDialEmergency(number) },
                  modifier =
                    Modifier.weight(1f)
                      .heightIn(min = 48.dp)
                      .testTag("emergency_dial_$number"),
                ) {
                  Text(number, style = MaterialTheme.typography.labelLarge)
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
private fun RepaymentRow(label: String, value: String) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(modifier = Modifier.width(12.dp))
    Text(value, style = MaterialTheme.typography.labelLarge)
  }
}
