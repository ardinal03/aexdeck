package com.ucp.client.presentation.pairing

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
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
import com.ucp.client.R
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DeviceIdentity
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.model.SavedHost
import com.ucp.client.presentation.theme.UbuntuMonoFontFamily
import com.ucp.client.presentation.theme.UcpColors
import kotlinx.collections.immutable.ImmutableList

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
    containerColor = UcpColors.SlateSurface,
    contentColor = UcpColors.TextPrimary,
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
          is ConnectionState.Connected -> UcpColors.EmeraldConnected
          is ConnectionState.PendingApproval -> UcpColors.AmberPending
          is ConnectionState.Error -> UcpColors.RoseError
          else -> UcpColors.UbuntuOrange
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
                  tint = UcpColors.EmeraldConnected,
                  modifier = Modifier.size(28.dp),
                )
              }
            }
            is ConnectionState.Error -> Icon(
              imageVector = Icons.Rounded.ErrorOutline,
              contentDescription = "Error",
              tint = UcpColors.RoseError,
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
            color = UcpColors.TextPrimary,
          )
          if (host != null) {
            Text(
              text = "${host.name} · ${host.address}:${host.tcpPort}",
              style = MaterialTheme.typography.bodySmall,
              fontFamily = UbuntuMonoFontFamily,
              color = UcpColors.TextSecondary,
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
              .background(UcpColors.SlateBg)
              .border(1.dp, UcpColors.AmberPending.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
              .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = "Confirm this pairing request on your Ubuntu desktop dialog.",
              style = MaterialTheme.typography.bodyMedium,
              color = UcpColors.TextPrimary,
            )
            if (identity != null) {
              HorizontalDivider(color = UcpColors.SlateBorder)
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = "THIS DEVICE",
                    style = MaterialTheme.typography.labelSmall,
                    color = UcpColors.TextMuted,
                  )
                  Text(
                    text = identity.deviceName,
                    style = MaterialTheme.typography.titleSmall,
                    color = UcpColors.TextPrimary,
                  )
                  Text(
                    text = identity.deviceId.take(20) + "...",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = UbuntuMonoFontFamily,
                    color = UcpColors.AmberPending,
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
                    tint = if (copiedId) UcpColors.EmeraldConnected else UcpColors.TextSecondary,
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
            Text("Cancel Pairing", color = UcpColors.TextPrimary)
          }
        }

        is ConnectionState.Connecting -> {
          Text(
            text = "Verifying Ed25519 cryptographic identity over TLS...",
            style = MaterialTheme.typography.bodySmall,
            color = UcpColors.TextSecondary,
          )
          OutlinedButton(
            onClick = onCancel,
            modifier = Modifier
              .fillMaxWidth()
              .height(48.dp),
            shape = RoundedCornerShape(14.dp),
          ) {
            Text("Cancel", color = UcpColors.TextPrimary)
          }
        }

        is ConnectionState.Connected -> {
          Text(
            text = "Trusted session active. Opening Macropad...",
            style = MaterialTheme.typography.bodyMedium,
            color = UcpColors.EmeraldConnected,
          )
          Button(
            onClick = onContinue,
            modifier = Modifier
              .fillMaxWidth()
              .height(48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = UcpColors.EmeraldConnected,
              contentColor = UcpColors.SlateBg,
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
              .background(UcpColors.RoseError.copy(alpha = 0.12f))
              .border(1.dp, UcpColors.RoseError.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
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
              Text("Close", color = UcpColors.TextPrimary)
            }
            if (selectedHost != null) {
              Button(
                onClick = onRetry,
                modifier = Modifier
                  .weight(1f)
                  .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = UcpColors.UbuntuOrange),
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
    done -> UcpColors.EmeraldConnected
    active -> UcpColors.UbuntuCoral
    else -> UcpColors.SlateBorder
  }
  Row(
    modifier = modifier
      .clip(RoundedCornerShape(12.dp))
      .background(if (active || done) accent.copy(alpha = 0.12f) else UcpColors.SlateBg)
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
        color = if (done || active) accent else UcpColors.TextMuted,
      )
    }
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = if (active || done) UcpColors.TextPrimary else UcpColors.TextMuted,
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
    containerColor = UcpColors.SlateSurface,
    contentColor = UcpColors.TextPrimary,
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
        color = UcpColors.TextPrimary,
      )
      Text(
        text = "Fallback if local discovery is blocked. Default port is $defaultTcpPort.",
        style = MaterialTheme.typography.bodySmall,
        color = UcpColors.TextSecondary,
      )
      OutlinedTextField(
        value = manualAddress,
        onValueChange = onAddressChange,
        label = { Text("Host IP or IP:port") },
        placeholder = { Text("192.168.1.10:$defaultTcpPort", color = UcpColors.TextMuted) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = UcpColors.UbuntuOrange,
          unfocusedBorderColor = UcpColors.SlateBorder,
          focusedContainerColor = UcpColors.SlateBg,
          unfocusedContainerColor = UcpColors.SlateBg,
          focusedTextColor = UcpColors.TextPrimary,
          unfocusedTextColor = UcpColors.TextPrimary,
          cursorColor = UcpColors.UbuntuOrange,
        ),
      )
      Button(
        onClick = onConnect,
        enabled = manualAddress.isNotBlank(),
        modifier = Modifier
          .fillMaxWidth()
          .height(50.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = UcpColors.UbuntuOrange),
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
  onToggleDevMode: (Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val clipboard = LocalClipboardManager.current
  var copied by remember { mutableStateOf(false) }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = UcpColors.SlateSurface,
    contentColor = UcpColors.TextPrimary,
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
        color = UcpColors.TextPrimary,
      )

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(16.dp))
          .background(UcpColors.SlateBg)
          .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(16.dp))
          .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Development Ports",
            style = MaterialTheme.typography.titleSmall,
            color = UcpColors.TextPrimary,
          )
          Text(
            text = if (devMode) "Active: TCP 18443 / UDP 18444" else "Production: TCP 8443 / UDP 8444",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = UbuntuMonoFontFamily,
            color = if (devMode) UcpColors.AmberPending else UcpColors.TextSecondary,
          )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
          checked = devMode,
          onCheckedChange = onToggleDevMode,
          colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = UcpColors.UbuntuOrange,
            uncheckedThumbColor = UcpColors.TextSecondary,
            uncheckedTrackColor = UcpColors.SlateSurfaceHigh,
          ),
        )
      }

      if (identity != null) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(UcpColors.SlateBg)
            .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(16.dp))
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
              color = UcpColors.TextMuted,
            )
            Text(
              text = if (copied) "Copied" else "Copy ID",
              style = MaterialTheme.typography.labelSmall,
              color = if (copied) UcpColors.EmeraldConnected else UcpColors.UbuntuCoral,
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
            color = UcpColors.TextPrimary,
          )
          Text(
            text = identity.deviceId,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = UbuntuMonoFontFamily,
            color = UcpColors.TextSecondary,
          )
          Text(
            text = "Encrypted with Android Keystore — stays trusted across IP and Wi-Fi/LAN changes.",
            style = MaterialTheme.typography.bodySmall,
            color = UcpColors.TextMuted,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostListSheet(
  hosts: ImmutableList<DiscoveredHost>,
  savedHosts: ImmutableList<SavedHost>,
  connectedHostKey: String?,
  onHostClick: (DiscoveredHost) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = UcpColors.SlateSurface,
    contentColor = UcpColors.TextPrimary,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 24.dp)
        .padding(bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text(
        text = "Ubuntu Hosts",
        style = MaterialTheme.typography.titleMedium,
        color = UcpColors.TextPrimary,
      )
      LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (hosts.isNotEmpty()) {
          item(key = "hdr_nearby") {
            Text(
              text = "DISCOVERED NEARBY (${hosts.size})",
              style = MaterialTheme.typography.labelSmall,
              color = UcpColors.TextMuted,
            )
          }
          items(hosts, key = { "nearby:${it.address}:${it.tcpPort}" }) { host ->
            HostRowCard(
              name = host.name,
              subtitle = "${host.address}:${host.tcpPort} · ${host.source.uppercase()}",
              isConnected = "${host.address}:${host.tcpPort}" == connectedHostKey,
              isSavedHistory = false,
              onClick = {
                onDismiss()
                onHostClick(host)
              },
            )
          }
        }

        val nearbyKeys = hosts.map { "${it.address}:${it.tcpPort}" }.toSet()
        val recentOnly = savedHosts.filterNot { "${it.address}:${it.tcpPort}" in nearbyKeys }
        if (recentOnly.isNotEmpty()) {
          item(key = "hdr_recent") {
            Text(
              text = "RECENTLY CONNECTED",
              style = MaterialTheme.typography.labelSmall,
              color = UcpColors.TextMuted,
              modifier = Modifier.padding(top = 6.dp),
            )
          }
          items(recentOnly, key = { "saved:${it.address}:${it.tcpPort}" }) { saved ->
            HostRowCard(
              name = saved.name,
              subtitle = "${saved.address}:${saved.tcpPort} · SAVED",
              isConnected = "${saved.address}:${saved.tcpPort}" == connectedHostKey,
              isSavedHistory = true,
              onClick = {
                onDismiss()
                onHostClick(saved.toDiscoveredHost())
              },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun HostRowCard(
  name: String,
  subtitle: String,
  isConnected: Boolean,
  isSavedHistory: Boolean,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(UcpColors.SlateBg)
      .border(
        width = 1.dp,
        color = if (isConnected) UcpColors.EmeraldConnected else UcpColors.SlateBorder,
        shape = RoundedCornerShape(16.dp),
      )
      .clickable(onClick = onClick)
      .padding(14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(
      modifier = Modifier
        .size(40.dp)
        .clip(CircleShape)
        .background(
          when {
            isConnected -> UcpColors.EmeraldConnected.copy(alpha = 0.16f)
            isSavedHistory -> UcpColors.SlateSurfaceHigh
            else -> UcpColors.UbuntuOrange.copy(alpha = 0.16f)
          },
        ),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = if (isSavedHistory) Icons.Rounded.History else Icons.Rounded.Computer,
        contentDescription = name,
        tint = when {
          isConnected -> UcpColors.EmeraldConnected
          isSavedHistory -> UcpColors.TextSecondary
          else -> UcpColors.UbuntuCoral
        },
        modifier = Modifier.size(20.dp),
      )
    }
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = name,
        style = MaterialTheme.typography.titleSmall,
        color = UcpColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        fontFamily = UbuntuMonoFontFamily,
        color = UcpColors.TextSecondary,
      )
    }
    Text(
      text = if (isConnected) "Active" else "Connect",
      style = MaterialTheme.typography.labelMedium,
      color = if (isConnected) UcpColors.EmeraldConnected else UcpColors.UbuntuCoral,
    )
  }
}
