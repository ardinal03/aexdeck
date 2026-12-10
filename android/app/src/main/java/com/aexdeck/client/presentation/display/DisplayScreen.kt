package com.aexdeck.client.presentation.display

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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aexdeck.client.domain.model.DisplayInfo
import com.aexdeck.client.domain.model.DisplayState
import com.aexdeck.client.domain.model.NightLightState
import com.aexdeck.client.presentation.common.AexDeckFloatingBannerHost
import com.aexdeck.client.presentation.common.AexDeckScrollbarOverlay
import com.aexdeck.client.presentation.common.AexDeckTactilePillSlider
import com.aexdeck.client.presentation.common.rememberAexDeckSteppedSliderState
import com.aexdeck.client.presentation.common.aexDeckAmbientBackdrop
import com.aexdeck.client.presentation.common.aexDeckGlassSurface
import com.aexdeck.client.presentation.theme.UbuntuMonoFontFamily
import com.aexdeck.client.presentation.theme.AexDeckColors

fun brightnessIconFor(level: Int): ImageVector = when {
  level <= 33 -> Icons.Rounded.BrightnessLow
  level <= 66 -> Icons.Rounded.BrightnessMedium
  else -> Icons.Rounded.BrightnessHigh
}

fun backendLabelFor(backend: String): String = when (backend) {
  "mutter" -> "Hardware"
  "gsd_power", "sysfs" -> "System"
  "ddcutil" -> "DDC/CI"
  "mutter_gamma" -> "Software dimming"
  else -> backend.ifBlank { "Native" }
}

fun unavailableHintFor(reason: String): String = when (reason) {
  "ddcutil_missing" -> "ddcutil is not installed on Ubuntu. Run sudo ./scripts/setup-ddcutil.sh"
  "i2c_permission_denied" -> "Missing /dev/i2c access on Ubuntu. Run sudo ./scripts/setup-ddcutil.sh"
  "ddc_unsupported" -> "Monitor did not respond to DDC/CI. Enable DDC/CI in monitor OSD settings"
  "ddc_error" -> "DDC/CI communication error. Wake monitor or check cable, then tap Refresh"
  "backlight_unavailable" -> "Backlight control is unavailable for this display"
  else -> "Brightness control is currently unavailable"
}

