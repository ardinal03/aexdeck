package com.aexdeck.client.presentation.pairing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.rememberLottieComposition
import com.aexdeck.client.R
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DeviceIdentity
import com.aexdeck.client.domain.model.DiscoveredHost
import com.aexdeck.client.presentation.common.AboutDiagnosticsCard
import com.aexdeck.client.presentation.common.DiagnosticSnapshot
import com.aexdeck.client.presentation.theme.UbuntuMonoFontFamily
import com.aexdeck.client.presentation.theme.AexDeckColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairingProgressSheet(
  connectionState: ConnectionState,
  selectedHost: DiscoveredHost?,
  identity: DeviceIdentity?,
  onCancel: () -> Unit,
  onRetry: () -> Unit,
  onDismiss: () -> Unit,
  onContinue: () -> Unit = onDismiss,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val clipboard = LocalClipboardManager.current
  var copiedId by remember { mutableStateOf(false) }
  val successComposition by rememberLottieComposition(
    LottieCompositionSpec.RawRes(R.raw.lottie_pairing_success),
  )

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = AexDeckColors.SlateSurface,
    contentColor = AexDeckColors.TextPrimary,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 24.dp)
        .padding(bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      val host = when (connectionState) {
        is ConnectionState.Connecting -> connectionState.host
        is ConnectionState.PendingApproval -> connectionState.host
        is ConnectionState.Connected -> connectionState.host
        else -> selectedHost
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        val statusAccent = when (connectionState) {
          is ConnectionState.Connected -> AexDeckColors.EmeraldConnected
          is ConnectionState.PendingApproval -> AexDeckColors.AmberPending
          is ConnectionState.Error -> AexDeckColors.RoseError
          else -> AexDeckColors.UbuntuOrange
        }
        Box(
          modifier = Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(statusAccent.copy(alpha = 0.14f))
            .border(1.5.dp, statusAccent.copy(alpha = 0.65f), CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          when (connectionState) {
            is ConnectionState.Connected -> {
              if (successComposition != null) {
                LottieAnimation(
                  composition = successComposition,
                  iterations = 1,
                  modifier = Modifier.size(48.dp),
                )
              } else {
                Icon(
                  imageVector = Icons.Rounded.CheckCircle,
                  contentDescription = "Connected",
                  tint = AexDeckColors.EmeraldConnected,
                  modifier = Modifier.size(28.dp),
                )
              }
            }
            is ConnectionState.Error -> Icon(
              imageVector = Icons.Rounded.ErrorOutline,
              contentDescription = "Error",
              tint = AexDeckColors.RoseError,
              modifier = Modifier.size(26.dp),
            )
            else -> CircularProgressIndicator(
              modifier = Modifier.size(24.dp),
              color = statusAccent,
              strokeWidth = 2.4.dp,
            )
          }
        }

        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = when (connectionState) {
              is ConnectionState.Connecting -> "Connecting to Host..."
              is ConnectionState.PendingApproval -> "Waiting for Approval"
              is ConnectionState.Connected -> "Connected!"
              is ConnectionState.Error -> "Connection Failed"
              ConnectionState.Disconnected -> "Disconnected"
            },
            style = MaterialTheme.typography.titleMedium,
            color = AexDeckColors.TextPrimary,
          )
          if (host != null) {
            Text(
              text = "${host.name} · ${host.address}:${host.tcpPort}",
              style = MaterialTheme.typography.bodySmall,
              fontFamily = UbuntuMonoFontFamily,
              color = AexDeckColors.TextSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }

      if (connectionState !is ConnectionState.Error) {
        val step1Done = connectionState is ConnectionState.PendingApproval ||
          connectionState is ConnectionState.Connected
        val step2Active = connectionState is ConnectionState.PendingApproval
        val step2Done = connectionState is ConnectionState.Connected

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          StepPill(
            step = "1",
            label = "Secure TLS",
            active = connectionState is ConnectionState.Connecting,
            done = step1Done,
            modifier = Modifier.weight(1f),
          )
          StepPill(
            step = "2",
            label = "Ubuntu Approval",
            active = step2Active,
            done = step2Done,
            modifier = Modifier.weight(1f),
          )
        }
      }

      when (connectionState) {
        is ConnectionState.PendingApproval -> {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(16.dp))
              .background(AexDeckColors.SlateBg)
              .border(1.dp, AexDeckColors.AmberPending.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
              .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = "Confirm this pairing request on your Ubuntu desktop dialog.",
              style = MaterialTheme.typography.bodyMedium,
              color = AexDeckColors.TextPrimary,
            )
            if (identity != null) {
              HorizontalDivider(color = AexDeckColors.SlateBorder)
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = "THIS DEVICE",
                    style = MaterialTheme.typography.labelSmall,
                    color = AexDeckColors.TextMuted,
                  )
                  Text(
                    text = identity.deviceName,
                    style = MaterialTheme.typography.titleSmall,
                    color = AexDeckColors.TextPrimary,
                  )
                  Text(
                    text = identity.deviceId.take(20) + "...",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = UbuntuMonoFontFamily,
                    color = AexDeckColors.AmberPending,
                  )
                }
                IconButton(
                  onClick = {
                    clipboard.setText(AnnotatedString(identity.deviceId))
                    copiedId = true
                  },
                ) {
                  Icon(
                    imageVector = if (copiedId) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                    contentDescription = "Copy Device ID",
                    tint = if (copiedId) AexDeckColors.EmeraldConnected else AexDeckColors.TextSecondary,
                    modifier = Modifier.size(20.dp),
                  )
                }
              }
            }
          }

          OutlinedButton(
            onClick = onCancel,
            modifier = Modifier
              .fillMaxWidth()
              .height(48.dp),
            shape = RoundedCornerShape(14.dp),
          ) {
            Text("Cancel Pairing", color = AexDeckColors.TextPrimary)
          }
        }

        is ConnectionState.Connecting -> {
          Text(
            text = "Verifying Ed25519 cryptographic identity over TLS...",
            style = MaterialTheme.typography.bodySmall,
            color = AexDeckColors.TextSecondary,
          )
          OutlinedButton(
            onClick = onCancel,
            modifier = Modifier
              .fillMaxWidth()
              .height(48.dp),
            shape = RoundedCornerShape(14.dp),
          ) {
            Text("Cancel", color = AexDeckColors.TextPrimary)
          }
        }

        is ConnectionState.Connected -> {
          Text(
            text = "Trusted session active. Opening Macropad...",
            style = MaterialTheme.typography.bodyMedium,
            color = AexDeckColors.EmeraldConnected,
          )
          Button(
            onClick = onContinue,
            modifier = Modifier
              .fillMaxWidth()
              .height(48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = AexDeckColors.EmeraldConnected,
              contentColor = AexDeckColors.SlateBg,
            ),
          ) {
            Text("Continue", style = MaterialTheme.typography.labelLarge)
          }
        }

        is ConnectionState.Error -> {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(14.dp))
              .background(AexDeckColors.RoseError.copy(alpha = 0.12f))
              .border(1.dp, AexDeckColors.RoseError.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
              .padding(14.dp),
          ) {
            Text(
              text = connectionState.message,
              style = MaterialTheme.typography.bodyMedium,
              color = Color(0xFFFCA5A5),
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            OutlinedButton(
              onClick = onDismiss,
              modifier = Modifier
                .weight(1f)
                .height(48.dp),
              shape = RoundedCornerShape(14.dp),
            ) {
              Text("Close", color = AexDeckColors.TextPrimary)
            }
            if (selectedHost != null) {
              Button(
                onClick = onRetry,
                modifier = Modifier
                  .weight(1f)
                  .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AexDeckColors.UbuntuOrange),
              ) {
                Text("Retry")
              }
            }
          }
        }

        ConnectionState.Disconnected -> Unit
      }
    }
  }
}

