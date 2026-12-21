package com.aexdeck.client.presentation.power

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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DeviceThermostat
import androidx.compose.material.icons.rounded.EnergySavingsLeaf
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aexdeck.client.domain.model.BatteryState
import com.aexdeck.client.domain.model.FanMode
import com.aexdeck.client.domain.model.FanReading
import com.aexdeck.client.domain.model.FanState
import com.aexdeck.client.domain.model.PowerActionsCapabilities
import com.aexdeck.client.domain.model.PowerProfile
import com.aexdeck.client.domain.model.PowerState
import com.aexdeck.client.domain.model.SystemPowerAction
import com.aexdeck.client.domain.model.SystemResourcesState
import com.aexdeck.client.domain.model.ThermalSensor
import com.aexdeck.client.domain.model.ThermalState
import com.aexdeck.client.presentation.common.AexDeckFloatingBannerHost
import com.aexdeck.client.presentation.common.AexDeckScrollbarOverlay
import com.aexdeck.client.presentation.common.LockScreenConfirmationDialog
import com.aexdeck.client.presentation.common.aexDeckAmbientBackdrop
import com.aexdeck.client.presentation.common.aexDeckGlassSurface
import com.aexdeck.client.presentation.dashboard.BatteryDeviceDetailPanel
import com.aexdeck.client.presentation.dashboard.BatteryUnavailableRow
import com.aexdeck.client.presentation.dashboard.BlueZExperimentalHintBanner
import com.aexdeck.client.presentation.theme.UbuntuMonoFontFamily
import com.aexdeck.client.presentation.theme.AexDeckColors
import java.text.NumberFormat
import java.util.Locale

