package com.aexdeck.client.presentation.common

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aexdeck.client.BuildConfig
import com.aexdeck.client.data.protocol.AexDeckProtocol
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DeviceBatterySnapshot
import com.aexdeck.client.domain.model.DeviceIdentity
import com.aexdeck.client.domain.model.HostExtensionInfo
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.model.KeepScreenAwakePolicy
import com.aexdeck.client.domain.model.KeepScreenAwakeState
import com.aexdeck.client.presentation.theme.UbuntuMonoFontFamily
import com.aexdeck.client.presentation.theme.AexDeckColors

data class DiagnosticSnapshot(
  val appVersionName: String = BuildConfig.VERSION_NAME,
  val appVersionCode: Int = BuildConfig.VERSION_CODE,
  val buildType: String = if (BuildConfig.DEBUG) "debug" else "release",
  val protocolVersion: String = AexDeckProtocol.VERSION,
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
    appendLine("### AEXDeck — Android Diagnostics")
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
      .background(AexDeckColors.SlateBg)
      .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(16.dp))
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
        color = AexDeckColors.TextMuted,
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
          tint = if (copied) AexDeckColors.EmeraldConnected else AexDeckColors.UbuntuCoral,
          modifier = Modifier.size(14.dp),
        )
        Text(
          text = if (copied) "Copied" else "Copy Report",
          style = MaterialTheme.typography.labelSmall,
          color = if (copied) AexDeckColors.EmeraldConnected else AexDeckColors.UbuntuCoral,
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

    HorizontalDivider(color = AexDeckColors.SlateBorder.copy(alpha = 0.7f))
    Text(
      text = "Tip: Run `aexdeck doctor` on your Ubuntu host and paste both reports when filing a GitHub issue.",
      style = MaterialTheme.typography.bodySmall,
      color = AexDeckColors.TextMuted,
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
      color = AexDeckColors.TextSecondary,
    )
    Text(
      text = value,
      style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
      fontFamily = UbuntuMonoFontFamily,
      color = AexDeckColors.TextPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDiagnosticsSheet(
  snapshot: DiagnosticSnapshot,
  keepScreenAwake: Boolean,
  keepScreenAwakeMinBatteryPercent: Int,
  notificationsEnabled: Boolean,
  mutedNotificationAppsCount: Int,
  onToggleKeepScreenAwake: (Boolean) -> Unit,
  onSelectKeepScreenAwakeMinBattery: (Int) -> Unit,
  onToggleNotificationsEnabled: (Boolean) -> Unit,
  onDismiss: () -> Unit,
  hostExtensions: HostExtensionsState = HostExtensionsState(),
  onOpenExtensionTilePicker: (() -> Unit)? = null,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val batterySnapshot by rememberDeviceBatterySnapshot()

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
        .verticalScroll(rememberScrollState())
        .navigationBarsPadding()
        .padding(horizontal = 24.dp)
        .padding(bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Text(
        text = "Settings & Diagnostics",
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        color = AexDeckColors.TextPrimary,
      )
      ClientPreferencesCard(
        isConnected = snapshot.connectionState is ConnectionState.Connected,
        keepScreenAwake = keepScreenAwake,
        minBatteryPercent = keepScreenAwakeMinBatteryPercent,
        notificationsEnabled = notificationsEnabled,
        notificationsExtensionEnabled = hostExtensions.isExtensionEnabled(HostExtensionsState.EXTENSION_NOTIFICATIONS),
        mutedNotificationAppsCount = mutedNotificationAppsCount,
        batterySnapshot = batterySnapshot,
        onToggleKeepScreenAwake = onToggleKeepScreenAwake,
        onSelectMinBattery = onSelectKeepScreenAwakeMinBattery,
        onToggleNotificationsEnabled = onToggleNotificationsEnabled,
      )
      if (hostExtensions.synced) {
        HostExtensionsCard(
          hostExtensions = hostExtensions,
          onOpenExtensionTilePicker = onOpenExtensionTilePicker,
        )
      }
      AboutDiagnosticsCard(snapshot = snapshot)
    }
  }
}

@Composable
private fun HostExtensionsCard(
  hostExtensions: HostExtensionsState,
  modifier: Modifier = Modifier,
  onOpenExtensionTilePicker: (() -> Unit)? = null,
) {
  val activeCount = hostExtensions.extensions.count { it.isRunning }
  val hasPinnableActions = hostExtensions.extensions.any { it.isRunning && it.tileActions.isNotEmpty() }
  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(AexDeckColors.SlateBg)
      .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(16.dp))
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "HOST EXTENSIONS",
        style = MaterialTheme.typography.labelSmall,
        color = AexDeckColors.TextMuted,
      )
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (hostExtensions.extensions.isNotEmpty()) {
          Text(
            text = "$activeCount/${hostExtensions.extensions.size} running",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = UbuntuMonoFontFamily,
            color = AexDeckColors.TextSecondary,
          )
        }
        if (hasPinnableActions && onOpenExtensionTilePicker != null) {
          Row(
            modifier = Modifier
              .clip(RoundedCornerShape(8.dp))
              .background(AexDeckColors.AccentBlue.copy(alpha = 0.16f))
              .border(1.dp, AexDeckColors.AccentSky.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
              .clickable(onClick = onOpenExtensionTilePicker)
              .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.Add,
              contentDescription = null,
              tint = AexDeckColors.AccentSky,
              modifier = Modifier.size(13.dp),
            )
            Text(
              text = "Pin Actions",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
              color = AexDeckColors.AccentSky,
            )
          }
        }
      }
    }

    if (hostExtensions.extensions.isEmpty()) {
      Text(
        text = "No extensions installed on Ubuntu host",
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextSecondary,
      )
    } else {
      hostExtensions.extensions.forEachIndexed { index, ext ->
        if (index > 0) {
          HorizontalDivider(color = AexDeckColors.SlateBorder.copy(alpha = 0.55f))
        }
        HostExtensionRow(extension = ext)
      }
    }
  }
}

