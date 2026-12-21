package com.aexdeck.client.presentation.dashboard

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChevronRight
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import com.aexdeck.client.domain.model.BatteryComponent
import com.aexdeck.client.domain.model.BatteryDevice
import com.aexdeck.client.domain.model.BatteryPowerState
import com.aexdeck.client.domain.model.BatterySeverity
import com.aexdeck.client.domain.model.BatteryState
import com.aexdeck.client.presentation.common.AexDeckScrollbarOverlay
import com.aexdeck.client.presentation.common.aexDeckGlassSurface
import com.aexdeck.client.presentation.theme.UbuntuMonoFontFamily
import com.aexdeck.client.presentation.theme.AexDeckColors

private const val MAX_INLINE_BATTERY_DEVICES = 3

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
  BatterySeverity.CHARGING -> AexDeckColors.EmeraldConnected
  BatterySeverity.CRITICAL -> AexDeckColors.RoseError
  BatterySeverity.LOW -> AexDeckColors.AmberPending
  BatterySeverity.NORMAL -> AexDeckColors.EmeraldConnected
}

fun batteryPercentTextColor(severity: BatterySeverity): Color = when (severity) {
  BatterySeverity.CHARGING -> AexDeckColors.EmeraldConnected
  BatterySeverity.CRITICAL -> AexDeckColors.RoseError
  BatterySeverity.LOW -> AexDeckColors.AmberPending
  BatterySeverity.NORMAL -> AexDeckColors.TextPrimary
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
  isRefreshing: Boolean,
  onOpenDetails: (String?) -> Unit,
  onRefresh: () -> Unit,
  modifier: Modifier = Modifier,
  activeProfileLabel: String? = null,
  title: String = "Power",
) {
  val haptics = LocalHapticFeedback.current
  val cardShape = RoundedCornerShape(22.dp)
  val cardBorderColor = when {
    !batteryState.available -> AexDeckColors.RoseError
    batteryState.hasCriticalDevice -> AexDeckColors.RoseError
    batteryState.hasLowDevice -> AexDeckColors.AmberPending
    else -> null
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .aexDeckGlassSurface(
        shape = cardShape,
        borderColor = cardBorderColor,
        surfaceAlpha = 0.70f,
      )
      .clickable {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onOpenDetails(null)
      }
      .padding(horizontal = 14.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Compact Header
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.TextPrimary,
        )
        if (batteryState.available && batteryState.bluezHint.show) {
          Box(
            modifier = Modifier
              .size(7.dp)
              .clip(CircleShape)
              .background(AexDeckColors.AmberPending),
          )
        }
      }

      Box(
        modifier = Modifier
          .size(28.dp)
          .clip(RoundedCornerShape(9.dp))
          .background(AexDeckColors.SlateBg.copy(alpha = 0.72f))
          .clickable(enabled = !isRefreshing) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onRefresh()
          },
        contentAlignment = Alignment.Center,
      ) {
        if (isRefreshing) {
          CircularProgressIndicator(
            modifier = Modifier.size(13.dp),
            color = AexDeckColors.UbuntuCoral,
            strokeWidth = 1.8.dp,
          )
        } else {
          Icon(
            imageVector = Icons.Rounded.Refresh,
            contentDescription = "Refresh battery levels",
            tint = AexDeckColors.TextSecondary,
            modifier = Modifier.size(15.dp),
          )
        }
      }
    }

    // Compact Bento Body
    when {
      !batteryState.available -> {
        Column(
          modifier = Modifier
            .weight(1f, fill = true)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = !isRefreshing) {
              haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              onRefresh()
            },
          verticalArrangement = Arrangement.Center,
          horizontalAlignment = Alignment.Start,
        ) {
          Icon(
            imageVector = Icons.Rounded.BatteryAlert,
            contentDescription = null,
            tint = AexDeckColors.RoseError,
            modifier = Modifier.size(20.dp),
          )
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = "Monitor unavailable",
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = AexDeckColors.TextPrimary,
          )
          Text(
            text = "Tap to retry",
            style = MaterialTheme.typography.labelSmall,
            color = AexDeckColors.UbuntuCoral,
          )
        }
      }

      !batteryState.synced && batteryState.devices.isEmpty() -> {
        Column(
          modifier = Modifier.weight(1f, fill = true),
          verticalArrangement = Arrangement.Center,
        ) {
          Text(
            text = "Syncing battery status...",
            style = MaterialTheme.typography.bodySmall,
            color = AexDeckColors.TextMuted,
          )
        }
      }

      batteryState.devices.isEmpty() -> {
        Column(
          modifier = Modifier.weight(1f, fill = true),
          verticalArrangement = Arrangement.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.BatteryStd,
            contentDescription = null,
            tint = AexDeckColors.TextMuted,
            modifier = Modifier.size(20.dp),
          )
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = "No battery devices",
            style = MaterialTheme.typography.bodySmall,
            color = AexDeckColors.TextSecondary,
          )
          if (batteryState.bluezHint.show) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
              text = "Tap for Bluetooth hint",
              style = MaterialTheme.typography.labelSmall,
              color = AexDeckColors.AmberPending,
            )
          }
        }
      }

      else -> {
        val visibleDevices = batteryState.devices.take(MAX_INLINE_BATTERY_DEVICES)
        val remainingCount = (batteryState.devices.size - visibleDevices.size).coerceAtLeast(0)

        Column(
          modifier = Modifier.weight(1f, fill = true),
          verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
          visibleDevices.forEach { device ->
            CompactBatteryDeviceRow(
              device = device,
              onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onOpenDetails(device.id)
              },
            )
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          val footerText = when {
            remainingCount > 0 -> "+$remainingCount more"
            !activeProfileLabel.isNullOrBlank() -> "$activeProfileLabel · Details"
            else -> "Details"
          }
          Text(
            text = footerText,
            style = MaterialTheme.typography.labelSmall,
            color = AexDeckColors.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = "Open Power & Thermal",
            tint = AexDeckColors.TextMuted,
            modifier = Modifier.size(14.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun CompactBatteryDeviceRow(
  device: BatteryDevice,
  onClick: () -> Unit,
) {
  val accentColor = batteryAccentColor(device.severity)
  val percentColor = batteryPercentTextColor(device.severity)
  val progressFraction = (device.percentage.coerceIn(0, 100) / 100f)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .clickable(onClick = onClick)
      .padding(vertical = 2.dp),
    verticalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(
        imageVector = batteryIconForCategory(device.category),
        contentDescription = device.name,
        tint = accentColor,
        modifier = Modifier.size(15.dp),
      )

      Text(
        text = device.name,
        style = MaterialTheme.typography.labelMedium,
        color = AexDeckColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(1.dp),
      ) {
        Text(
          text = device.formattedPercentage,
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          fontFamily = UbuntuMonoFontFamily,
          color = percentColor,
          maxLines = 1,
        )
        if (device.isCharging) {
          Icon(
            imageVector = Icons.Rounded.Bolt,
            contentDescription = "Charging",
            tint = AexDeckColors.EmeraldConnected,
            modifier = Modifier.size(12.dp),
          )
        }
      }
    }

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(3.5.dp)
        .clip(CircleShape)
        .background(AexDeckColors.SlateBg.copy(alpha = 0.85f)),
    ) {
      Box(
        modifier = Modifier
          .fillMaxWidth(fraction = progressFraction.coerceAtLeast(0.03f))
          .fillMaxHeight()
          .clip(CircleShape)
          .background(accentColor),
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatteryDetailBottomSheet(
  batteryState: BatteryState,
  focusedDeviceId: String?,
  isRefreshing: Boolean,
  onRefresh: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val haptics = LocalHapticFeedback.current
  val scrollState = rememberScrollState()

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = AexDeckColors.SlateSurface,
    scrimColor = Color.Black.copy(alpha = 0.62f),
    dragHandle = {
      Box(
        modifier = Modifier
          .padding(top = 12.dp, bottom = 6.dp)
          .size(width = 36.dp, height = 4.dp)
          .clip(CircleShape)
          .background(AexDeckColors.SlateBorder),
      )
    },
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(bottom = 18.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      // Sheet Header
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = "Power & Peripherals",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = AexDeckColors.TextPrimary,
          )
          if (batteryState.available && batteryState.devices.isNotEmpty()) {
            val countText = if (batteryState.devices.size == 1) "1 device" else "${batteryState.devices.size} devices"
            Text(
              text = countText,
              style = MaterialTheme.typography.labelSmall,
              fontFamily = UbuntuMonoFontFamily,
              color = AexDeckColors.TextSecondary,
              modifier = Modifier
                .clip(CircleShape)
                .background(AexDeckColors.SlateBg)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            )
          }
        }

        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(AexDeckColors.SlateBg)
            .clickable(enabled = !isRefreshing) {
              haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              onRefresh()
            }
            .padding(horizontal = 10.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          if (isRefreshing) {
            CircularProgressIndicator(
              modifier = Modifier.size(13.dp),
              color = AexDeckColors.UbuntuCoral,
              strokeWidth = 1.8.dp,
            )
          } else {
            Icon(
              imageVector = Icons.Rounded.Refresh,
              contentDescription = "Refresh battery levels",
              tint = AexDeckColors.TextSecondary,
              modifier = Modifier.size(15.dp),
            )
          }
          Text(
            text = if (isRefreshing) "Refreshing" else "Refresh",
            style = MaterialTheme.typography.labelMedium,
            color = AexDeckColors.TextPrimary,
          )
        }
      }

      Box(modifier = Modifier.fillMaxWidth()) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          if (!batteryState.available) {
            BatteryUnavailableRow(onRetry = onRefresh, isRefreshing = isRefreshing)
          } else if (batteryState.devices.isEmpty()) {
            Text(
              text = "No battery-powered devices detected on Ubuntu.",
              style = MaterialTheme.typography.bodyMedium,
              color = AexDeckColors.TextSecondary,
            )
          } else {
            batteryState.devices.forEach { device ->
              BatteryDeviceDetailPanel(
                device = device,
                isFocused = device.id == focusedDeviceId,
              )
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

        Box(modifier = Modifier.matchParentSize()) {
          AexDeckScrollbarOverlay(
            scrollState = scrollState,
            modifier = Modifier.align(Alignment.CenterEnd),
          )
        }
      }
    }
  }
}

@Composable
internal fun BatteryDeviceDetailPanel(
  device: BatteryDevice,
  isFocused: Boolean,
) {
  val accentColor = batteryAccentColor(device.severity)
  val percentColor = batteryPercentTextColor(device.severity)
  val metaParts = buildBatteryDetailMetaParts(device)
  val progressFraction = (device.percentage.coerceIn(0, 100) / 100f)
  val borderColor = when {
    isFocused -> AexDeckColors.UbuntuOrange.copy(alpha = 0.55f)
    device.severity == BatterySeverity.CRITICAL -> AexDeckColors.RoseError.copy(alpha = 0.45f)
    device.severity == BatterySeverity.LOW -> AexDeckColors.AmberPending.copy(alpha = 0.45f)
    else -> Color.White.copy(alpha = 0.06f)
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(AexDeckColors.SlateBg.copy(alpha = 0.82f))
      .border(1.dp, borderColor, RoundedCornerShape(16.dp))
      .padding(horizontal = 14.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(9.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Box(
        modifier = Modifier
          .size(32.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(accentColor.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = batteryIconForCategory(device.category),
          contentDescription = device.name,
          tint = accentColor,
          modifier = Modifier.size(18.dp),
        )
      }

      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = device.name,
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          DetailBadge(
            text = device.connectionLabel,
            textColor = AexDeckColors.TextSecondary,
            bgColor = AexDeckColors.SlateSurface,
          )
          DetailBadge(
            text = device.powerState.displayLabel(),
            textColor = accentColor,
            bgColor = accentColor.copy(alpha = 0.14f),
          )
        }
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = device.formattedPercentage,
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          fontFamily = UbuntuMonoFontFamily,
          color = percentColor,
        )
        if (device.isCharging) {
          Icon(
            imageVector = Icons.Rounded.Bolt,
            contentDescription = "Charging",
            tint = AexDeckColors.EmeraldConnected,
            modifier = Modifier.size(16.dp),
          )
        }
      }
    }

    if (device.components.isNotEmpty()) {
      BatteryComponentsGrid(components = device.components)
    } else {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(5.dp)
          .clip(CircleShape)
          .background(AexDeckColors.SlateSurfaceHigh),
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
        color = AexDeckColors.TextSecondary,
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
    AexDeckColors.TextMuted
  } else {
    val base = batteryAccentColor(component.severity)
    if (component.stale && component.severity == BatterySeverity.NORMAL) base.copy(alpha = 0.6f) else base
  }
  val percentColor = when {
    !component.available -> AexDeckColors.TextMuted
    component.stale && component.severity == BatterySeverity.NORMAL -> AexDeckColors.TextSecondary
    else -> batteryPercentTextColor(component.severity)
  }
  val borderColor = when {
    !component.available -> Color.White.copy(alpha = 0.05f)
    component.severity == BatterySeverity.CRITICAL -> AexDeckColors.RoseError.copy(alpha = 0.45f)
    component.severity == BatterySeverity.LOW -> AexDeckColors.AmberPending.copy(alpha = 0.45f)
    else -> Color.White.copy(alpha = 0.06f)
  }
  val statusLabel = formatBatteryComponentStatus(component)
  val progressFraction = if (component.available) (component.percentage.coerceIn(0, 100) / 100f) else 0f

  Column(
    modifier = modifier
      .clip(RoundedCornerShape(12.dp))
      .background(AexDeckColors.SlateSurface)
      .border(1.dp, borderColor, RoundedCornerShape(12.dp))
      .padding(horizontal = 10.dp, vertical = 8.dp),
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
        color = AexDeckColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (component.charging && component.available) {
        Icon(
          imageVector = Icons.Rounded.Bolt,
          contentDescription = "Charging",
          tint = AexDeckColors.EmeraldConnected,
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
        .background(AexDeckColors.SlateSurfaceHigh),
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
        color = if (component.charging) AexDeckColors.EmeraldConnected else AexDeckColors.TextMuted,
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
  bgColor: Color,
) {
  Text(
    text = text,
    style = MaterialTheme.typography.labelSmall,
    color = textColor,
    maxLines = 1,
    modifier = Modifier
      .clip(CircleShape)
      .background(bgColor)
      .padding(horizontal = 7.dp, vertical = 2.dp),
  )
}

@Composable
internal fun BlueZExperimentalHintBanner(
  missingDevices: List<String>,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(AexDeckColors.AmberPending.copy(alpha = 0.12f))
      .border(1.dp, AexDeckColors.AmberPending.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
      .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.Top,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(
      imageVector = Icons.Rounded.Info,
      contentDescription = null,
      tint = AexDeckColors.AmberPending,
      modifier = Modifier
        .padding(top = 1.dp)
        .size(16.dp),
    )
    Text(
      text = formatBlueZHintMessage(missingDevices),
      style = MaterialTheme.typography.bodySmall,
      color = AexDeckColors.TextPrimary,
    )
  }
}

@Composable
internal fun BatteryUnavailableRow(
  onRetry: () -> Unit,
  isRefreshing: Boolean = false,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(AexDeckColors.SlateBg)
      .padding(horizontal = 14.dp, vertical = 12.dp),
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
        tint = AexDeckColors.RoseError,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = "Battery monitor unavailable",
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextSecondary,
      )
    }

    Text(
      text = "Retry",
      style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
      color = AexDeckColors.UbuntuCoral,
      modifier = Modifier
        .clip(RoundedCornerShape(10.dp))
        .background(AexDeckColors.UbuntuOrange.copy(alpha = 0.16f))
        .clickable(enabled = !isRefreshing, onClick = onRetry)
        .padding(horizontal = 10.dp, vertical = 5.dp),
    )
  }
}
