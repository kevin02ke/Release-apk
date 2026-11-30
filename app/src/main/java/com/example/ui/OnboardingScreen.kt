package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.auth.GoogleAccountAuthCard
import com.example.model.DpcStoreSnapshot
import com.example.model.LockState
import com.example.viewmodel.AgentUiFeedback

@Composable
fun OnboardingScreen(
  snapshot: DpcStoreSnapshot,
  feedback: AgentUiFeedback,
  onEnrollToken: (String) -> Unit,
  onSavePortalUrl: (String) -> Unit,
  onGoogleSignedIn: (String?, String?) -> Unit,
  onGoogleAuthError: (String) -> Unit,
  onBeforeSignOut: suspend () -> Unit,
  onGoogleSignedOut: () -> Unit,
  onDismissBanner: () -> Unit,
) {
  val clipboardManager = LocalClipboardManager.current
  var tokenInput by remember {
    mutableStateOf(
      if (BuildConfig.DEBUG) {
        "Z3X1:eyJjb2RlIjoiWjNYTUhMMk0iLCJkZXZpY2VJZCI6ImRldl9lOWRkNGE0M2VhOTciLCJvd25lclVpZCI6IlBFTkRJTkdfT1dORVJfVUlEIiwiY29udHJhY3RJZCI6IlozWC0yMDI2LTExNjMiLCJjdXN0b21lck5hbWUiOiJUZXN0IG1vZGUiLCJjdXN0b21lclBob25lIjoiKzI1NDc4MjE5OTAyMSIsImNhcmVQaG9uZSI6IisyNTQ3MDAwMDAzMzMiLCJkZXBvc2l0Q2VudHMiOjEwMDAwMCwibG9hbkNlbnRzIjozMDAwMCwiZGFpbHlDZW50cyI6MzAwMCwicGFpZENlbnRzIjowLCJzaWciOiI4OWFlN2Y1N2VmYWFkMWE5In0"
      } else {
        ""
      }
    )
  }
  var portalUrlInput by remember(snapshot.portalBaseUrl) { mutableStateOf(snapshot.portalBaseUrl) }
  var showQrScanner by remember { mutableStateOf(false) }
  var showPortalConfig by remember { mutableStateOf(false) }

  if (showQrScanner) {
    QrScannerDialog(
      onTokenDetected = { detected ->
        showQrScanner = false
        tokenInput = detected
        onEnrollToken(detected)
      },
      onDismiss = { showQrScanner = false },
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
                  MaterialTheme.colorScheme.background,
                  MaterialTheme.colorScheme.surface,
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
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        // Brand & DPC Mode Header
        Card(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.large,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            Image(
              painter = painterResource(id = R.drawable.z3x_shield_icon_1796032109428),
              contentDescription = "Z3X Finance Shield",
              contentScale = ContentScale.Crop,
              modifier = Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text("Z3X Finance Agent", style = MaterialTheme.typography.headlineSmall)
              Text(
                "Enterprise Device Protection & Financing DPC",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Spacer(modifier = Modifier.height(2.dp))
              StatusPill(
                label =
                  if (feedback.isDeviceOwnerActive) "Device Owner Active"
                  else "Standard Onboarding Mode",
                active = feedback.isDeviceOwnerActive,
              )
            }
          }
        }

        if (snapshot.lockState == LockState.RELEASED) {
          Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.padding(14.dp),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                Icons.Default.CheckCircle,
                contentDescription = "Released",
                tint = MaterialTheme.colorScheme.secondary,
              )
              Text(
                "Previous financing contract was released cleanly. Device is unpaired.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
              )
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
              modifier = Modifier.padding(14.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = feedback.errorBanner ?: feedback.statusBanner.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color =
                  if (isError) MaterialTheme.colorScheme.onErrorContainer
                  else MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f),
              )
              TextButton(onClick = onDismissBanner) { Text("Dismiss") }
            }
          }
        }

        // Path B: Signed Z3X1: Token Pairing
        Card(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.large,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                Icons.Default.Key,
                contentDescription = "Pairing Token",
                tint = MaterialTheme.colorScheme.primary,
              )
              Text("Enroll Device via Z3X1 Token", style = MaterialTheme.typography.titleMedium)
            }
            Text(
              "No customer login is required. Scan the portal QR code or paste the signed Z3X1:... provisioning token issued by your Z3X Finance Portal.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Button(
              onClick = { showQrScanner = true },
              modifier =
                Modifier.fillMaxWidth()
                  .heightIn(min = 52.dp)
                  .testTag("scan_z3x1_qr_button"),
              colors =
                ButtonDefaults.buttonColors(
                  containerColor = MaterialTheme.colorScheme.primary,
                  contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
              Icon(Icons.Default.QrCodeScanner, contentDescription = null)
              Spacer(modifier = Modifier.width(8.dp))
              Text("Scan Z3X1 Pairing QR", fontWeight = FontWeight.Bold)
            }

            OutlinedTextField(
              value = tokenInput,
              onValueChange = { tokenInput = it },
              label = { Text("Paste Z3X1:... Token or Pairing Code") },
              placeholder = { Text("Z3X1:eyJjb2RlIjoi... or Z3XKTFM8") },
              supportingText = {
                Text(
                  "Offline enrollment requires the full signed Z3X1:... token from the portal QR. Short 8-char codes require an active portal/Firestore lookup."
                )
              },
              singleLine = false,
              maxLines = 4,
              trailingIcon = {
                Row {
                  if (tokenInput.isNotEmpty()) {
                    IconButton(
                      onClick = { tokenInput = "" },
                      modifier = Modifier.testTag("clear_z3x1_token_button"),
                    ) {
                      Icon(Icons.Default.Clear, contentDescription = "Clear token")
                    }
                  }
                  IconButton(
                    onClick = {
                      val clip = clipboardManager.getText()?.text?.trim().orEmpty()
                      if (clip.isNotBlank()) tokenInput = clip
                    },
                    modifier = Modifier.testTag("paste_z3x1_token_button"),
                  ) {
                    Icon(Icons.Default.ContentPaste, contentDescription = "Paste token")
                  }
                }
              },
              modifier = Modifier.fillMaxWidth().testTag("z3x1_token_input"),
              textStyle = MaterialTheme.typography.labelSmall,
            )

            OutlinedButton(
              onClick = { onEnrollToken(tokenInput) },
              enabled = tokenInput.isNotBlank() && !feedback.isBusy,
              modifier =
                Modifier.fillMaxWidth()
                  .heightIn(min = 50.dp)
                  .testTag("enroll_token_button"),
            ) {
              Icon(Icons.Default.VerifiedUser, contentDescription = null)
              Spacer(modifier = Modifier.width(8.dp))
              Text("Verify Signature & Enroll")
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

        // Path A: 6-Tap Enterprise QR Summary
        Card(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.large,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                Icons.Default.AdminPanelSettings,
                contentDescription = "Enterprise QR",
                tint = MaterialTheme.colorScheme.secondary,
              )
              Text(
                "Android Enterprise 6-Tap Provisioning",
                style = MaterialTheme.typography.titleMedium,
              )
            }
            Text(
              "When provisioned on a factory-reset device using the 6-tap Welcome Screen QR, Z3X Finance Agent automatically reads lender_name, contract_id, pairing_code, customer_care_phone, and customer_name from PROVISIONING_ADMIN_EXTRAS_BUNDLE.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        // Portal Endpoint Configuration
        Card(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.large,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
        ) {
          Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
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
                  Icons.Default.Language,
                  contentDescription = "Portal Endpoint",
                  tint = MaterialTheme.colorScheme.primary,
                )
                Column {
                  Text("Web Portal Endpoint", style = MaterialTheme.typography.titleMedium)
                  Text(
                    snapshot.portalBaseUrl.ifBlank { "Not configured" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
              TextButton(
                onClick = { showPortalConfig = !showPortalConfig },
                modifier = Modifier.testTag("toggle_portal_config_button"),
              ) {
                Text(if (showPortalConfig) "Hide" else "Configure")
                Icon(
                  if (showPortalConfig) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                  contentDescription = null,
                )
              }
            }

            AnimatedVisibility(visible = showPortalConfig) {
              Column(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                OutlinedTextField(
                  value = portalUrlInput,
                  onValueChange = { portalUrlInput = it },
                  label = { Text("Public Vercel Portal URL") },
                  placeholder = { Text("https://your-portal.vercel.app") },
                  singleLine = true,
                  modifier = Modifier.fillMaxWidth().testTag("portal_url_input"),
                )
                Button(
                  onClick = { onSavePortalUrl(portalUrlInput) },
                  modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("save_portal_url_button"),
                ) {
                  Text("Save Portal URL")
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
fun StatusPill(label: String, active: Boolean) {
  Surface(
    color =
      if (active) MaterialTheme.colorScheme.secondaryContainer
      else MaterialTheme.colorScheme.surfaceContainerHigh,
    shape = CircleShape,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Box(
        modifier =
          Modifier.size(8.dp)
            .clip(CircleShape)
            .background(
              if (active) MaterialTheme.colorScheme.secondary
              else MaterialTheme.colorScheme.tertiary
            )
      )
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color =
          if (active) MaterialTheme.colorScheme.onSecondaryContainer
          else MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