@Composable
fun PowerScreen(
  windowWidthSizeClass: WindowWidthSizeClass,
  focusDeviceId: String?,
  onNavigateBack: () -> Unit,
  viewModel: PowerViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val lifecycleOwner = LocalLifecycleOwner.current

  LaunchedEffect(focusDeviceId) {
    viewModel.setInitialFocusDevice(focusDeviceId)
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_START -> viewModel.setTelemetryPollingActive(true)
        Lifecycle.Event.ON_STOP -> viewModel.setTelemetryPollingActive(false)
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
      viewModel.setTelemetryPollingActive(true)
    }
    onDispose {
      viewModel.setTelemetryPollingActive(false)
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .aexDeckAmbientBackdrop(),
  ) {
    Scaffold(
      containerColor = Color.Transparent,
      topBar = {
        PowerTopBar(
          title = state.topBarTitle,
          subtitle = state.topBarSubtitle,
          isRefreshing = state.isRefreshing,
          onNavigateBack = onNavigateBack,
          onRefresh = viewModel::refreshAll,
        )
      },
    ) { innerPadding ->
      BoxWithConstraints(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding),
      ) {
        val availableResources = state.powerState.resources?.takeIf { state.powerEnabled && it.available }
        val hasLeftPane = state.powerEnabled
        val hasRightPane = availableResources != null || state.batteryEnabled
        val isSideBySide = windowWidthSizeClass != WindowWidthSizeClass.Compact &&
          maxWidth > maxHeight &&
          hasLeftPane &&
          hasRightPane

        if (isSideBySide) {
          val leftScroll = rememberScrollState()
          val rightScroll = rememberScrollState()
          Row(
            modifier = Modifier
              .fillMaxSize()
              .padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Box(
              modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            ) {
              Column(
                modifier = Modifier
                  .fillMaxSize()
                  .verticalScroll(leftScroll)
                  .padding(start = 18.dp, end = 12.dp, top = 4.dp, bottom = 72.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
              ) {
                PowerProfileCard(
                  powerState = state.powerState,
                  isUpdating = state.isSettingProfile,
                  onSelectProfile = viewModel::selectPowerProfile,
                )
                if (state.powerState.fan.supported || state.powerState.fan.fans.isNotEmpty() || state.powerState.thermal.available) {
                  FanAndThermalCard(
                    fan = state.powerState.fan,
                    thermal = state.powerState.thermal,
                    isTogglingFan = state.isTogglingFan,
                    onSelectFanMode = viewModel::setFanMode,
                  )
                }
                SystemPowerActionsCard(
                  actions = state.powerState.actions,
                  isLockExecuting = state.isLockExecuting,
                  executingAction = state.executingPowerAction,
                  onLockScreen = viewModel::requestLockScreen,
                  onRequestAction = viewModel::requestPowerAction,
                )
              }
              AexDeckScrollbarOverlay(
                scrollState = leftScroll,
                modifier = Modifier.align(Alignment.CenterEnd),
              )
            }

            Box(
              modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            ) {
              Column(
                modifier = Modifier
                  .fillMaxSize()
                  .verticalScroll(rightScroll)
                  .padding(start = 8.dp, end = 18.dp, top = 4.dp, bottom = 72.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
              ) {
                if (availableResources != null) {
                  SystemResourcesCard(resources = availableResources)
                }
                if (state.batteryEnabled) {
                  BatteriesSectionCard(
                    batteryState = state.batteryState,
                    focusedDeviceId = state.focusedBatteryDeviceId,
                    isRefreshing = state.isRefreshing,
                    onRetry = viewModel::refreshAll,
                  )
                }
              }
              AexDeckScrollbarOverlay(
                scrollState = rightScroll,
                modifier = Modifier.align(Alignment.CenterEnd),
              )
            }
          }
        } else {
          val scrollState = rememberScrollState()
          Box(modifier = Modifier.fillMaxSize()) {
            Column(
              modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 84.dp),
              verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
              if (state.powerEnabled) {
                PowerProfileCard(
                  powerState = state.powerState,
                  isUpdating = state.isSettingProfile,
                  onSelectProfile = viewModel::selectPowerProfile,
                )
                if (state.powerState.fan.supported || state.powerState.fan.fans.isNotEmpty() || state.powerState.thermal.available) {
                  FanAndThermalCard(
                    fan = state.powerState.fan,
                    thermal = state.powerState.thermal,
                    isTogglingFan = state.isTogglingFan,
                    onSelectFanMode = viewModel::setFanMode,
                  )
                }
                if (availableResources != null) {
                  SystemResourcesCard(resources = availableResources)
                }
                SystemPowerActionsCard(
                  actions = state.powerState.actions,
                  isLockExecuting = state.isLockExecuting,
                  executingAction = state.executingPowerAction,
                  onLockScreen = viewModel::requestLockScreen,
                  onRequestAction = viewModel::requestPowerAction,
                )
              }
              if (state.batteryEnabled) {
                BatteriesSectionCard(
                  batteryState = state.batteryState,
                  focusedDeviceId = state.focusedBatteryDeviceId,
                  isRefreshing = state.isRefreshing,
                  onRetry = viewModel::refreshAll,
                )
              }
            }

            AexDeckScrollbarOverlay(
              scrollState = scrollState,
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

    val confirmAction = state.pendingConfirmAction
    if (confirmAction != null) {
      PowerActionConfirmationDialog(
        action = confirmAction,
        isExecuting = state.executingPowerAction == confirmAction,
        onConfirm = viewModel::confirmPowerAction,
        onDismiss = viewModel::dismissPowerActionDialog,
      )
    }

    if (state.pendingLockConfirm) {
      LockScreenConfirmationDialog(
        isExecuting = state.isLockExecuting,
        onConfirm = viewModel::confirmLockScreen,
        onDismiss = viewModel::dismissLockScreenDialog,
      )
    }
  }
}

@Composable
private fun PowerTopBar(
  title: String,
  subtitle: String,
  isRefreshing: Boolean,
  onNavigateBack: () -> Unit,
  onRefresh: () -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .statusBarsPadding()
      .padding(horizontal = 18.dp, vertical = 12.dp),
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

    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.headlineSmall,
        color = AexDeckColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.labelSmall,
        color = AexDeckColors.TextMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Box(
      modifier = Modifier
        .size(38.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(AexDeckColors.SlateSurface)
        .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(12.dp))
        .clickable(enabled = !isRefreshing) {
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onRefresh()
        },
      contentAlignment = Alignment.Center,
    ) {
      if (isRefreshing) {
        CircularProgressIndicator(
          modifier = Modifier.size(18.dp),
          strokeWidth = 2.dp,
          color = AexDeckColors.UbuntuCoral,
        )
      } else {
        Icon(
          imageVector = Icons.Rounded.Refresh,
          contentDescription = "Refresh power and battery state",
          tint = AexDeckColors.TextPrimary,
          modifier = Modifier.size(19.dp),
        )
      }
    }
  }
}

@Composable
private fun PowerProfileCard(
  powerState: PowerState,
  isUpdating: Boolean,
  onSelectProfile: (PowerProfile) -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  val profiles = powerState.availableProfiles.ifEmpty {
    listOf(PowerProfile.POWER_SAVER, PowerProfile.BALANCED, PowerProfile.PERFORMANCE)
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .aexDeckGlassSurface(shape = RoundedCornerShape(22.dp), surfaceAlpha = 0.70f)
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "POWER PROFILE",
        style = MaterialTheme.typography.labelSmall.copy(
          fontWeight = FontWeight.SemiBold,
          letterSpacing = 0.7.sp,
        ),
        color = AexDeckColors.TextMuted,
      )
      if (isUpdating) {
        CircularProgressIndicator(
          modifier = Modifier.size(14.dp),
          strokeWidth = 1.8.dp,
          color = AexDeckColors.AccentSky,
        )
      } else {
        Text(
          text = when {
            !powerState.synced -> "Syncing…"
            !powerState.profileAvailable -> "Unavailable"
            else -> powerState.activeProfile?.label ?: "Unknown"
          },
          style = MaterialTheme.typography.labelSmall,
          fontFamily = UbuntuMonoFontFamily,
          color = if (powerState.profileAvailable) AexDeckColors.AccentSky else AexDeckColors.TextMuted,
        )
      }
    }

    if (powerState.synced && !powerState.profileAvailable) {
      Text(
        text = "Ubuntu power-profiles-daemon is not available on this host.",
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextSecondary,
      )
    } else {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        profiles.forEach { profile ->
          val selected = powerState.activeProfile == profile
          val accent = when (profile) {
            PowerProfile.POWER_SAVER -> AexDeckColors.EmeraldConnected
            PowerProfile.BALANCED -> AexDeckColors.AccentBlue
            PowerProfile.PERFORMANCE -> AexDeckColors.AmberPending
          }
          val icon = when (profile) {
            PowerProfile.POWER_SAVER -> Icons.Rounded.EnergySavingsLeaf
            PowerProfile.BALANCED -> Icons.Rounded.Speed
            PowerProfile.PERFORMANCE -> Icons.Rounded.Bolt
          }
          Column(
            modifier = Modifier
              .weight(1f)
              .clip(RoundedCornerShape(14.dp))
              .background(
                if (selected) accent.copy(alpha = 0.18f) else AexDeckColors.SlateBg.copy(alpha = 0.76f),
              )
              .border(
                width = if (selected) 1.2.dp else 1.dp,
                color = if (selected) accent.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.06f),
                shape = RoundedCornerShape(14.dp),
              )
              .clickable(enabled = powerState.profileAvailable && !isUpdating && !selected) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSelectProfile(profile)
              }
              .padding(horizontal = 8.dp, vertical = 11.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
          ) {
            Icon(
              imageVector = icon,
              contentDescription = profile.label,
              tint = if (selected) accent else AexDeckColors.TextSecondary,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = profile.shortLabel,
              style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
              ),
              color = if (selected) AexDeckColors.TextPrimary else AexDeckColors.TextSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }

      if (powerState.performanceDegraded.isNotBlank()) {
        Text(
          text = "Performance degraded: ${powerState.performanceDegraded}",
          style = MaterialTheme.typography.labelSmall,
          color = AexDeckColors.AmberPending,
        )
      }
    }
  }
}

@Composable
private fun FanAndThermalCard(
  fan: FanState,
  thermal: ThermalState,
  isTogglingFan: Boolean,
  onSelectFanMode: (FanMode) -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  val isMax = fan.isMaxBoost
  val badgeAccent = if (isMax) AexDeckColors.AmberPending else AexDeckColors.EmeraldConnected

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .aexDeckGlassSurface(
        shape = RoundedCornerShape(22.dp),
        accentTint = if (isMax) AexDeckColors.AmberPending else null,
        borderColor = if (isMax) AexDeckColors.AmberPending.copy(alpha = 0.45f) else null,
        surfaceAlpha = 0.70f,
      )
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.Air,
          contentDescription = null,
          tint = if (isMax) AexDeckColors.AmberPending else AexDeckColors.AccentSky,
          modifier = Modifier.size(16.dp),
        )
        Text(
          text = "FAN & THERMAL",
          style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.7.sp,
          ),
          color = AexDeckColors.TextMuted,
        )
      }

      if (fan.supported) {
        Text(
          text = when (fan.mode) {
            FanMode.MAX -> "MAX BOOST"
            FanMode.AUTO -> "AUTO"
            FanMode.MANUAL -> "MANUAL"
            FanMode.UNKNOWN -> "UNKNOWN"
          },
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
          fontFamily = UbuntuMonoFontFamily,
          color = badgeAccent,
          modifier = Modifier
            .clip(CircleShape)
            .background(badgeAccent.copy(alpha = 0.14f))
            .padding(horizontal = 9.dp, vertical = 3.dp),
        )
      }
    }

    if (fan.supported) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FanModeSegmentButton(
          label = "Auto",
          subtitle = "EC Managed",
          selected = fan.mode == FanMode.AUTO,
          accent = AexDeckColors.AccentBlue,
          enabled = fan.controllable && !isTogglingFan,
          isLoading = isTogglingFan && fan.mode != FanMode.AUTO,
          onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onSelectFanMode(FanMode.AUTO)
          },
          modifier = Modifier.weight(1f),
        )
        FanModeSegmentButton(
          label = "Max Boost",
          subtitle = "Full Speed",
          selected = fan.mode == FanMode.MAX,
          accent = AexDeckColors.AmberPending,
          enabled = fan.controllable && !isTogglingFan,
          isLoading = isTogglingFan && fan.mode != FanMode.MAX,
          onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onSelectFanMode(FanMode.MAX)
          },
          modifier = Modifier.weight(1f),
        )
      }
    }

    AnimatedVisibility(
      visible = fan.setupRequired,
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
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
          text = "Fan hardware detected (${fan.driver.ifBlank { "hwmon" }}), but write permission is not configured. Run sudo ./scripts/setup-fan-control.sh on Ubuntu to enable Auto/Max control.",
          style = MaterialTheme.typography.bodySmall,
          color = AexDeckColors.TextPrimary,
        )
      }
    }

    if (fan.fans.isNotEmpty()) {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        fan.fans.chunked(2).forEach { rowFans ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            rowFans.forEach { reading ->
              FanRpmChip(
                reading = reading,
                isBoosted = isMax,
                modifier = Modifier.weight(1f),
              )
            }
            if (rowFans.size == 1 && fan.fans.size > 2) {
              Spacer(modifier = Modifier.weight(1f))
            }
          }
        }
      }
    }

    if (thermal.available && thermal.sensors.isNotEmpty()) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        thermal.sensors.forEach { sensor ->
          ThermalSensorChip(
            sensor = sensor,
            modifier = Modifier.weight(1f),
          )
        }
      }
    }
  }
}