@Composable
fun DisplayScreen(
  windowWidthSizeClass: WindowWidthSizeClass,
  onNavigateBack: () -> Unit,
  viewModel: DisplayViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()

  Box(
    modifier = Modifier
      .fillMaxSize()
      .aexDeckAmbientBackdrop(),
  ) {
    Scaffold(
      containerColor = Color.Transparent,
      topBar = {
      DisplayTopBar(
        displayCount = state.displayState.displays.size,
        isRefreshing = state.isRefreshing,
        onNavigateBack = onNavigateBack,
        onRefresh = viewModel::refresh,
      )
    },
  ) { innerPadding ->
    BoxWithConstraints(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
    ) {
      val isSideBySideLayout = windowWidthSizeClass != WindowWidthSizeClass.Compact &&
        maxWidth > maxHeight

      if (isSideBySideLayout) {
        val leftScrollState = rememberScrollState()
        val rightScrollState = rememberScrollState()
        Row(
          modifier = Modifier
            .fillMaxSize()
            .padding(bottom = 16.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Box(
            modifier = Modifier
              .weight(1.15f)
              .fillMaxHeight(),
          ) {
            Column(
              modifier = Modifier
                .fillMaxSize()
                .verticalScroll(leftScrollState)
                .padding(start = 18.dp, end = 16.dp),
              verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
              QuickPresetsSection(
                displayState = state.displayState,
                onSelectPreset = viewModel::applyPreset,
              )
              BrightnessControlsSection(
                displayState = state.displayState,
                linkDisplays = state.linkDisplays,
                isRefreshing = state.isRefreshing,
                onToggleLink = viewModel::toggleLinkDisplays,
                onMasterChange = viewModel::onMasterBrightnessChange,
                onMasterFinished = viewModel::onMasterBrightnessFinished,
                onDisplayChange = viewModel::onDisplayBrightnessChange,
                onDisplayFinished = viewModel::onDisplayBrightnessFinished,
                onRefresh = viewModel::refresh,
              )
            }
            AexDeckScrollbarOverlay(
              scrollState = leftScrollState,
              modifier = Modifier.align(Alignment.CenterEnd),
            )
          }

          Box(
            modifier = Modifier
              .weight(0.85f)
              .fillMaxHeight(),
          ) {
            Column(
              modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rightScrollState)
                .padding(start = 6.dp, end = 18.dp),
              verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
              NightLightCard(
                nightLight = state.displayState.nightLight,
                onToggle = viewModel::toggleNightLight,
                onTemperatureChange = viewModel::onNightLightTemperatureChange,
                onTemperatureFinished = viewModel::onNightLightTemperatureFinished,
              )
            }
            AexDeckScrollbarOverlay(
              scrollState = rightScrollState,
              modifier = Modifier.align(Alignment.CenterEnd),
            )
          }
        }
      } else {
        val portraitScrollState = rememberScrollState()
        Box(modifier = Modifier.fillMaxSize()) {
          Column(
            modifier = Modifier
              .fillMaxSize()
              .verticalScroll(portraitScrollState)
              .padding(start = 18.dp, end = 18.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            QuickPresetsSection(
              displayState = state.displayState,
              onSelectPreset = viewModel::applyPreset,
            )
            BrightnessControlsSection(
              displayState = state.displayState,
              linkDisplays = state.linkDisplays,
              isRefreshing = state.isRefreshing,
              onToggleLink = viewModel::toggleLinkDisplays,
              onMasterChange = viewModel::onMasterBrightnessChange,
              onMasterFinished = viewModel::onMasterBrightnessFinished,
              onDisplayChange = viewModel::onDisplayBrightnessChange,
              onDisplayFinished = viewModel::onDisplayBrightnessFinished,
              onRefresh = viewModel::refresh,
            )
            NightLightCard(
              nightLight = state.displayState.nightLight,
              onToggle = viewModel::toggleNightLight,
              onTemperatureChange = viewModel::onNightLightTemperatureChange,
              onTemperatureFinished = viewModel::onNightLightTemperatureFinished,
            )
          }
          AexDeckScrollbarOverlay(
            scrollState = portraitScrollState,
            modifier = Modifier.align(Alignment.CenterEnd),
          )
        }
      }

      AexDeckFloatingBannerHost(
        banner = state.banner,
        onDismiss = viewModel::dismissBanner,
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .padding(start = 18.dp, end = 18.dp, bottom = 14.dp),
      )
    }
  }
  }
}

@Composable
private fun DisplayTopBar(
  displayCount: Int,
  isRefreshing: Boolean,
  onNavigateBack: () -> Unit,
  onRefresh: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .statusBarsPadding()
      .padding(horizontal = 18.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(
        modifier = Modifier
          .size(38.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(AexDeckColors.SlateSurface)
          .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(12.dp))
          .clickable(onClick = onNavigateBack),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
          contentDescription = "Back to Dashboard",
          tint = AexDeckColors.TextPrimary,
          modifier = Modifier.size(20.dp),
        )
      }

      Column {
        Text(
          text = "Display",
          style = MaterialTheme.typography.headlineSmall,
          color = AexDeckColors.TextPrimary,
        )
        val sub = when (displayCount) {
          0 -> "No active monitors"
          1 -> "1 monitor connected"
          else -> "$displayCount monitors connected"
        }
        Text(
          text = sub,
          style = MaterialTheme.typography.bodySmall,
          color = AexDeckColors.TextSecondary,
        )
      }
    }

    Box(
      modifier = Modifier
        .size(38.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(AexDeckColors.SlateSurface)
        .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(12.dp))
        .clickable(enabled = !isRefreshing, onClick = onRefresh),
      contentAlignment = Alignment.Center,
    ) {
      if (isRefreshing) {
        CircularProgressIndicator(
          modifier = Modifier.size(18.dp),
          color = AexDeckColors.UbuntuCoral,
          strokeWidth = 2.dp,
        )
      } else {
        Icon(
          imageVector = Icons.Rounded.Refresh,
          contentDescription = "Refresh displays",
          tint = AexDeckColors.TextPrimary,
          modifier = Modifier.size(19.dp),
        )
      }
    }
  }
}