@Composable
private fun HostExtensionRow(
  extension: HostExtensionInfo,
) {
  val (statusLabel, statusColor, isSlate) = when (extension.status) {
    HostExtensionInfo.STATUS_RUNNING -> Triple("Running", AexDeckColors.EmeraldConnected, false)
    HostExtensionInfo.STATUS_DISABLED -> Triple("Disabled", AexDeckColors.TextSecondary, true)
    HostExtensionInfo.STATUS_PENDING_APPROVAL -> Triple("Pending", AexDeckColors.AmberPending, false)
    else -> Triple("Error", AexDeckColors.RoseError, false)
  }
  val pillBg = if (isSlate) AexDeckColors.SlateSurface else statusColor.copy(alpha = 0.14f)
  val pillBorder = if (isSlate) AexDeckColors.SlateBorder else statusColor.copy(alpha = 0.34f)

  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        text = extension.name.ifBlank { extension.id },
        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
        color = AexDeckColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      val meta = buildList {
        if (extension.version.isNotBlank()) add("v${extension.version}")
        if (extension.id.isNotBlank()) add(extension.id)
      }.joinToString(" · ")
      if (meta.isNotEmpty()) {
        Text(
          text = meta,
          style = MaterialTheme.typography.labelSmall,
          fontFamily = UbuntuMonoFontFamily,
          color = AexDeckColors.TextSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (extension.error.isNotBlank()) {
        Text(
          text = extension.error,
          style = MaterialTheme.typography.bodySmall,
          color = AexDeckColors.RoseError,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    Row(
      modifier = Modifier
        .clip(CircleShape)
        .background(pillBg)
        .border(1.dp, pillBorder, CircleShape)
        .padding(horizontal = 9.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Box(
        modifier = Modifier
          .size(6.dp)
          .clip(CircleShape)
          .background(statusColor),
      )
      Text(
        text = statusLabel,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        color = statusColor,
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun ClientPreferencesCard(
  isConnected: Boolean,
  keepScreenAwake: Boolean,
  minBatteryPercent: Int,
  notificationsEnabled: Boolean,
  notificationsExtensionEnabled: Boolean,
  mutedNotificationAppsCount: Int,
  batterySnapshot: DeviceBatterySnapshot,
  onToggleKeepScreenAwake: (Boolean) -> Unit,
  onSelectMinBattery: (Int) -> Unit,
  onToggleNotificationsEnabled: (Boolean) -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  val status = KeepScreenAwakePolicy.statusSummary(
    enabled = keepScreenAwake,
    isConnected = isConnected,
    batteryPercent = batterySnapshot.percent,
    isCharging = batterySnapshot.isCharging,
    minBatteryPercent = minBatteryPercent,
  )
  val statusColor = when (status.state) {
    KeepScreenAwakeState.ACTIVE -> AexDeckColors.EmeraldConnected
    KeepScreenAwakeState.PAUSED -> AexDeckColors.AmberPending
    KeepScreenAwakeState.INACTIVE -> AexDeckColors.TextMuted
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(AexDeckColors.SlateBg)
      .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(16.dp))
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(
      text = "CLIENT PREFERENCES",
      style = MaterialTheme.typography.labelSmall,
      color = AexDeckColors.TextMuted,
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(
        modifier = Modifier
          .size(34.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(
            if (keepScreenAwake) {
              AexDeckColors.UbuntuOrange.copy(alpha = 0.16f)
            } else {
              AexDeckColors.SlateSurface
            },
          ),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.LightMode,
          contentDescription = null,
          tint = if (keepScreenAwake) AexDeckColors.UbuntuCoral else AexDeckColors.TextMuted,
          modifier = Modifier.size(18.dp),
        )
      }

      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = "Keep Screen Awake",
          style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.TextPrimary,
        )
        Text(
          text = "Stay awake while connected, unless phone battery is low",
          style = MaterialTheme.typography.bodySmall,
          color = AexDeckColors.TextSecondary,
        )
      }

      Switch(
        checked = keepScreenAwake,
        onCheckedChange = { enabled ->
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onToggleKeepScreenAwake(enabled)
        },
        colors = SwitchDefaults.colors(
          checkedThumbColor = Color.White,
          checkedTrackColor = AexDeckColors.UbuntuOrange,
          uncheckedThumbColor = AexDeckColors.TextSecondary,
          uncheckedTrackColor = AexDeckColors.SlateSurface,
          uncheckedBorderColor = AexDeckColors.SlateBorder,
        ),
      )
    }

    // Live status pill
    Row(
      modifier = Modifier
        .clip(CircleShape)
        .background(statusColor.copy(alpha = 0.14f))
        .border(1.dp, statusColor.copy(alpha = 0.32f), CircleShape)
        .padding(horizontal = 10.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Box(
        modifier = Modifier
          .size(7.dp)
          .clip(CircleShape)
          .background(statusColor),
      )
      Text(
        text = status.label,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
        fontFamily = UbuntuMonoFontFamily,
        color = statusColor,
      )
    }

    // Battery threshold preset chips
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .alpha(if (keepScreenAwake) 1f else 0.45f),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Text(
        text = "Minimum Phone Battery (ignored while charging)",
        style = MaterialTheme.typography.labelSmall,
        color = AexDeckColors.TextSecondary,
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        KeepScreenAwakePolicy.PRESET_MIN_BATTERY_PERCENTS.forEach { preset ->
          val selected = KeepScreenAwakePolicy.sanitizeMinBatteryPercent(minBatteryPercent) == preset
          val chipBg = if (selected) {
            AexDeckColors.UbuntuOrange.copy(alpha = 0.2f)
          } else {
            AexDeckColors.SlateSurface
          }
          val chipBorder = if (selected) {
            AexDeckColors.UbuntuCoral.copy(alpha = 0.65f)
          } else {
            AexDeckColors.SlateBorder
          }
          Box(
            modifier = Modifier
              .weight(1f)
              .clip(RoundedCornerShape(10.dp))
              .background(chipBg)
              .border(1.dp, chipBorder, RoundedCornerShape(10.dp))
              .clickable(enabled = keepScreenAwake) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSelectMinBattery(preset)
              }
              .padding(vertical = 7.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = KeepScreenAwakePolicy.presetLabel(preset),
              style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
              ),
              fontFamily = if (preset > 0) UbuntuMonoFontFamily else MaterialTheme.typography.labelSmall.fontFamily,
              color = if (selected) AexDeckColors.UbuntuCoral else AexDeckColors.TextSecondary,
              maxLines = 1,
            )
          }
        }
      }
    }

    HorizontalDivider(color = AexDeckColors.SlateBorder.copy(alpha = 0.7f))

    // Mirror Desktop Notifications toggle
    val effectiveNotificationsActive = notificationsExtensionEnabled && notificationsEnabled
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .alpha(if (notificationsExtensionEnabled) 1f else 0.55f),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(
        modifier = Modifier
          .size(34.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(
            if (effectiveNotificationsActive) {
              AexDeckColors.AccentSky.copy(alpha = 0.16f)
            } else {
              AexDeckColors.SlateSurface
            },
          ),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = if (effectiveNotificationsActive) Icons.Rounded.Notifications else Icons.Rounded.NotificationsOff,
          contentDescription = null,
          tint = if (effectiveNotificationsActive) AexDeckColors.AccentSky else AexDeckColors.TextMuted,
          modifier = Modifier.size(18.dp),
        )
      }

      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = "Mirror Desktop Notifications",
          style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.TextPrimary,
        )
        val notifSubtitle = when {
          !notificationsExtensionEnabled -> "Install/enable Notification Mirroring extension on Ubuntu"
          !notificationsEnabled -> "Paused · desktop alerts hidden"
          mutedNotificationAppsCount > 0 ->
            "Forward Ubuntu alerts · $mutedNotificationAppsCount app${if (mutedNotificationAppsCount == 1) "" else "s"} muted"
          else -> "Forward Ubuntu alerts to Android"
        }
        Text(
          text = notifSubtitle,
          style = MaterialTheme.typography.bodySmall,
          color = AexDeckColors.TextSecondary,
        )
      }

      Switch(
        checked = notificationsEnabled,
        enabled = notificationsExtensionEnabled,
        onCheckedChange = { enabled ->
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onToggleNotificationsEnabled(enabled)
        },
        colors = SwitchDefaults.colors(
          checkedThumbColor = Color.White,
          checkedTrackColor = AexDeckColors.UbuntuOrange,
          uncheckedThumbColor = AexDeckColors.TextSecondary,
          uncheckedTrackColor = AexDeckColors.SlateSurface,
          uncheckedBorderColor = AexDeckColors.SlateBorder,
        ),
      )
    }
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
        text = "About & Diagnostics",
        style = MaterialTheme.typography.titleMedium,
        color = AexDeckColors.TextPrimary,
      )
      AboutDiagnosticsCard(snapshot = snapshot)
    }
  }
}