@Composable
private fun FanModeSegmentButton(
  label: String,
  subtitle: String,
  selected: Boolean,
  accent: Color,
  enabled: Boolean,
  isLoading: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .clip(RoundedCornerShape(14.dp))
      .background(
        if (selected) accent.copy(alpha = 0.18f) else AexDeckColors.SlateBg.copy(alpha = 0.76f),
      )
      .border(
        width = if (selected) 1.2.dp else 1.dp,
        color = if (selected) accent.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.06f),
        shape = RoundedCornerShape(14.dp),
      )
      .clickable(enabled = enabled && !selected, onClick = onClick)
      .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelLarge.copy(
          fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        ),
        color = when {
          selected -> AexDeckColors.TextPrimary
          enabled -> AexDeckColors.TextSecondary
          else -> AexDeckColors.TextMuted
        },
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.labelSmall,
        color = AexDeckColors.TextMuted,
      )
    }

    if (isLoading) {
      CircularProgressIndicator(
        modifier = Modifier.size(15.dp),
        strokeWidth = 2.dp,
        color = accent,
      )
    }
  }
}

@Composable
private fun FanRpmChip(
  reading: FanReading,
  isBoosted: Boolean,
  modifier: Modifier = Modifier,
) {
  val formattedRpm = NumberFormat.getIntegerInstance(Locale.US).format(reading.rpm)
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(13.dp))
      .background(AexDeckColors.SlateBg.copy(alpha = 0.78f))
      .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(13.dp))
      .padding(horizontal = 12.dp, vertical = 9.dp),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Text(
      text = reading.label.ifBlank { reading.id.uppercase() },
      style = MaterialTheme.typography.labelSmall,
      color = AexDeckColors.TextMuted,
      maxLines = 1,
    )
    Text(
      text = "$formattedRpm RPM",
      style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
      fontFamily = UbuntuMonoFontFamily,
      color = if (isBoosted) AexDeckColors.AmberPending else AexDeckColors.TextPrimary,
      maxLines = 1,
    )
  }
}