@Composable
private fun QuickPresetsSection(
  displayState: DisplayState,
  onSelectPreset: (Int) -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  val controllable = displayState.controllableDisplays
  val enabled = controllable.isNotEmpty()

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      text = "QUICK PRESETS",
      style = MaterialTheme.typography.labelSmall,
      color = AexDeckColors.TextMuted,
    )
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      DEFAULT_BRIGHTNESS_PRESETS.forEach { preset ->
        val isActive = enabled && controllable.all { it.brightness == preset.percent }
        Column(
          modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(16.dp))
            .background(
              if (isActive) AexDeckColors.UbuntuOrange.copy(alpha = 0.18f) else AexDeckColors.SlateSurface,
            )
            .border(
              width = 1.dp,
              color = if (isActive) AexDeckColors.UbuntuOrange.copy(alpha = 0.7f) else AexDeckColors.SlateBorder,
              shape = RoundedCornerShape(16.dp),
            )
            .clickable(enabled = enabled) {
              haptics.performHapticFeedback(HapticFeedbackType.LongPress)
              onSelectPreset(preset.percent)
            }
            .padding(vertical = 11.dp, horizontal = 6.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Text(
            text = preset.label,
            style = MaterialTheme.typography.labelMedium,
            color = when {
              !enabled -> AexDeckColors.TextMuted
              isActive -> AexDeckColors.UbuntuCoral
              else -> AexDeckColors.TextPrimary
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "${preset.percent}%",
            style = MaterialTheme.typography.labelSmall.copy(
              fontFamily = UbuntuMonoFontFamily,
              fontWeight = FontWeight.Bold,
            ),
            color = when {
              !enabled -> AexDeckColors.TextMuted
              isActive -> AexDeckColors.UbuntuCoral
              else -> AexDeckColors.TextSecondary
            },
          )
        }
      }
    }
  }
}

