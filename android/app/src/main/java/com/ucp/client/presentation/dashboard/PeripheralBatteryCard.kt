package com.ucp.client.presentation.dashboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.HeadsetMic
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tablet
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ucp.client.domain.model.BatteryComponent
import com.ucp.client.domain.model.BatteryDevice
import com.ucp.client.domain.model.BatteryPowerState
import com.ucp.client.domain.model.BatterySeverity
import com.ucp.client.domain.model.BatteryState
import com.ucp.client.presentation.theme.UbuntuMonoFontFamily
import com.ucp.client.presentation.theme.UcpColors
import kotlin.collections.List
import kotlin.collections.filter
import kotlin.collections.first
import kotlin.collections.firstOrNull
import kotlin.collections.isEmpty
import kotlin.collections.isNotEmpty
import kotlin.collections.joinToString
import kotlin.collections.map
import kotlin.collections.mutableListOf
import kotlin.collections.plusAssign
import kotlin.sequences.firstOrNull
import kotlin.sequences.joinToString
import kotlin.text.category
import kotlin.text.firstOrNull
import kotlin.text.isEmpty
import kotlin.text.isNotEmpty
import kotlin.text.lowercase
import kotlin.text.replaceFirstChar
import kotlin.text.trim
import kotlin.text.uppercase

fun batteryIconForCategory(category: String): ImageVector = when (category.trim().lowercase()) {
  "laptop", "computer" -> Icons.Rounded.Laptop
  "headset" -> Icons.Rounded.HeadsetMic
  "headphones", "audio" -> Icons.Rounded.Headphones
  "speaker" -> Icons.Rounded.Speaker
  "mouse" -> Icons.Rounded.Mouse
  "keyboard" -> Icons.Rounded.Keyboard
  "gamepad" -> Icons.Rounded.SportsEsports
  "phone" -> Icons.Rounded.Smartphone
  "tablet" -> Icons.Rounded.Tablet
  "pen" -> Icons.Rounded.Draw
  "wearable" -> Icons.Rounded.Watch
  else -> Icons.Rounded.BatteryStd
}

fun batteryAccentColor(severity: BatterySeverity): Color = when (severity) {
  BatterySeverity.CHARGING -> UcpColors.EmeraldConnected
  BatterySeverity.CRITICAL -> UcpColors.RoseError
  BatterySeverity.LOW -> UcpColors.AmberPending
  BatterySeverity.NORMAL -> UcpColors.EmeraldConnected
}

fun batteryPercentTextColor(severity: BatterySeverity): Color = when (severity) {
  BatterySeverity.CHARGING -> UcpColors.EmeraldConnected
  BatterySeverity.CRITICAL -> UcpColors.RoseError
  BatterySeverity.LOW -> UcpColors.AmberPending
  BatterySeverity.NORMAL -> UcpColors.TextPrimary
}

fun formatBatteryDuration(seconds: Long): String? {
  if (seconds <= 0L) return null
  val totalMinutes = (seconds + 30L) / 60L
  if (totalMinutes <= 0L) return "<1m"
  val hours = totalMinutes / 60L
  val minutes = totalMinutes % 60L
  return when {
    hours > 0L && minutes > 0L -> "${hours}h ${minutes}m"
    hours > 0L -> "${hours}h"
    else -> "${minutes}m"
  }
}

fun formatRelativeUpdateTime(updatedAtSec: Long, nowEpochSec: Long = System.currentTimeMillis() / 1_000L): String? {
  if (updatedAtSec <= 0L) return null
  val delta = (nowEpochSec - updatedAtSec).coerceAtLeast(0L)
  return when {
    delta < 45L -> "Updated just now"
    delta < 3_600L -> "Updated ${delta / 60L}m ago"
    delta < 86_400L -> "Updated ${delta / 3_600L}h ago"
    else -> "Updated ${delta / 86_400L}d ago"
  }
}

fun formatBlueZHintMessage(missingDevices: List<String>): String {
  val clean = missingDevices.map { it.trim() }.filter { it.isNotEmpty() }
  return when (clean.size) {
    0 -> "Bluetooth peripheral connected without battery info. Run scripts/setup-bluez-battery.sh on Ubuntu to enable BlueZ battery reporting."
    1 -> "${clean.first()} connected without battery info. Run scripts/setup-bluez-battery.sh on Ubuntu to enable BlueZ battery reporting."
    else -> "${clean.size} Bluetooth devices connected without battery info. Run scripts/setup-bluez-battery.sh on Ubuntu to enable BlueZ battery reporting."
  }
}