@Composable
private fun ThermalSensorChip(
  sensor: ThermalSensor,
  modifier: Modifier = Modifier,
) {
  val severityColor = thermalTempColor(sensor.tempC)
  val formattedTemp = String.format(Locale.US, "%.0f°C", sensor.tempC)
  Row(
    modifier = modifier
      .clip(RoundedCornerShape(13.dp))
      .background(AexDeckColors.SlateBg.copy(alpha = 0.78f))
      .border(
        width = 1.dp,
        color = if (sensor.tempC >= 75.0) severityColor.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.06f),
        shape = RoundedCornerShape(13.dp),
      )
      .padding(horizontal = 12.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = sensor.label,
        style = MaterialTheme.typography.labelSmall,
        color = AexDeckColors.TextMuted,
        maxLines = 1,
      )
      Text(
        text = formattedTemp,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        fontFamily = UbuntuMonoFontFamily,
        color = if (sensor.tempC >= 75.0) severityColor else AexDeckColors.TextPrimary,
        maxLines = 1,
      )
    }

    Icon(
      imageVector = Icons.Rounded.DeviceThermostat,
      contentDescription = "${sensor.label} temperature",
      tint = severityColor,
      modifier = Modifier.size(18.dp),
    )
  }
}

private fun thermalTempColor(tempC: Double): Color = when {
  tempC >= 88.0 -> AexDeckColors.RoseError
  tempC >= 75.0 -> AexDeckColors.AmberPending
  else -> AexDeckColors.EmeraldConnected
}