@Composable
private fun BrightnessControlsSection(
  displayState: DisplayState,
  linkDisplays: Boolean,
  isRefreshing: Boolean,
  onToggleLink: (Boolean) -> Unit,
  onMasterChange: (Int) -> Unit,
  onMasterFinished: () -> Unit,
  onDisplayChange: (String, Boolean, Int) -> Unit,
  onDisplayFinished: (String, Boolean) -> Unit,
  onRefresh: () -> Unit,
) {
  val haptics = LocalHapticFeedback.current

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "BRIGHTNESS",
        style = MaterialTheme.typography.labelSmall,
        color = AexDeckColors.TextMuted,
      )

      if (displayState.hasMultipleDisplays) {
        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(
              if (linkDisplays) AexDeckColors.UbuntuOrange.copy(alpha = 0.16f) else AexDeckColors.SlateSurface,
            )
            .border(
              width = 1.dp,
              color = if (linkDisplays) AexDeckColors.UbuntuOrange.copy(alpha = 0.55f) else AexDeckColors.SlateBorder,
              shape = RoundedCornerShape(50),
            )
            .clickable {
              haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              onToggleLink(!linkDisplays)
            }
            .padding(horizontal = 11.dp, vertical = 5.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          Icon(
            imageVector = if (linkDisplays) Icons.Rounded.Link else Icons.Rounded.LinkOff,
            contentDescription = if (linkDisplays) "Displays linked" else "Displays separate",
            tint = if (linkDisplays) AexDeckColors.UbuntuCoral else AexDeckColors.TextSecondary,
            modifier = Modifier.size(15.dp),
          )
          Text(
            text = if (linkDisplays) "Linked" else "Separate",
            style = MaterialTheme.typography.labelMedium,
            color = if (linkDisplays) AexDeckColors.UbuntuCoral else AexDeckColors.TextSecondary,
          )
        }
      }
    }

    when {
      displayState.displays.isEmpty() -> {
        EmptyDisplayCard(isRefreshing = isRefreshing, onRefresh = onRefresh)
      }

      displayState.hasMultipleDisplays && linkDisplays -> {
        val controllable = displayState.controllableDisplays
        val unavailable = displayState.displays.filter { !it.available }
        MasterBrightnessCard(
          title = "All Displays",
          subtitle = displayState.displays.joinToString(" · ") { it.name.ifBlank { it.connector } },
          brightness = displayState.masterBrightness,
          available = controllable.isNotEmpty(),
          resetKey = controllable.map { it.id },
          onSliderChange = onMasterChange,
          onSliderChangeFinished = onMasterFinished,
        )

        if (!isRefreshing) {
          unavailable.forEach { disp ->
            key(disp.id) {
              UnavailableNoticeStrip(
                display = disp,
                onRefresh = onRefresh,
              )
            }
          }
        }
      }

      else -> {
        displayState.displays.forEach { disp ->
          key(disp.id) {
            SingleDisplayBrightnessCard(
              display = disp,
              isRefreshing = isRefreshing,
              onSliderChange = { level -> onDisplayChange(disp.id, disp.isBuiltin, level) },
              onSliderChangeFinished = { onDisplayFinished(disp.id, disp.isBuiltin) },
              onRefresh = onRefresh,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun MasterBrightnessCard(
  title: String,
  subtitle: String,
  brightness: Int,
  available: Boolean,
  resetKey: Any?,
  onSliderChange: (Int) -> Unit,
  onSliderChangeFinished: () -> Unit,
) {
  BrightnessSliderCard(
    title = title,
    subtitle = subtitle,
    typeBadge = "Synced",
    typeIcon = Icons.Rounded.Link,
    brightness = brightness,
    available = available,
    unavailableHint = "No controllable displays available",
    onSliderChange = onSliderChange,
    onSliderChangeFinished = onSliderChangeFinished,
    onRetry = null,
    resetKey = resetKey,
  )
}

@Composable
private fun SingleDisplayBrightnessCard(
  display: DisplayInfo,
  isRefreshing: Boolean,
  onSliderChange: (Int) -> Unit,
  onSliderChangeFinished: () -> Unit,
  onRefresh: () -> Unit,
) {
  val detecting = !display.available && isRefreshing
  val subtitle = when {
    detecting -> "Detecting display…"
    !display.available -> unavailableHintFor(display.unavailableReason)
    display.connector.isNotBlank() -> "${display.connector} · ${backendLabelFor(display.backend)}"
    else -> if (display.isBuiltin) "Laptop panel" else backendLabelFor(display.backend)
  }

  BrightnessSliderCard(
    title = display.name.ifBlank { if (display.isBuiltin) "Built-in display" else "External display" },
    subtitle = subtitle,
    typeBadge = if (display.isBuiltin) "Built-in" else "External",
    typeIcon = if (display.isBuiltin) Icons.Rounded.Computer else Icons.Rounded.DesktopWindows,
    brightness = display.brightness,
    available = display.available,
    isDetecting = detecting,
    unavailableHint = if (detecting) "Detecting display…" else unavailableHintFor(display.unavailableReason),
    onSliderChange = onSliderChange,
    onSliderChangeFinished = onSliderChangeFinished,
    onRetry = if (!display.available && !detecting) onRefresh else null,
  )
}

@Composable
private fun BrightnessSliderCard(
  title: String,
  subtitle: String,
  typeBadge: String,
  typeIcon: ImageVector,
  brightness: Int,
  available: Boolean,
  unavailableHint: String,
  onSliderChange: (Int) -> Unit,
  onSliderChangeFinished: () -> Unit,
  onRetry: (() -> Unit)?,
  isDetecting: Boolean = false,
  resetKey: Any? = Unit,
) {
  val sliderState = rememberAexDeckSteppedSliderState(
    remoteValue = brightness,
    valueRange = 0f..100f,
    step = 1,
    enabled = available,
    confirmTimeoutMs = 1200L,
    resetKey = resetKey,
  )

  val effectiveLevel = sliderState.displayValue

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .aexDeckGlassSurface(
        shape = RoundedCornerShape(22.dp),
        borderColor = if (available || isDetecting) null else AexDeckColors.AmberPending,
        surfaceAlpha = 0.72f,
      )
      .padding(horizontal = 18.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = AexDeckColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          Row(
            modifier = Modifier
              .clip(RoundedCornerShape(8.dp))
              .background(AexDeckColors.SlateSurfaceHigh)
              .padding(horizontal = 7.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(
              imageVector = typeIcon,
              contentDescription = null,
              tint = AexDeckColors.TextSecondary,
              modifier = Modifier.size(12.dp),
            )
            Text(
              text = typeBadge,
              style = MaterialTheme.typography.labelSmall,
              color = AexDeckColors.TextSecondary,
            )
          }
        }
        Text(
          text = if (available) subtitle else unavailableHint,
          style = MaterialTheme.typography.bodySmall,
          color = when {
            available -> AexDeckColors.TextSecondary
            isDetecting -> AexDeckColors.TextMuted
            else -> AexDeckColors.AmberPending
          },
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }

      if (!available && onRetry != null) {
        Row(
          modifier = Modifier
            .padding(start = 10.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(AexDeckColors.SlateSurfaceHigh)
            .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(10.dp))
            .clickable(onClick = onRetry)
            .padding(horizontal = 10.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.Refresh,
            contentDescription = "Retry display detection",
            tint = AexDeckColors.TextPrimary,
            modifier = Modifier.size(14.dp),
          )
          Text(
            text = "Retry",
            style = MaterialTheme.typography.labelMedium,
            color = AexDeckColors.TextPrimary,
          )
        }
      }
    }

    if (available) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Box(
          modifier = Modifier
            .size(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(AexDeckColors.AccentBlue.copy(alpha = 0.16f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = brightnessIconFor(effectiveLevel),
            contentDescription = null,
            tint = AexDeckColors.AccentSky,
            modifier = Modifier.size(21.dp),
          )
        }

        AexDeckTactilePillSlider(
          value = sliderState.position,
          valueRange = 0f..100f,
          valueLabel = "$effectiveLevel%",
          height = 46.dp,
          cornerRadius = 14.dp,
          onDragStateChanged = sliderState::onDragStateChanged,
          onValueChange = { raw ->
            sliderState.onRawValueChange(raw, onSliderChange)
          },
          onValueChangeFinished = { raw ->
            sliderState.onRawValueChangeFinished(
              raw = raw,
              onStepChange = onSliderChange,
              onStepFinished = { onSliderChangeFinished() },
            )
          },
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

@Composable
private fun UnavailableNoticeStrip(
  display: DisplayInfo,
  onRefresh: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(AexDeckColors.AmberPending.copy(alpha = 0.10f))
      .border(1.dp, AexDeckColors.AmberPending.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
      .clickable(onClick = onRefresh)
      .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icon(
      imageVector = Icons.Rounded.WarningAmber,
      contentDescription = null,
      tint = AexDeckColors.AmberPending,
      modifier = Modifier.size(18.dp),
    )
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = "${display.name.ifBlank { display.connector }} unavailable",
        style = MaterialTheme.typography.labelMedium,
        color = AexDeckColors.TextPrimary,
      )
      Text(
        text = unavailableHintFor(display.unavailableReason),
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextSecondary,
      )
    }
  }
}

@Composable
private fun EmptyDisplayCard(
  isRefreshing: Boolean,
  onRefresh: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(22.dp))
      .background(AexDeckColors.SlateSurface)
      .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(22.dp))
      .padding(18.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = if (isRefreshing) "Detecting displays..." else "No active displays",
        style = MaterialTheme.typography.titleMedium,
        color = AexDeckColors.TextPrimary,
      )
      Text(
        text = if (isRefreshing) "Querying Ubuntu display status..." else "Tap Refresh to query Ubuntu display status",
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextSecondary,
      )
    }
    Row(
      modifier = Modifier
        .clip(RoundedCornerShape(10.dp))
        .background(AexDeckColors.SlateSurfaceHigh)
        .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(10.dp))
        .clickable(onClick = onRefresh)
        .padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Icon(
        imageVector = Icons.Rounded.Refresh,
        contentDescription = "Refresh displays",
        tint = AexDeckColors.TextPrimary,
        modifier = Modifier.size(15.dp),
      )
      Text(
        text = "Refresh",
        style = MaterialTheme.typography.labelMedium,
        color = AexDeckColors.TextPrimary,
      )
    }
  }
}

@Composable
private fun NightLightCard(
  nightLight: NightLightState,
  onToggle: (Boolean) -> Unit,
  onTemperatureChange: (Int) -> Unit,
  onTemperatureFinished: () -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  val minTemp = nightLight.minTemperature.coerceAtLeast(1000)
  val maxTemp = nightLight.maxTemperature.coerceAtLeast(minTemp + 100)

  val sliderState = rememberAexDeckSteppedSliderState(
    remoteValue = nightLight.temperature,
    valueRange = minTemp.toFloat()..maxTemp.toFloat(),
    step = 50,
    enabled = nightLight.supported && nightLight.enabled,
  )

  val displayTemp = sliderState.displayValue

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      text = "COLOR FILTER",
      style = MaterialTheme.typography.labelSmall,
      color = AexDeckColors.TextMuted,
    )

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .aexDeckGlassSurface(
          shape = RoundedCornerShape(22.dp),
          accentTint = if (nightLight.enabled) AexDeckColors.AmberPending else null,
          borderColor = if (nightLight.enabled) AexDeckColors.AmberPending else null,
          surfaceAlpha = 0.72f,
        )
        .padding(horizontal = 18.dp, vertical = 16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(
          modifier = Modifier.weight(1f),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Box(
            modifier = Modifier
              .size(44.dp)
              .clip(CircleShape)
              .background(
                if (nightLight.enabled) AexDeckColors.AmberPending.copy(alpha = 0.18f) else AexDeckColors.SlateBg,
              )
              .border(
                width = 1.dp,
                color = if (nightLight.enabled) AexDeckColors.AmberPending.copy(alpha = 0.55f) else AexDeckColors.SlateBorder,
                shape = CircleShape,
              ),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Rounded.Bedtime,
              contentDescription = null,
              tint = if (nightLight.enabled) AexDeckColors.AmberPending else AexDeckColors.TextSecondary,
              modifier = Modifier.size(22.dp),
            )
          }

          Column {
            Text(
              text = "Night Light",
              style = MaterialTheme.typography.titleMedium,
              color = AexDeckColors.TextPrimary,
            )
            Text(
              text = when {
                !nightLight.supported -> "Not supported on this Ubuntu session"
                nightLight.enabled -> "Active · ${displayTemp}K"
                else -> "Off · Warm color filter for all screens"
              },
              style = MaterialTheme.typography.bodySmall,
              color = if (nightLight.enabled) AexDeckColors.AmberPending else AexDeckColors.TextSecondary,
            )
          }
        }

        Switch(
          checked = nightLight.enabled,
          enabled = nightLight.supported,
          onCheckedChange = { checked ->
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onToggle(checked)
          },
          colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = AexDeckColors.AmberPending,
            uncheckedThumbColor = AexDeckColors.TextSecondary,
            uncheckedTrackColor = AexDeckColors.SlateSurfaceHigh,
            uncheckedBorderColor = AexDeckColors.SlateBorder,
          ),
        )
      }

      AnimatedVisibility(
        visible = nightLight.supported && nightLight.enabled,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Color Temperature",
            style = MaterialTheme.typography.labelMedium,
            color = AexDeckColors.TextSecondary,
          )

          AexDeckTactilePillSlider(
            value = sliderState.position,
            valueRange = minTemp.toFloat()..maxTemp.toFloat(),
            valueLabel = "${displayTemp}K",
            height = 46.dp,
            cornerRadius = 14.dp,
            activeColors = listOf(
              AexDeckColors.AmberPending.copy(alpha = 0.88f),
              Color(0xFFFBBF24),
            ),
            onDragStateChanged = sliderState::onDragStateChanged,
            onValueChange = { raw ->
              sliderState.onRawValueChange(raw, onTemperatureChange)
            },
            onValueChangeFinished = { raw ->
              sliderState.onRawValueChangeFinished(
                raw = raw,
                onStepChange = onTemperatureChange,
                onStepFinished = { onTemperatureFinished() },
              )
            },
            modifier = Modifier.fillMaxWidth(),
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = "Warm (${minTemp}K)",
              style = MaterialTheme.typography.labelSmall,
              color = AexDeckColors.TextMuted,
            )
            Text(
              text = "Neutral (${maxTemp}K)",
              style = MaterialTheme.typography.labelSmall,
              color = AexDeckColors.TextMuted,
            )
          }
        }
      }
    }
  }
}