fun formatBatteryComponentStatus(component: BatteryComponent): String? {
  if (!component.available) {
    return if (component.id.equals("case", ignoreCase = true)) "Closed" else "Offline"
  }
  if (component.charging) return "Charging"
  if (component.stale) return "Last seen"
  return when (component.placement.trim().lowercase()) {
    "wearing" -> "In ear"
    "in_open_case", "in_closed_case" -> "In case"
    "idle" -> "Outside"
    "charging" -> "Charging"
    else -> null
  }
}

fun buildBatteryDetailMetaParts(
  device: BatteryDevice,
  nowEpochSec: Long = System.currentTimeMillis() / 1_000L,
): List<String> {
  val parts = mutableListOf<String>()
  if (device.isCoarse) {
    val label = device.coarseLevel.trim().replaceFirstChar { it.uppercase() }
    parts += if (label.isNotEmpty()) "Approximate ($label)" else "Approximate level"
  }
  when (device.powerState) {
    BatteryPowerState.DISCHARGING, BatteryPowerState.PENDING_DISCHARGE -> {
      formatBatteryDuration(device.timeToEmptySec)?.let { parts += "$it left" }
    }
    BatteryPowerState.CHARGING, BatteryPowerState.PENDING_CHARGE -> {
      formatBatteryDuration(device.timeToFullSec)?.let { parts += "$it to full" }
    }
    else -> Unit
  }
  if (device.capacityPercent > 0) {
    parts += "Health ${device.capacityPercent}%"
  }
  formatRelativeUpdateTime(device.updatedAtSec, nowEpochSec)?.let { parts += it }
  return parts
}

@Composable
fun PeripheralBatteryCard(
  batteryState: BatteryState,
  selectedDeviceId: String?,
  isRefreshing: Boolean,
  onSelectDevice: (String) -> Unit,
  onRefresh: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val haptics = LocalHapticFeedback.current
  val selectedDevice = remember(batteryState.devices, selectedDeviceId) {
    batteryState.devices.firstOrNull { it.id == selectedDeviceId }
  }

  val cardBorderColor = when {
    !batteryState.available -> UcpColors.RoseError.copy(alpha = 0.4f)
    batteryState.hasCriticalDevice -> UcpColors.RoseError.copy(alpha = 0.45f)
    batteryState.hasLowDevice -> UcpColors.AmberPending.copy(alpha = 0.45f)
    else -> UcpColors.SlateBorder
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(22.dp))
      .background(UcpColors.SlateSurface)
      .border(width = 1.dp, color = cardBorderColor, shape = RoundedCornerShape(22.dp))
      .animateContentSize()
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Header Row
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = "POWER & PERIPHERALS",
          style = MaterialTheme.typography.labelSmall,
          color = UcpColors.TextMuted,
        )
        if (batteryState.available && batteryState.devices.isNotEmpty()) {
          val countText = if (batteryState.devices.size == 1) "1 device" else "${batteryState.devices.size} devices"
          Text(
            text = countText,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = UbuntuMonoFontFamily,
            color = UcpColors.TextSecondary,
            modifier = Modifier
              .clip(RoundedCornerShape(50))
              .background(UcpColors.SlateBg)
              .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(50))
              .padding(horizontal = 7.dp, vertical = 2.dp),
          )
        }
      }

      Box(
        modifier = Modifier
          .size(30.dp)
          .clip(RoundedCornerShape(9.dp))
          .background(UcpColors.SlateBg)
          .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(9.dp))
          .clickable(enabled = !isRefreshing) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onRefresh()
          },
        contentAlignment = Alignment.Center,
      ) {
        if (isRefreshing) {
          CircularProgressIndicator(
            modifier = Modifier.size(14.dp),
            color = UcpColors.UbuntuCoral,
            strokeWidth = 1.8.dp,
          )
        } else {
          Icon(
            imageVector = Icons.Rounded.Refresh,
            contentDescription = "Refresh battery levels",
            tint = UcpColors.TextSecondary,
            modifier = Modifier.size(16.dp),
          )
        }
      }
    }

    when {
      !batteryState.available -> {
        BatteryUnavailableRow(onRetry = onRefresh)
      }
      !batteryState.synced && batteryState.devices.isEmpty() -> {
        Text(
          text = "Syncing battery status...",
          style = MaterialTheme.typography.bodySmall,
          color = UcpColors.TextMuted,
        )
      }
      batteryState.devices.isEmpty() -> {
        Text(
          text = "No battery devices detected",
          style = MaterialTheme.typography.bodySmall,
          color = UcpColors.TextMuted,
        )
      }
      else -> {
        LazyRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(batteryState.devices, key = { it.id }) { device ->
            BatteryDevicePill(
              device = device,
              isSelected = device.id == selectedDeviceId,
              onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSelectDevice(device.id)
              },
            )
          }
        }
      }
    }

    AnimatedVisibility(
      visible = selectedDevice != null,
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      selectedDevice?.let { device ->
        BatteryDeviceDetailPanel(device = device)
      }
    }

    AnimatedVisibility(
      visible = batteryState.available && batteryState.bluezHint.show,
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      BlueZExperimentalHintBanner(missingDevices = batteryState.bluezHint.missingDevices)
    }
  }
}

