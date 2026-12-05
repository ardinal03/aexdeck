package com.ucp.client.presentation.common

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ucp.client.BuildConfig
import com.ucp.client.data.protocol.UcpProtocol
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DeviceIdentity
import com.ucp.client.presentation.theme.UbuntuMonoFontFamily
import com.ucp.client.presentation.theme.UcpColors

data class DiagnosticSnapshot(
  val appVersionName: String = BuildConfig.VERSION_NAME,
  val appVersionCode: Int = BuildConfig.VERSION_CODE,
  val buildType: String = if (BuildConfig.DEBUG) "debug" else "release",
  val protocolVersion: String = UcpProtocol.VERSION,
  val androidRelease: String = Build.VERSION.RELEASE.orEmpty().ifBlank { "unknown" },
  val androidSdk: Int = Build.VERSION.SDK_INT,
  val deviceModel: String = listOf(Build.MANUFACTURER.orEmpty(), Build.MODEL.orEmpty())
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .distinct()
    .joinToString(" ")
    .ifBlank { "Android" },
  val connectionState: ConnectionState = ConnectionState.Disconnected,
  val isLocalNetworkAvailable: Boolean = true,
  val devMode: Boolean? = null,
  val lastPingMs: Long? = null,
  val identity: DeviceIdentity? = null,
)

object DiagnosticReportFormatter {
  fun format(snapshot: DiagnosticSnapshot): String = buildString {
    appendLine("### Ubuntu Control Panel — Android Diagnostics")
    appendLine("- App: v${snapshot.appVersionName} (${snapshot.appVersionCode}, ${snapshot.buildType})")
    appendLine("- Protocol: ${snapshot.protocolVersion} (TLS 1.2+ / Ed25519)")
    appendLine("- Device: ${snapshot.deviceModel} (Android ${snapshot.androidRelease}, API ${snapshot.androidSdk})")
    appendLine("- Local Network: ${if (snapshot.isLocalNetworkAvailable) "available" else "unavailable"}")
    snapshot.devMode?.let { isDev ->
      val ports = if (isDev) "dev (TCP 18443 / UDP 18444)" else "prod (TCP 8443 / UDP 8444)"
      appendLine("- Port Mode: $ports")
    }
    snapshot.identity?.let { id ->
      appendLine("- Client ID: ${id.deviceId.take(12)}...")
    }
    when (val cs = snapshot.connectionState) {
      is ConnectionState.Connected -> {
        appendLine("- Session: connected")
        appendLine("- Host: ${cs.host.name} (${cs.host.address}:${cs.host.tcpPort}, via ${cs.host.source})")
        appendLine("- Host Version: ${cs.hostVersion.ifBlank { "unknown" }}")
        appendLine("- Host ID: ${cs.hostId.take(12)}...")
        snapshot.lastPingMs?.let { appendLine("- Last Ping: ${it} ms") }
      }
      is ConnectionState.Connecting -> {
        appendLine("- Session: connecting (${cs.host.address}:${cs.host.tcpPort})")
      }
      is ConnectionState.PendingApproval -> {
        appendLine("- Session: pending_approval (${cs.host.address}:${cs.host.tcpPort})")
      }
      is ConnectionState.Error -> {
        appendLine("- Session: error (${cs.message})")
      }
      ConnectionState.Disconnected -> {
        appendLine("- Session: disconnected")
      }
    }
  }.trimEnd()
}

@Composable
fun AboutDiagnosticsCard(
  snapshot: DiagnosticSnapshot,
  modifier: Modifier = Modifier,
) {
  val clipboard = LocalClipboardManager.current
  var copied by remember { mutableStateOf(false) }
  val connected = snapshot.connectionState as? ConnectionState.Connected

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(UcpColors.SlateBg)
      .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(16.dp))
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "ABOUT & DIAGNOSTICS",
        style = MaterialTheme.typography.labelSmall,
        color = UcpColors.TextMuted,
      )
      Row(
        modifier = Modifier
          .clip(RoundedCornerShape(8.dp))
          .clickable {
            clipboard.setText(AnnotatedString(DiagnosticReportFormatter.format(snapshot)))
            copied = true
          }
          .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Icon(
          imageVector = if (copied) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
          contentDescription = "Copy diagnostic report",
          tint = if (copied) UcpColors.EmeraldConnected else UcpColors.UbuntuCoral,
          modifier = Modifier.size(14.dp),
        )
        Text(
          text = if (copied) "Copied" else "Copy Report",
          style = MaterialTheme.typography.labelSmall,
          color = if (copied) UcpColors.EmeraldConnected else UcpColors.UbuntuCoral,
        )
      }
    }

    DiagnosticRow("Client", "v${snapshot.appVersionName} (${snapshot.buildType})")
    DiagnosticRow("Protocol", "${snapshot.protocolVersion} · TLS + Ed25519")
    if (connected != null) {
      DiagnosticRow(
        "Host",
        "${connected.host.address}:${connected.host.tcpPort} (${connected.host.source.uppercase()})",
      )
      DiagnosticRow(
        "Host Version",
        connected.hostVersion.ifBlank { "unknown" },
      )
      snapshot.lastPingMs?.let { pingMs ->
        DiagnosticRow("Latency", "$pingMs ms")
      }
    } else {
      val statusLabel = when (val cs = snapshot.connectionState) {
        is ConnectionState.Error -> "Error"
        is ConnectionState.Connecting -> "Connecting"
        is ConnectionState.PendingApproval -> "Pending approval"
        else -> "Disconnected"
      }
      DiagnosticRow("Session", statusLabel)
    }
    DiagnosticRow(
      "Local Network",
      if (snapshot.isLocalNetworkAvailable) "Online" else "Offline",
    )

    HorizontalDivider(color = UcpColors.SlateBorder.copy(alpha = 0.7f))
    Text(
      text = "Tip: Run `ubuntu-control-panel doctor` on your Ubuntu host and paste both reports when filing a GitHub issue.",
      style = MaterialTheme.typography.bodySmall,
      color = UcpColors.TextMuted,
    )
  }
}

@Composable
private fun DiagnosticRow(
  label: String,
  value: String,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = UcpColors.TextSecondary,
    )
    Text(
      text = value,
      style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
      fontFamily = UbuntuMonoFontFamily,
      color = UcpColors.TextPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutDiagnosticsSheet(
  snapshot: DiagnosticSnapshot,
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
        text = "About & Diagnostics",
        style = MaterialTheme.typography.titleMedium,
        color = UcpColors.TextPrimary,
      )
      AboutDiagnosticsCard(snapshot = snapshot)
    }
  }
}