@Composable
private fun SystemPowerActionsCard(
  actions: PowerActionsCapabilities,
  isLockExecuting: Boolean,
  executingAction: SystemPowerAction?,
  onLockScreen: () -> Unit,
  onRequestAction: (SystemPowerAction) -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  val anyExecuting = executingAction != null

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(22.dp))
      .background(AexDeckColors.SlateSurface)
      .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(22.dp))
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Text(
      text = "SYSTEM POWER",
      style = MaterialTheme.typography.labelSmall.copy(
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.7.sp,
      ),
      color = AexDeckColors.TextMuted,
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      PowerActionButton(
        label = "Lock",
        icon = Icons.Rounded.Lock,
        accent = AexDeckColors.AccentSky,
        enabled = !isLockExecuting && !anyExecuting,
        isLoading = isLockExecuting,
        onClick = {
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onLockScreen()
        },
        modifier = Modifier.weight(1f),
      )
      PowerActionButton(
        label = "Suspend",
        icon = Icons.Rounded.Bedtime,
        accent = AexDeckColors.AccentBlue,
        enabled = actions.canSuspend && !anyExecuting,
        isLoading = executingAction == SystemPowerAction.SUSPEND,
        onClick = {
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onRequestAction(SystemPowerAction.SUSPEND)
        },
        modifier = Modifier.weight(1f),
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      PowerActionButton(
        label = "Restart",
        icon = Icons.Rounded.RestartAlt,
        accent = AexDeckColors.AmberPending,
        enabled = actions.canRestart && !anyExecuting,
        isLoading = executingAction == SystemPowerAction.RESTART,
        onClick = {
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onRequestAction(SystemPowerAction.RESTART)
        },
        modifier = Modifier.weight(1f),
      )
      PowerActionButton(
        label = "Shutdown",
        icon = Icons.Rounded.PowerSettingsNew,
        accent = AexDeckColors.RoseError,
        enabled = actions.canShutdown && !anyExecuting,
        isLoading = executingAction == SystemPowerAction.SHUTDOWN,
        onClick = {
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onRequestAction(SystemPowerAction.SHUTDOWN)
        },
        modifier = Modifier.weight(1f),
      )
    }
  }
}