@Composable
private fun BatteryDevicePill(
  device: BatteryDevice,
  isSelected: Boolean,
  onClick: () -> Unit,
) {
  val accentColor = batteryAccentColor(device.severity)
  val percentColor = batteryPercentTextColor(device.severity)
  val borderColor = when {
    isSelected -> UcpColors.UbuntuOrange
    device.severity == BatterySeverity.CRITICAL -> UcpColors.RoseError.copy(alpha = 0.55f)
    device.severity == BatterySeverity.LOW -> UcpColors.AmberPending.copy(alpha = 0.55f)
    else -> UcpColors.SlateBorder
  }
  val bgColor = if (isSelected) UcpColors.SlateSurfaceHigh else UcpColors.SlateBg

  Row(
    modifier = Modifier
      .clip(RoundedCornerShape(14.dp))
      .background(bgColor)
      .border(
        width = if (isSelected) 1.4.dp else 1.dp,
        color = borderColor,
        shape = RoundedCornerShape(14.dp),
      )
      .clickable(onClick = onClick)
      .padding(horizontal = 11.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Icon(
      imageVector = batteryIconForCategory(device.category),
      contentDescription = device.name,
      tint = accentColor,
      modifier = Modifier.size(17.dp),
    )

    Text(
      text = device.name,
      style = MaterialTheme.typography.labelMedium,
      color = UcpColors.TextPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.widthIn(max = 104.dp),
    )

    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        text = device.formattedPercentage,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        fontFamily = UbuntuMonoFontFamily,
        color = percentColor,
      )
      if (device.isCharging) {
        Icon(
          imageVector = Icons.Rounded.Bolt,
          contentDescription = "Charging",
          tint = UcpColors.EmeraldConnected,
          modifier = Modifier.size(14.dp),
        )
      }
    }
  }
}