@Composable
private fun StepPill(
  step: String,
  label: String,
  active: Boolean,
  done: Boolean,
  modifier: Modifier = Modifier,
) {
  val accent = when {
    done -> AexDeckColors.EmeraldConnected
    active -> AexDeckColors.UbuntuCoral
    else -> AexDeckColors.SlateBorder
  }
  Row(
    modifier = modifier
      .clip(RoundedCornerShape(12.dp))
      .background(if (active || done) accent.copy(alpha = 0.12f) else AexDeckColors.SlateBg)
      .border(1.dp, accent.copy(alpha = if (active || done) 0.55f else 0.7f), RoundedCornerShape(12.dp))
      .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Box(
      modifier = Modifier
        .size(20.dp)
        .clip(CircleShape)
        .background(accent.copy(alpha = if (active || done) 0.25f else 0.35f)),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = if (done) "✓" else step,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
        color = if (done || active) accent else AexDeckColors.TextMuted,
      )
    }
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = if (active || done) AexDeckColors.TextPrimary else AexDeckColors.TextMuted,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManualIpSheet(
  manualAddress: String,
  defaultTcpPort: Int,
  onAddressChange: (String) -> Unit,
  onConnect: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = AexDeckColors.SlateSurface,
    contentColor = AexDeckColors.TextPrimary,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 24.dp)
        .padding(bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Text(
        text = "Manual IP Connection",
        style = MaterialTheme.typography.titleMedium,
        color = AexDeckColors.TextPrimary,
      )
      Text(
        text = "Fallback if local discovery is blocked. Default port is $defaultTcpPort.",
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextSecondary,
      )
      OutlinedTextField(
        value = manualAddress,
        onValueChange = onAddressChange,
        label = { Text("Host IP or IP:port") },
        placeholder = { Text("192.168.1.10:$defaultTcpPort", color = AexDeckColors.TextMuted) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = AexDeckColors.UbuntuOrange,
          unfocusedBorderColor = AexDeckColors.SlateBorder,
          focusedContainerColor = AexDeckColors.SlateBg,
          unfocusedContainerColor = AexDeckColors.SlateBg,
          focusedTextColor = AexDeckColors.TextPrimary,
          unfocusedTextColor = AexDeckColors.TextPrimary,
          cursorColor = AexDeckColors.UbuntuOrange,
        ),
      )
      Button(
        onClick = onConnect,
        enabled = manualAddress.isNotBlank(),
        modifier = Modifier
          .fillMaxWidth()
          .height(50.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = AexDeckColors.UbuntuOrange),
      ) {
        Text("Connect", style = MaterialTheme.typography.labelLarge)
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairingSettingsSheet(
  devMode: Boolean,
  identity: DeviceIdentity?,
  connectionState: ConnectionState = ConnectionState.Disconnected,
  isLocalNetworkAvailable: Boolean = true,
  onToggleDevMode: (Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val clipboard = LocalClipboardManager.current
  var copied by remember { mutableStateOf(false) }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = AexDeckColors.SlateSurface,
    contentColor = AexDeckColors.TextPrimary,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 24.dp)
        .padding(bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Text(
        text = "Connection Settings",
        style = MaterialTheme.typography.titleMedium,
        color = AexDeckColors.TextPrimary,
      )

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(16.dp))
          .background(AexDeckColors.SlateBg)
          .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(16.dp))
          .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Development Ports",
            style = MaterialTheme.typography.titleSmall,
            color = AexDeckColors.TextPrimary,
          )
          Text(
            text = if (devMode) "Active: TCP 18443 / UDP 18444" else "Production: TCP 8443 / UDP 8444",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = UbuntuMonoFontFamily,
            color = if (devMode) AexDeckColors.AmberPending else AexDeckColors.TextSecondary,
          )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
          checked = devMode,
          onCheckedChange = onToggleDevMode,
          colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = AexDeckColors.UbuntuOrange,
            uncheckedThumbColor = AexDeckColors.TextSecondary,
            uncheckedTrackColor = AexDeckColors.SlateSurfaceHigh,
          ),
        )
      }

      if (identity != null) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AexDeckColors.SlateBg)
            .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(16.dp))
            .padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = "THIS DEVICE IDENTITY",
              style = MaterialTheme.typography.labelSmall,
              color = AexDeckColors.TextMuted,
            )
            Text(
              text = if (copied) "Copied" else "Copy ID",
              style = MaterialTheme.typography.labelSmall,
              color = if (copied) AexDeckColors.EmeraldConnected else AexDeckColors.UbuntuCoral,
              modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable {
                  clipboard.setText(AnnotatedString(identity.deviceId))
                  copied = true
                }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            )
          }
          Text(
            text = identity.deviceName,
            style = MaterialTheme.typography.titleSmall,
            color = AexDeckColors.TextPrimary,
          )
          Text(
            text = identity.deviceId,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = UbuntuMonoFontFamily,
            color = AexDeckColors.TextSecondary,
          )
          Text(
            text = "Encrypted with Android Keystore — stays trusted across IP and Wi-Fi/LAN changes.",
            style = MaterialTheme.typography.bodySmall,
            color = AexDeckColors.TextMuted,
          )
        }
      }

      AboutDiagnosticsCard(
        snapshot = DiagnosticSnapshot(
          connectionState = connectionState,
          isLocalNetworkAvailable = isLocalNetworkAvailable,
          devMode = devMode,
          identity = identity,
        ),
      )
    }
  }
}