@Composable
private fun PowerActionButton(
  label: String,
  icon: ImageVector,
  accent: Color,
  enabled: Boolean,
  isLoading: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val effectiveAccent = if (enabled) accent else AexDeckColors.TextMuted
  Row(
    modifier = modifier
      .height(52.dp)
      .clip(RoundedCornerShape(15.dp))
      .background(if (enabled) accent.copy(alpha = 0.13f) else AexDeckColors.SlateBg.copy(alpha = 0.6f))
      .border(
        width = 1.dp,
        color = if (enabled) accent.copy(alpha = 0.34f) else Color.White.copy(alpha = 0.05f),
        shape = RoundedCornerShape(15.dp),
      )
      .clickable(enabled = enabled, onClick = onClick)
      .padding(horizontal = 13.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(9.dp),
  ) {
    if (isLoading) {
      CircularProgressIndicator(
        modifier = Modifier.size(18.dp),
        strokeWidth = 2.dp,
        color = effectiveAccent,
      )
    } else {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = effectiveAccent,
        modifier = Modifier.size(19.dp),
      )
    }
    Text(
      text = label,
      style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
      color = if (enabled) AexDeckColors.TextPrimary else AexDeckColors.TextMuted,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun BatteriesSectionCard(
  batteryState: BatteryState,
  focusedDeviceId: String?,
  isRefreshing: Boolean = false,
  onRetry: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(22.dp))
      .background(AexDeckColors.SlateSurface)
      .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(22.dp))
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "BATTERIES & PERIPHERALS",
        style = MaterialTheme.typography.labelSmall.copy(
          fontWeight = FontWeight.SemiBold,
          letterSpacing = 0.7.sp,
        ),
        color = AexDeckColors.TextMuted,
      )
      if (batteryState.available && batteryState.devices.isNotEmpty()) {
        val countText = if (batteryState.devices.size == 1) "1 device" else "${batteryState.devices.size} devices"
        Text(
          text = countText,
          style = MaterialTheme.typography.labelSmall,
          fontFamily = UbuntuMonoFontFamily,
          color = AexDeckColors.TextSecondary,
        )
      }
    }

    if (!batteryState.available) {
      BatteryUnavailableRow(onRetry = onRetry, isRefreshing = isRefreshing)
    } else if (!batteryState.synced && batteryState.devices.isEmpty()) {
      Text(
        text = "Syncing battery status…",
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextMuted,
      )
    } else if (batteryState.devices.isEmpty()) {
      Text(
        text = "No battery-powered devices detected on Ubuntu.",
        style = MaterialTheme.typography.bodySmall,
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
}

@Composable
private fun PowerActionConfirmationDialog(
  action: SystemPowerAction,
  isExecuting: Boolean,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  val title: String
  val body: String
  val confirmLabel: String
  val confirmColor: Color
  when (action) {
    SystemPowerAction.SUSPEND -> {
      title = "Suspend Ubuntu?"
      body = "Your laptop will enter sleep mode and disconnect from Android."
      confirmLabel = "Suspend"
      confirmColor = AexDeckColors.AccentBlue
    }
    SystemPowerAction.RESTART -> {
      title = "Restart Ubuntu?"
      body = "All open applications will close and your laptop will reboot. Unsaved work may be lost."
      confirmLabel = "Restart"
      confirmColor = AexDeckColors.AmberPending
    }
    SystemPowerAction.SHUTDOWN -> {
      title = "Shut down Ubuntu?"
      body = "Your laptop will power off completely. Unsaved work may be lost."
      confirmLabel = "Shut Down"
      confirmColor = AexDeckColors.RoseError
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = AexDeckColors.SlateSurface,
    titleContentColor = AexDeckColors.TextPrimary,
    textContentColor = AexDeckColors.TextSecondary,
    title = {
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
      )
    },
    text = {
      Text(
        text = body,
        style = MaterialTheme.typography.bodyMedium,
      )
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        enabled = !isExecuting,
      ) {
        Text("Cancel", color = AexDeckColors.TextSecondary)
      }
    },
    confirmButton = {
      Button(
        onClick = onConfirm,
        enabled = !isExecuting,
        colors = ButtonDefaults.buttonColors(
          containerColor = confirmColor,
          contentColor = Color.White,
        ),
        shape = RoundedCornerShape(12.dp),
      ) {
        if (isExecuting) {
          CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = Color.White,
          )
          Spacer(modifier = Modifier.size(8.dp))
        }
        Text(
          text = confirmLabel,
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        )
      }
    },
  )
}