@Composable
private fun BatteryDeviceDetailPanel(
  device: BatteryDevice,
) {
  val accentColor = batteryAccentColor(device.severity)
  val metaParts = buildBatteryDetailMetaParts(device)
  val progressFraction = (device.percentage.coerceIn(0, 100) / 100f)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(UcpColors.SlateBg)
      .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(14.dp))
      .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = device.name,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        color = UcpColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )

      DetailBadge(
        text = device.connectionLabel,
        textColor = UcpColors.TextSecondary,
        borderColor = UcpColors.SlateBorder,
      )

      DetailBadge(
        text = device.powerState.displayLabel(),
        textColor = accentColor,
        borderColor = accentColor.copy(alpha = 0.45f),
      )
    }

    if (device.components.isNotEmpty()) {
      BatteryComponentsGrid(components = device.components)
    } else {
      // Compact rounded battery progress track
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(5.dp)
          .clip(CircleShape)
          .background(UcpColors.SlateSurfaceHigh),
      ) {
        Box(
          modifier = Modifier
            .fillMaxWidth(fraction = progressFraction.coerceAtLeast(0.02f))
            .fillMaxHeight()
            .clip(CircleShape)
            .background(accentColor),
        )
      }
    }

    if (metaParts.isNotEmpty()) {
      Text(
        text = metaParts.joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = UcpColors.TextSecondary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun BatteryComponentsGrid(
  components: List<BatteryComponent>,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    components.forEach { component ->
      BatteryComponentTile(
        component = component,
        modifier = Modifier.weight(1f),
      )
    }
  }
}

@Composable
private fun BatteryComponentTile(
  component: BatteryComponent,
  modifier: Modifier = Modifier,
) {
  val accentColor = if (!component.available) {
    UcpColors.TextMuted
  } else {
    val base = batteryAccentColor(component.severity)
    if (component.stale && component.severity == BatterySeverity.NORMAL) base.copy(alpha = 0.6f) else base
  }
  val percentColor = when {
    !component.available -> UcpColors.TextMuted
    component.stale && component.severity == BatterySeverity.NORMAL -> UcpColors.TextSecondary
    else -> batteryPercentTextColor(component.severity)
  }
  val borderColor = when {
    !component.available -> UcpColors.SlateBorder.copy(alpha = 0.7f)
    component.severity == BatterySeverity.CRITICAL -> UcpColors.RoseError.copy(alpha = 0.5f)
    component.severity == BatterySeverity.LOW -> UcpColors.AmberPending.copy(alpha = 0.5f)
    else -> UcpColors.SlateBorder
  }
  val statusLabel = formatBatteryComponentStatus(component)
  val progressFraction = if (component.available) (component.percentage.coerceIn(0, 100) / 100f) else 0f

  Column(
    modifier = modifier
      .clip(RoundedCornerShape(10.dp))
      .background(UcpColors.SlateSurface)
      .border(1.dp, borderColor, RoundedCornerShape(10.dp))
      .padding(horizontal = 9.dp, vertical = 7.dp),
    verticalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = component.label.ifBlank { component.id.replaceFirstChar { it.uppercase() } },
        style = MaterialTheme.typography.labelSmall,
        color = UcpColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (component.charging && component.available) {
        Icon(
          imageVector = Icons.Rounded.Bolt,
          contentDescription = "Charging",
          tint = UcpColors.EmeraldConnected,
          modifier = Modifier.size(13.dp),
        )
      }
    }

    Text(
      text = component.formattedPercentage,
      style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
      fontFamily = UbuntuMonoFontFamily,
      color = percentColor,
      maxLines = 1,
    )

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(4.dp)
        .clip(CircleShape)
        .background(UcpColors.SlateSurfaceHigh),
    ) {
      if (component.available) {
        Box(
          modifier = Modifier
            .fillMaxWidth(fraction = progressFraction.coerceAtLeast(0.04f))
            .fillMaxHeight()
            .clip(CircleShape)
            .background(accentColor),
        )
      }
    }

    if (statusLabel != null) {
      Text(
        text = statusLabel,
        style = MaterialTheme.typography.labelSmall,
        color = if (component.charging) UcpColors.EmeraldConnected else UcpColors.TextMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun DetailBadge(
  text: String,
  textColor: Color,
  borderColor: Color,
) {
  Text(
    text = text,
    style = MaterialTheme.typography.labelSmall,
    color = textColor,
    maxLines = 1,
    modifier = Modifier
      .clip(RoundedCornerShape(50))
      .background(UcpColors.SlateSurface)
      .border(1.dp, borderColor, RoundedCornerShape(50))
      .padding(horizontal = 8.dp, vertical = 3.dp),
  )
}

@Composable
private fun BlueZExperimentalHintBanner(
  missingDevices: List<String>,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(UcpColors.AmberPending.copy(alpha = 0.12f))
      .border(1.dp, UcpColors.AmberPending.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
      .padding(horizontal = 10.dp, vertical = 8.dp),
    verticalAlignment = Alignment.Top,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(
      imageVector = Icons.Rounded.Info,
      contentDescription = null,
      tint = UcpColors.AmberPending,
      modifier = Modifier
        .padding(top = 1.dp)
        .size(16.dp),
    )
    Text(
      text = formatBlueZHintMessage(missingDevices),
      style = MaterialTheme.typography.bodySmall,
      color = UcpColors.TextPrimary,
    )
  }
}

@Composable
private fun BatteryUnavailableRow(
  onRetry: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier.weight(1f),
    ) {
      Icon(
        imageVector = Icons.Rounded.BatteryAlert,
        contentDescription = null,
        tint = UcpColors.RoseError,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = "Battery monitor unavailable",
        style = MaterialTheme.typography.bodySmall,
        color = UcpColors.TextSecondary,
      )
    }

    Text(
      text = "Retry",
      style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
      color = UcpColors.UbuntuCoral,
      modifier = Modifier
        .clip(RoundedCornerShape(10.dp))
        .background(UcpColors.UbuntuOrange.copy(alpha = 0.14f))
        .border(1.dp, UcpColors.UbuntuOrange.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
        .clickable(onClick = onRetry)
        .padding(horizontal = 10.dp, vertical = 5.dp),
    )
  }
}