internal fun formatResourceBytes(bytes: Long): String {
  val safe = bytes.coerceAtLeast(0L).toDouble()
  val kib = 1024.0
  val mib = kib * 1024.0
  val gib = mib * 1024.0
  val tib = gib * 1024.0
  return when {
    safe >= tib -> String.format(Locale.US, "%.1f TiB", safe / tib)
    safe >= gib -> String.format(Locale.US, "%.1f GiB", safe / gib)
    safe >= mib -> String.format(Locale.US, "%.0f MiB", safe / mib)
    safe >= kib -> String.format(Locale.US, "%.0f KiB", safe / kib)
    else -> "${bytes.coerceAtLeast(0L)} B"
  }
}

internal fun formatNetworkSpeed(bytesPerSec: Long?): String {
  if (bytesPerSec == null) return "--"
  val safe = bytesPerSec.coerceAtLeast(0L).toDouble()
  val kb = 1024.0
  val mb = kb * 1024.0
  val gb = mb * 1024.0
  return when {
    safe >= gb -> String.format(Locale.US, "%.1f GB/s", safe / gb)
    safe >= mb -> String.format(Locale.US, "%.1f MB/s", safe / mb)
    safe >= kb -> String.format(Locale.US, "%.0f KB/s", safe / kb)
    else -> "${bytesPerSec.coerceAtLeast(0L)} B/s"
  }
}

internal fun formatSystemUptime(seconds: Long): String {
  val safe = seconds.coerceAtLeast(0L)
  if (safe < 60L) return "Up <1m"
  val totalMinutes = safe / 60L
  val days = totalMinutes / (60L * 24L)
  val hours = (totalMinutes % (60L * 24L)) / 60L
  val minutes = totalMinutes % 60L
  return when {
    days > 0L && hours > 0L -> "Up ${days}d ${hours}h"
    days > 0L -> "Up ${days}d"
    hours > 0L && minutes > 0L -> "Up ${hours}h ${minutes}m"
    hours > 0L -> "Up ${hours}h"
    else -> "Up ${minutes}m"
  }
}

private fun resourceLoadColor(percent: Double?): Color = when {
  percent == null -> AexDeckColors.TextMuted
  percent >= 88.0 -> AexDeckColors.RoseError
  percent >= 70.0 -> AexDeckColors.AmberPending
  else -> AexDeckColors.EmeraldConnected
}

@Composable
private fun SystemResourcesCard(
  resources: SystemResourcesState,
) {
  val shape = RoundedCornerShape(22.dp)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .aexDeckGlassSurface(
        shape = shape,
        surfaceAlpha = 0.72f,
      )
      .padding(horizontal = 16.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Header: Title + Uptime pill
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Box(
          modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(AexDeckColors.AccentSky.copy(alpha = 0.16f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Memory,
            contentDescription = null,
            tint = AexDeckColors.AccentSky,
            modifier = Modifier.size(16.dp),
          )
        }
        Text(
          text = "SYSTEM RESOURCES",
          style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp,
          ),
          color = AexDeckColors.TextMuted,
        )
      }

      if (resources.uptimeSec > 0L) {
        Box(
          modifier = Modifier
            .clip(CircleShape)
            .background(AexDeckColors.SlateBg.copy(alpha = 0.78f))
            .border(1.dp, Color.White.copy(alpha = 0.06f), CircleShape)
            .padding(horizontal = 9.dp, vertical = 3.dp),
        ) {
          Text(
            text = formatSystemUptime(resources.uptimeSec),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = UbuntuMonoFontFamily,
            color = AexDeckColors.TextSecondary,
          )
        }
      }
    }

    // CPU
    ResourceProgressRow(
      label = "CPU",
      detail = resources.cpuPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "--",
      fraction = resources.cpuPercent?.let { (it / 100.0).toFloat().coerceIn(0f, 1f) },
      barColor = resourceLoadColor(resources.cpuPercent),
    )

    // RAM
    if (resources.memoryTotalBytes > 0L) {
      val memPct = resources.memoryPercent
      ResourceProgressRow(
        label = "RAM",
        detail = "${formatResourceBytes(resources.memoryUsedBytes)} / ${formatResourceBytes(resources.memoryTotalBytes)} · ${memPct.toInt()}%",
        fraction = (memPct / 100.0).toFloat().coerceIn(0f, 1f),
        barColor = resourceLoadColor(memPct),
      )
    }

    // Swap (only shown when swap is actively used)
    if (resources.swapTotalBytes > 0L && resources.swapUsedBytes > 0L) {
      val swapPct = resources.swapPercent
      ResourceProgressRow(
        label = "Swap",
        detail = "${formatResourceBytes(resources.swapUsedBytes)} / ${formatResourceBytes(resources.swapTotalBytes)} · ${swapPct.toInt()}%",
        fraction = (swapPct / 100.0).toFloat().coerceIn(0f, 1f),
        barColor = resourceLoadColor(swapPct),
      )
    }

    // Disks (per physical mount from /proc/mounts, fallback to single Disk /)
    if (resources.disks.isNotEmpty()) {
      resources.disks.forEach { disk ->
        val diskPct = disk.percent
        ResourceProgressRow(
          label = "Disk ${disk.mount}",
          detail = "${formatResourceBytes(disk.usedBytes)} / ${formatResourceBytes(disk.totalBytes)} · ${diskPct.toInt()}%",
          fraction = (diskPct / 100.0).toFloat().coerceIn(0f, 1f),
          barColor = resourceLoadColor(diskPct),
        )
      }
    } else if (resources.diskTotalBytes > 0L) {
      val diskPct = resources.diskPercent
      ResourceProgressRow(
        label = "Disk /",
        detail = "${formatResourceBytes(resources.diskUsedBytes)} / ${formatResourceBytes(resources.diskTotalBytes)} · ${diskPct.toInt()}%",
        fraction = (diskPct / 100.0).toFloat().coerceIn(0f, 1f),
        barColor = resourceLoadColor(diskPct),
      )
    }

    // Live Network Speed row
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(AexDeckColors.SlateBg.copy(alpha = 0.72f))
        .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(12.dp))
        .padding(horizontal = 12.dp, vertical = 9.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "Network",
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
        color = AexDeckColors.TextSecondary,
      )
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(
          text = "↓ ${formatNetworkSpeed(resources.netRxBytesPerSec)}",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
          fontFamily = UbuntuMonoFontFamily,
          color = if (resources.netRxBytesPerSec != null) AexDeckColors.EmeraldConnected else AexDeckColors.TextMuted,
        )
        Text(
          text = "↑ ${formatNetworkSpeed(resources.netTxBytesPerSec)}",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
          fontFamily = UbuntuMonoFontFamily,
          color = if (resources.netTxBytesPerSec != null) AexDeckColors.UbuntuCoral else AexDeckColors.TextMuted,
        )
      }
    }
  }
}

@Composable
private fun ResourceProgressRow(
  label: String,
  detail: String,
  fraction: Float?,
  barColor: Color,
) {
  Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
        color = AexDeckColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Text(
        text = detail,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        fontFamily = UbuntuMonoFontFamily,
        color = if (fraction != null) AexDeckColors.TextPrimary else AexDeckColors.TextMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(5.dp)
        .clip(CircleShape)
        .background(AexDeckColors.SlateBg.copy(alpha = 0.85f)),
    ) {
      if (fraction != null) {
        Box(
          modifier = Modifier
            .fillMaxWidth(fraction = fraction.coerceAtLeast(0.03f))
            .fillMaxHeight()
            .clip(CircleShape)
            .background(barColor),
        )
      }
    }
  }
}
