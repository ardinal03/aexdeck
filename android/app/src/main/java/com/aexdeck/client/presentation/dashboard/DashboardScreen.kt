package com.aexdeck.client.presentation.dashboard

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DisplaySettings
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EnergySavingsLeaf
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NetworkPing
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aexdeck.client.domain.model.AudioState
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DisplayInfo
import com.aexdeck.client.domain.model.DisplayState
import com.aexdeck.client.domain.model.FanMode
import com.aexdeck.client.domain.model.HostExtensionInfo
import com.aexdeck.client.domain.model.HostExtensionTileAction
import com.aexdeck.client.domain.model.MacroTile
import com.aexdeck.client.domain.model.PowerProfile
import com.aexdeck.client.domain.model.PowerState
import com.aexdeck.client.presentation.apps.NativeAppIconBox
import com.aexdeck.client.presentation.common.DiagnosticSnapshot
import com.aexdeck.client.presentation.common.SettingsDiagnosticsSheet
import com.aexdeck.client.presentation.common.AexDeckFloatingBannerHost
import com.aexdeck.client.presentation.common.AexDeckScrollbarOverlay
import com.aexdeck.client.presentation.common.LockScreenConfirmationDialog
import com.aexdeck.client.presentation.common.aexDeckAmbientBackdrop
import com.aexdeck.client.presentation.common.aexDeckGlassSurface
import com.aexdeck.client.presentation.theme.UbuntuMonoFontFamily
import com.aexdeck.client.presentation.theme.AexDeckColors
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

@Composable
fun DashboardScreen(
  windowWidthSizeClass: WindowWidthSizeClass,
  onOpenPairingManage: () -> Unit,
  onOpenPower: (String?) -> Unit,
  onOpenDisplay: () -> Unit,
  onOpenApps: () -> Unit,
  onOpenAudio: () -> Unit,
  onOpenWebLinks: () -> Unit,
  onOpenQuickFocus: () -> Unit,
  onManualDisconnect: () -> Unit,
  viewModel: DashboardViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val pendingOpenNotifications by viewModel.pendingOpenNotificationHistory.collectAsStateWithLifecycle()
  val connected = state.connectionState as? ConnectionState.Connected
  var showDiagnosticsSheet by remember { mutableStateOf(false) }
  var showNotificationsSheet by remember { mutableStateOf(false) }
  var showExtensionTilePicker by remember { mutableStateOf(false) }
  var pendingParamFormAction by remember { mutableStateOf<Pair<HostExtensionInfo, HostExtensionTileAction>?>(null) }
  var editingExtensionTile by remember { mutableStateOf<Triple<MacroTile, HostExtensionInfo, HostExtensionTileAction>?>(null) }

  LaunchedEffect(state.notificationsExtensionEnabled) {
    if (!state.notificationsExtensionEnabled) {
      showNotificationsSheet = false
    }
  }

  LaunchedEffect(pendingOpenNotifications, state.notificationsExtensionEnabled) {
    if (pendingOpenNotifications) {
      viewModel.consumeOpenNotificationHistoryRequest()
      if (state.notificationsExtensionEnabled) {
        showNotificationsSheet = true
        viewModel.markNotificationsRead()
      }
    }
  }

  val pinnedDeckTiles = remember(state.macroTiles, state.extensionsState) { state.pinnedDeckTiles }

  val handleDeckTileClick: (MacroTile) -> Unit = { tile ->
    if (state.isEditDeckMode && tile.isPinnedExtension) {
      val resolved = state.findExtensionTileAction(tile)
      if (resolved != null && resolved.second.paramsSchema.isNotEmpty()) {
        editingExtensionTile = Triple(tile, resolved.first, resolved.second)
      } else {
        viewModel.unpinTile(tile)
      }
    } else {
      viewModel.onDeckTileClick(tile)
    }
  }

  val navigateToPower: (String?) -> Unit = { deviceId ->
    viewModel.exitEditDeckMode()
    onOpenPower(deviceId)
  }

  val navigateToDisplay: () -> Unit = {
    viewModel.exitEditDeckMode()
    onOpenDisplay()
  }

  val navigateToApps: () -> Unit = {
    viewModel.exitEditDeckMode()
    onOpenApps()
  }

  val navigateToAudio: () -> Unit = {
    viewModel.exitEditDeckMode()
    onOpenAudio()
  }

  val navigateToWebLinks: () -> Unit = {
    viewModel.exitEditDeckMode()
    onOpenWebLinks()
  }

  val navigateToQuickFocus: () -> Unit = {
    viewModel.exitEditDeckMode()
    onOpenQuickFocus()
  }

  val handleDisconnect: () -> Unit = {
    onManualDisconnect()
    viewModel.disconnect()
  }

  BackHandler(enabled = state.isEditDeckMode) {
    viewModel.exitEditDeckMode()
  }

  val handleFanQuickClick: () -> Unit = {
    if (state.powerState.fan.setupRequired || !state.powerState.fan.controllable) {
      navigateToPower(null)
    } else {
      viewModel.toggleFanMode()
    }
  }

  val handlePowerProfileQuickClick: () -> Unit = {
    if (DashboardViewModel.nextPowerProfile(state.powerState) != null) {
      viewModel.cyclePowerProfile()
    } else {
      navigateToPower(null)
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
      DashboardUnifiedTopBar(
        hostName = connected?.host?.name ?: "Ubuntu",
        hostSubtitle = connected?.let {
          val endpoint = if (it.host.tcpPort != 8443) {
            "DEV · ${it.host.address}:${it.host.tcpPort}"
          } else {
            it.host.address
          }
          "$endpoint · ${it.host.source.uppercase()}"
        } ?: "Local session",
        lastPingMs = state.lastPingMs,
        showNotificationsButton = state.notificationsExtensionEnabled,
        notificationsEnabled = state.notificationsEnabled,
        hasUnreadNotifications = state.hasUnreadNotifications,
        onOpenPairingManage = {
          viewModel.exitEditDeckMode()
          onOpenPairingManage()
        },
        onOpenNotifications = {
          showNotificationsSheet = true
          viewModel.markNotificationsRead()
        },
        onOpenDiagnostics = { showDiagnosticsSheet = true },
        onPing = viewModel::ping,
        onDisconnect = handleDisconnect,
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
      val portraitPinnedColumns = if (windowWidthSizeClass != WindowWidthSizeClass.Compact) 4 else 3

      if (isSideBySideLayout) {
        LandscapeDashboardContent(
          state = state,
          pinnedDeckTiles = pinnedDeckTiles,
          onOpenPower = navigateToPower,
          onRefreshBattery = viewModel::refreshBattery,
          onOpenDisplay = navigateToDisplay,
          onLockScreen = viewModel::requestLockScreen,
          onToggleMicMute = viewModel::toggleMicMute,
          onToggleFanMode = handleFanQuickClick,
          onCyclePowerProfile = handlePowerProfileQuickClick,
          onToggleNightLight = viewModel::toggleNightLight,
          onOpenAudioStudio = navigateToAudio,
          onVolumeSliderChange = viewModel::onVolumeSliderChange,
          onVolumeSliderChangeFinished = viewModel::onVolumeSliderChangeFinished,
          onToggleVolumeMute = viewModel::toggleVolumeMute,
          onRetryVolumeUnavailable = viewModel::refreshVolume,
          onToggleMediaPlayPause = viewModel::toggleMediaPlayPause,
          onMediaPrevious = viewModel::mediaPrevious,
          onMediaNext = viewModel::mediaNext,
          onMediaRewind10s = viewModel::mediaRewind10s,
          onMediaForward10s = viewModel::mediaForward10s,
          onSelectMediaPlayer = viewModel::selectMediaPlayer,
          onMediaArtworkUrlLoadFailed = viewModel::onMediaArtworkUrlLoadFailed,
          onRetryMediaUnavailable = viewModel::refreshMedia,
          onOpenApps = navigateToApps,
          onOpenWebLinks = navigateToWebLinks,
          onOpenQuickFocus = navigateToQuickFocus,
          onOpenAddExtensionTile = { showExtensionTilePicker = true },
          onToggleEditDeckMode = viewModel::toggleEditDeckMode,
          onDeckTileClick = handleDeckTileClick,
          onUnpinDeckTile = viewModel::unpinTile,
          onReorderDeckTiles = viewModel::reorderDeckTiles,
        )
      } else {
        PortraitDashboardContent(
          state = state,
          pinnedDeckTiles = pinnedDeckTiles,
          pinnedColumns = portraitPinnedColumns,
          onOpenPower = navigateToPower,
          onRefreshBattery = viewModel::refreshBattery,
          onOpenDisplay = navigateToDisplay,
          onLockScreen = viewModel::requestLockScreen,
          onToggleMicMute = viewModel::toggleMicMute,
          onToggleFanMode = handleFanQuickClick,
          onCyclePowerProfile = handlePowerProfileQuickClick,
          onToggleNightLight = viewModel::toggleNightLight,
          onOpenAudioStudio = navigateToAudio,
          onVolumeSliderChange = viewModel::onVolumeSliderChange,
          onVolumeSliderChangeFinished = viewModel::onVolumeSliderChangeFinished,
          onToggleVolumeMute = viewModel::toggleVolumeMute,
          onRetryVolumeUnavailable = viewModel::refreshVolume,
          onToggleMediaPlayPause = viewModel::toggleMediaPlayPause,
          onMediaPrevious = viewModel::mediaPrevious,
          onMediaNext = viewModel::mediaNext,
          onMediaRewind10s = viewModel::mediaRewind10s,
          onMediaForward10s = viewModel::mediaForward10s,
          onSelectMediaPlayer = viewModel::selectMediaPlayer,
          onMediaArtworkUrlLoadFailed = viewModel::onMediaArtworkUrlLoadFailed,
          onRetryMediaUnavailable = viewModel::refreshMedia,
          onOpenApps = navigateToApps,
          onOpenWebLinks = navigateToWebLinks,
          onOpenQuickFocus = navigateToQuickFocus,
          onOpenAddExtensionTile = { showExtensionTilePicker = true },
          onToggleEditDeckMode = viewModel::toggleEditDeckMode,
          onDeckTileClick = handleDeckTileClick,
          onUnpinDeckTile = viewModel::unpinTile,
          onReorderDeckTiles = viewModel::reorderDeckTiles,
        )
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

    if (state.pendingLockScreenConfirm) {
      LockScreenConfirmationDialog(
        isExecuting = state.isLockScreenExecuting,
        onConfirm = viewModel::confirmLockScreen,
        onDismiss = viewModel::dismissLockScreenDialog,
      )
    }

    val confirmExtTile = state.pendingConfirmExtensionTile
    if (confirmExtTile != null) {
      ExtensionTileConfirmDialog(
        tile = confirmExtTile,
        isExecuting = state.executingTileId == confirmExtTile.id,
        onConfirm = viewModel::confirmExtensionTileExecution,
        onDismiss = viewModel::dismissExtensionTileConfirmDialog,
      )
    }

    if (showDiagnosticsSheet) {
      SettingsDiagnosticsSheet(
        snapshot = DiagnosticSnapshot(
          connectionState = state.connectionState,
          isLocalNetworkAvailable = state.isLocalNetworkAvailable,
          lastPingMs = state.lastPingMs,
        ),
        keepScreenAwake = state.keepScreenAwake,
        keepScreenAwakeMinBatteryPercent = state.keepScreenAwakeMinBatteryPercent,
        notificationsEnabled = state.notificationsEnabled,
        mutedNotificationAppsCount = state.mutedNotificationApps.size,
        hostExtensions = state.extensionsState,
        onToggleKeepScreenAwake = viewModel::setKeepScreenAwake,
        onSelectKeepScreenAwakeMinBattery = viewModel::setKeepScreenAwakeMinBatteryPercent,
        onToggleNotificationsEnabled = viewModel::setNotificationsEnabled,
        onOpenExtensionTilePicker = {
          showDiagnosticsSheet = false
          showExtensionTilePicker = true
        },
        onDismiss = { showDiagnosticsSheet = false },
      )
    }

    if (showExtensionTilePicker) {
      ExtensionTilePickerSheet(
        extensions = state.extensionsState.extensions,
        iconBytesById = state.appIconBytesById,
        onEnsureExtensionIcon = viewModel::ensureExtensionIconLoaded,
        onSelectAction = { ext, action ->
          showExtensionTilePicker = false
          if (action.paramsSchema.isEmpty()) {
            viewModel.pinExtensionTile(ext, action)
          } else {
            pendingParamFormAction = ext to action
          }
        },
        onDismiss = { showExtensionTilePicker = false },
      )
    }

    val createPair = pendingParamFormAction
    if (createPair != null) {
      DynamicParamFormSheet(
        extension = createPair.first,
        action = createPair.second,
        onSave = { title, paramsJson ->
          viewModel.pinExtensionTile(
            extension = createPair.first,
            action = createPair.second,
            customTitle = title,
            paramsJson = paramsJson,
          )
          pendingParamFormAction = null
        },
        onDismiss = { pendingParamFormAction = null },
      )
    }

    val editTriple = editingExtensionTile
    if (editTriple != null) {
      DynamicParamFormSheet(
        extension = editTriple.second,
        action = editTriple.third,
        existingTile = editTriple.first,
        onSave = { title, paramsJson ->
          viewModel.updateExtensionTile(
            tile = editTriple.first,
            title = title,
            paramsJson = paramsJson,
          )
          editingExtensionTile = null
        },
        onDismiss = { editingExtensionTile = null },
      )
    }

    if (showNotificationsSheet && state.notificationsExtensionEnabled) {
      NotificationHistorySheet(
        notifications = state.notificationHistory,
        notificationsEnabled = state.notificationsEnabled,
        mutedApps = state.mutedNotificationApps,
        onToggleEnabled = viewModel::setNotificationsEnabled,
        onMuteApp = viewModel::muteNotificationApp,
        onUnmuteApp = viewModel::unmuteNotificationApp,
        onClearAll = viewModel::clearNotificationHistory,
        onDismiss = { showNotificationsSheet = false },
      )
    }

    val sheetTile = state.appWindowsSheetTile
    if (sheetTile != null && state.quickFocusEnabled) {
      val matchingWindows = state.matchingWindowsForTile(sheetTile)
      AppWindowsPickerBottomSheet(
        tile = sheetTile,
        windows = matchingWindows,
        appIconBytes = state.appIconBytesById[sheetTile.iconId],
        isExecuting = state.executingTileId != null,
        onFocusWindow = viewModel::focusWindowFromSheet,
        onOpenNewWindow = { viewModel.launchNewWindowFromSheet(sheetTile) },
        onDismiss = viewModel::dismissAppWindowsSheet,
      )
    }
  }
}

@Composable
private fun DashboardUnifiedTopBar(
  hostName: String,
  hostSubtitle: String,
  lastPingMs: Long?,
  showNotificationsButton: Boolean,
  notificationsEnabled: Boolean,
  hasUnreadNotifications: Boolean,
  onOpenPairingManage: () -> Unit,
  onOpenNotifications: () -> Unit,
  onOpenDiagnostics: () -> Unit,
  onPing: () -> Unit,
  onDisconnect: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .statusBarsPadding()
      .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Tappable Host Identity -> Pairing / Manage Connection
    Column(
      modifier = Modifier
        .weight(1f)
        .clip(RoundedCornerShape(14.dp))
        .clickable(onClick = onOpenPairingManage)
        .padding(horizontal = 4.dp, vertical = 4.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
      ) {
        Box(
          modifier = Modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(AexDeckColors.EmeraldConnected),
        )
        Text(
          text = hostName,
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = AexDeckColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        Icon(
          imageVector = Icons.Rounded.ChevronRight,
          contentDescription = "Manage connection",
          tint = AexDeckColors.TextMuted,
          modifier = Modifier.size(16.dp),
        )
      }

      Text(
        text = if (lastPingMs != null) "$hostSubtitle · ${lastPingMs} ms" else hostSubtitle,
        style = MaterialTheme.typography.labelSmall,
        fontFamily = UbuntuMonoFontFamily,
        color = AexDeckColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    // Compact Ping Squircle (latency ms is shown in host subtitle)
    Box(
      modifier = Modifier
        .size(36.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(AexDeckColors.SlateSurface)
        .border(
          width = 1.dp,
          color = if (lastPingMs != null) {
            AexDeckColors.EmeraldConnected.copy(alpha = 0.4f)
          } else {
            Color.White.copy(alpha = 0.07f)
          },
          shape = RoundedCornerShape(12.dp),
        )
        .clickable(onClick = onPing),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Rounded.NetworkPing,
        contentDescription = "Ping host",
        tint = if (lastPingMs != null) AexDeckColors.EmeraldConnected else AexDeckColors.TextSecondary,
        modifier = Modifier.size(17.dp),
      )
    }

    // Compact Notifications Bell Squircle (with unread dot badge)
    if (showNotificationsButton) {
      Box(
        modifier = Modifier
          .size(36.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(AexDeckColors.SlateSurface)
          .border(
            width = 1.dp,
            color = when {
              !notificationsEnabled -> AexDeckColors.AmberPending.copy(alpha = 0.35f)
              hasUnreadNotifications -> AexDeckColors.UbuntuCoral.copy(alpha = 0.5f)
              else -> Color.White.copy(alpha = 0.07f)
            },
            shape = RoundedCornerShape(12.dp),
          )
          .clickable(onClick = onOpenNotifications),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = if (notificationsEnabled) {
            Icons.Rounded.Notifications
          } else {
            Icons.Rounded.NotificationsOff
          },
          contentDescription = "Ubuntu notifications",
          tint = when {
            !notificationsEnabled -> AexDeckColors.AmberPending
            hasUnreadNotifications -> AexDeckColors.UbuntuCoral
            else -> AexDeckColors.TextSecondary
          },
          modifier = Modifier.size(17.dp),
        )
        if (hasUnreadNotifications && notificationsEnabled) {
          Box(
            modifier = Modifier
              .align(Alignment.TopEnd)
              .padding(top = 6.dp, end = 6.dp)
              .size(7.dp)
              .clip(CircleShape)
              .background(AexDeckColors.UbuntuCoral),
          )
        }
      }
    }

    // Compact Settings & Diagnostics Squircle
    Box(
      modifier = Modifier
        .size(36.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(AexDeckColors.SlateSurface)
        .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(12.dp))
        .clickable(onClick = onOpenDiagnostics),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Rounded.Settings,
        contentDescription = "Settings and diagnostics",
        tint = AexDeckColors.TextSecondary,
        modifier = Modifier.size(17.dp),
      )
    }

    // Compact Disconnect Squircle
    Box(
      modifier = Modifier
        .size(36.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(AexDeckColors.RoseError.copy(alpha = 0.14f))
        .border(1.dp, AexDeckColors.RoseError.copy(alpha = 0.32f), RoundedCornerShape(12.dp))
        .clickable(onClick = onDisconnect),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Rounded.PowerSettingsNew,
        contentDescription = "Disconnect",
        tint = AexDeckColors.RoseError,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}

internal enum class PortraitDashboardHeaderSlot(val key: String) {
  VOLUME("dashboard-volume"),
  BENTO("dashboard-bento"),
  MEDIA("dashboard-media"),
  QUICK_ACTIONS("dashboard-quick-actions"),
  QUICK_FOCUS("dashboard-quick-focus"),
  PINNED_HEADER("dashboard-pinned-header"),
}

internal fun visiblePortraitDashboardHeaderSlots(
  showSystemBento: Boolean,
  quickFocusEnabled: Boolean,
): List<PortraitDashboardHeaderSlot> =
  PortraitDashboardHeaderSlot.entries.filter { slot ->
    when (slot) {
      PortraitDashboardHeaderSlot.BENTO -> showSystemBento
      PortraitDashboardHeaderSlot.QUICK_FOCUS -> quickFocusEnabled
      else -> true
    }
  }

internal fun resolvePortraitPinnedReorderIndices(
  fromGridIndex: Int,
  toGridIndex: Int,
  headerItemCount: Int,
  pinnedCount: Int,
): Pair<Int, Int>? {
  val fromPinnedIdx = fromGridIndex - headerItemCount
  val toPinnedIdx = toGridIndex - headerItemCount
  return if (fromPinnedIdx in 0 until pinnedCount && toPinnedIdx in 0 until pinnedCount) {
    fromPinnedIdx to toPinnedIdx
  } else {
    null
  }
}

@Composable
private fun PortraitDashboardContent(
  state: DashboardUiState,
  pinnedDeckTiles: List<MacroTile>,
  pinnedColumns: Int,
  onOpenPower: (String?) -> Unit,
  onRefreshBattery: () -> Unit,
  onOpenDisplay: () -> Unit,
  onLockScreen: () -> Unit,
  onToggleMicMute: () -> Unit,
  onToggleFanMode: () -> Unit,
  onCyclePowerProfile: () -> Unit,
  onToggleNightLight: () -> Unit,
  onOpenAudioStudio: () -> Unit,
  onVolumeSliderChange: (Int) -> Unit,
  onVolumeSliderChangeFinished: () -> Unit,
  onToggleVolumeMute: () -> Unit,
  onRetryVolumeUnavailable: () -> Unit,
  onToggleMediaPlayPause: () -> Unit,
  onMediaPrevious: () -> Unit,
  onMediaNext: () -> Unit,
  onMediaRewind10s: () -> Unit,
  onMediaForward10s: () -> Unit,
  onSelectMediaPlayer: (String) -> Unit,
  onMediaArtworkUrlLoadFailed: (String) -> Unit,
  onRetryMediaUnavailable: () -> Unit,
  onOpenApps: () -> Unit,
  onOpenWebLinks: () -> Unit,
  onOpenQuickFocus: () -> Unit,
  onOpenAddExtensionTile: () -> Unit,
  onToggleEditDeckMode: () -> Unit,
  onDeckTileClick: (MacroTile) -> Unit,
  onUnpinDeckTile: (MacroTile) -> Unit,
  onReorderDeckTiles: (Int, Int) -> Unit,
) {
  val showSystemBento = state.batteryEnabled || state.powerEnabled || state.displayEnabled
  val headerSlots = remember(showSystemBento, state.quickFocusEnabled) {
    visiblePortraitDashboardHeaderSlots(
      showSystemBento = showSystemBento,
      quickFocusEnabled = state.quickFocusEnabled,
    )
  }
  val currentHeaderItemCount by rememberUpdatedState(headerSlots.size)
  val currentPinnedCount by rememberUpdatedState(pinnedDeckTiles.size)
  val haptics = LocalHapticFeedback.current
  val lazyGridState = rememberLazyGridState()
  val reorderableState = rememberReorderableLazyGridState(lazyGridState) { from, to ->
    val resolved = resolvePortraitPinnedReorderIndices(
      fromGridIndex = from.index,
      toGridIndex = to.index,
      headerItemCount = currentHeaderItemCount,
      pinnedCount = currentPinnedCount,
    )
    if (resolved != null) {
      onReorderDeckTiles(resolved.first, resolved.second)
      haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
  }

  Box(modifier = Modifier.fillMaxSize()) {
    LazyVerticalGrid(
      columns = GridCells.Fixed(pinnedColumns),
      state = lazyGridState,
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 22.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      headerSlots.forEach { slot ->
        item(key = slot.key, span = { GridItemSpan(maxLineSpan) }) {
          when (slot) {
            PortraitDashboardHeaderSlot.VOLUME -> VolumeControlCard(
              volumeState = state.volumeState,
              audioState = state.audioState,
              isDraggingVolume = state.isDraggingVolume,
              onSliderChange = onVolumeSliderChange,
              onSliderChangeFinished = onVolumeSliderChangeFinished,
              onToggleMute = onToggleVolumeMute,
              onOpenAudioStudio = onOpenAudioStudio,
              onRetryUnavailable = onRetryVolumeUnavailable,
            )

            PortraitDashboardHeaderSlot.BENTO -> SystemBentoBlock(
              state = state,
              onOpenPower = onOpenPower,
              onRefreshBattery = onRefreshBattery,
              onOpenDisplay = onOpenDisplay,
            )

            PortraitDashboardHeaderSlot.QUICK_ACTIONS -> QuickActionsStrip(
              state = state,
              onLockScreen = onLockScreen,
              onToggleMicMute = onToggleMicMute,
              onOpenAudioStudio = onOpenAudioStudio,
              onToggleFanMode = onToggleFanMode,
              onCyclePowerProfile = onCyclePowerProfile,
              onToggleNightLight = onToggleNightLight,
              onOpenDisplay = onOpenDisplay,
            )

            PortraitDashboardHeaderSlot.MEDIA -> MediaControlCard(
              mediaState = state.mediaState,
              artworkBytes = state.mediaArtworkBytes,
              artworkBytesId = state.mediaArtworkBytesId,
              failedArtworkId = state.failedArtworkId,
              pendingSeekSeconds = state.pendingMediaSeekSeconds,
              seekPulseKey = state.mediaSeekPulseKey,
              onTogglePlayPause = onToggleMediaPlayPause,
              onPrevious = onMediaPrevious,
              onNext = onMediaNext,
              onRewind10s = onMediaRewind10s,
              onForward10s = onMediaForward10s,
              onSelectPlayer = onSelectMediaPlayer,
              onArtworkUrlLoadFailed = onMediaArtworkUrlLoadFailed,
              onRetryUnavailable = onRetryMediaUnavailable,
            )

            PortraitDashboardHeaderSlot.QUICK_FOCUS -> QuickFocusDashboardPill(
              windowsState = state.windowsState,
              appIconBytesById = state.appIconBytesById,
              onClick = onOpenQuickFocus,
            )

            PortraitDashboardHeaderSlot.PINNED_HEADER -> PinnedAppsHeader(
              pinnedCount = pinnedDeckTiles.size,
              hasExtensionTiles = pinnedDeckTiles.any { it.isPinnedExtension },
              isEditMode = state.isEditDeckMode,
              showAddTileButton = state.hasAvailableExtensionTileActions || state.isEditDeckMode,
              showWebLinksButton = state.webEnabled,
              onAddExtensionTile = onOpenAddExtensionTile,
              onToggleEditMode = onToggleEditDeckMode,
              onOpenWebLinks = onOpenWebLinks,
              onOpenAllApps = onOpenApps,
              modifier = Modifier.padding(top = 4.dp),
            )
          }
        }
      }

      // Pinned Deck Grid (Pinned Apps + Dynamic Extension Tiles)
      if (pinnedDeckTiles.isEmpty()) {
        item(key = "dashboard-pinned-empty", span = { GridItemSpan(maxLineSpan) }) {
          PinnedAppsEmptyCard(onOpenAllApps = onOpenApps)
        }
      } else {
        items(pinnedDeckTiles, key = { it.id }) { tile ->
          val matching = state.matchingWindowsForTile(tile)
          val isExtActive = state.isExtensionTileActive(tile)
          val liveBadge = state.extensionTileBadge(tile)
          val canConfigureInEdit = tile.isPinnedExtension &&
            state.findExtensionTileAction(tile)?.second?.paramsSchema?.isNotEmpty() == true
          ReorderableItem(reorderableState, key = tile.id) { isDragging ->
            CompactPinnedAppTile(
              tile = tile,
              appIconBytes = state.appIconBytesById[tile.iconId],
              isExecuting = state.executingTileId == tile.id,
              isDragging = isDragging,
              isEditMode = state.isEditDeckMode,
              isExtensionActive = isExtActive,
              liveBadgeText = liveBadge,
              canConfigureInEdit = canConfigureInEdit,
              runningWindowCount = matching.size,
              isAnyWindowFocused = matching.any { it.focused },
              onUnpinClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onUnpinDeckTile(tile)
              },
              onClick = {
                if (state.isEditDeckMode || state.executingTileId == null) {
                  haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                  onDeckTileClick(tile)
                }
              },
              modifier = Modifier.longPressDraggableHandle(
                enabled = !state.isEditDeckMode,
                onDragStarted = {
                  haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                },
              ),
            )
          }
        }
      }
    }

    AexDeckScrollbarOverlay(
      gridState = lazyGridState,
      modifier = Modifier.align(Alignment.CenterEnd),
    )
  }
}

@Composable
private fun LandscapeDashboardContent(
  state: DashboardUiState,
  pinnedDeckTiles: List<MacroTile>,
  onOpenPower: (String?) -> Unit,
  onRefreshBattery: () -> Unit,
  onOpenDisplay: () -> Unit,
  onLockScreen: () -> Unit,
  onToggleMicMute: () -> Unit,
  onToggleFanMode: () -> Unit,
  onCyclePowerProfile: () -> Unit,
  onToggleNightLight: () -> Unit,
  onOpenAudioStudio: () -> Unit,
  onVolumeSliderChange: (Int) -> Unit,
  onVolumeSliderChangeFinished: () -> Unit,
  onToggleVolumeMute: () -> Unit,
  onRetryVolumeUnavailable: () -> Unit,
  onToggleMediaPlayPause: () -> Unit,
  onMediaPrevious: () -> Unit,
  onMediaNext: () -> Unit,
  onMediaRewind10s: () -> Unit,
  onMediaForward10s: () -> Unit,
  onSelectMediaPlayer: (String) -> Unit,
  onMediaArtworkUrlLoadFailed: (String) -> Unit,
  onRetryMediaUnavailable: () -> Unit,
  onOpenApps: () -> Unit,
  onOpenWebLinks: () -> Unit,
  onOpenQuickFocus: () -> Unit,
  onOpenAddExtensionTile: () -> Unit,
  onToggleEditDeckMode: () -> Unit,
  onDeckTileClick: (MacroTile) -> Unit,
  onUnpinDeckTile: (MacroTile) -> Unit,
  onReorderDeckTiles: (Int, Int) -> Unit,
) {
  val leftScrollState = rememberScrollState()
  val haptics = LocalHapticFeedback.current
  val rightGridState = rememberLazyGridState()
  val currentPinnedCount by rememberUpdatedState(pinnedDeckTiles.size)
  val reorderableState = rememberReorderableLazyGridState(rightGridState) { from, to ->
    if (from.index in 0 until currentPinnedCount && to.index in 0 until currentPinnedCount) {
      onReorderDeckTiles(from.index, to.index)
      haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
  }

  Row(
    modifier = Modifier
      .fillMaxSize()
      .padding(bottom = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    // Left Pane: Curated Bento System Controls
    Box(
      modifier = Modifier
        .weight(1.0f)
        .fillMaxHeight(),
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .verticalScroll(leftScrollState)
          .padding(start = 18.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        VolumeControlCard(
          volumeState = state.volumeState,
          audioState = state.audioState,
          isDraggingVolume = state.isDraggingVolume,
          onSliderChange = onVolumeSliderChange,
          onSliderChangeFinished = onVolumeSliderChangeFinished,
          onToggleMute = onToggleVolumeMute,
          onOpenAudioStudio = onOpenAudioStudio,
          onRetryUnavailable = onRetryVolumeUnavailable,
        )
        if (state.batteryEnabled || state.powerEnabled || state.displayEnabled) {
          SystemBentoBlock(
            state = state,
            onOpenPower = onOpenPower,
            onRefreshBattery = onRefreshBattery,
            onOpenDisplay = onOpenDisplay,
          )
        }
        MediaControlCard(
          mediaState = state.mediaState,
          artworkBytes = state.mediaArtworkBytes,
          artworkBytesId = state.mediaArtworkBytesId,
          failedArtworkId = state.failedArtworkId,
          pendingSeekSeconds = state.pendingMediaSeekSeconds,
          seekPulseKey = state.mediaSeekPulseKey,
          onTogglePlayPause = onToggleMediaPlayPause,
          onPrevious = onMediaPrevious,
          onNext = onMediaNext,
          onRewind10s = onMediaRewind10s,
          onForward10s = onMediaForward10s,
          onSelectPlayer = onSelectMediaPlayer,
          onArtworkUrlLoadFailed = onMediaArtworkUrlLoadFailed,
          onRetryUnavailable = onRetryMediaUnavailable,
        )
      }

      AexDeckScrollbarOverlay(
        scrollState = leftScrollState,
        modifier = Modifier.align(Alignment.CenterEnd),
      )
    }

    // Right Pane: Pinned Quick Actions Strip + 4-Column Pinned Apps Deck
    Column(
      modifier = Modifier
        .weight(1.25f)
        .fillMaxHeight(),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      QuickActionsStrip(
        state = state,
        onLockScreen = onLockScreen,
        onToggleMicMute = onToggleMicMute,
        onOpenAudioStudio = onOpenAudioStudio,
        onToggleFanMode = onToggleFanMode,
        onCyclePowerProfile = onCyclePowerProfile,
        onToggleNightLight = onToggleNightLight,
        onOpenDisplay = onOpenDisplay,
        modifier = Modifier.padding(start = 6.dp, end = 18.dp, top = 4.dp),
      )

      if (state.quickFocusEnabled) {
        QuickFocusDashboardPill(
          windowsState = state.windowsState,
          appIconBytesById = state.appIconBytesById,
          onClick = onOpenQuickFocus,
          modifier = Modifier.padding(start = 6.dp, end = 18.dp),
        )
      }

      PinnedAppsHeader(
        pinnedCount = pinnedDeckTiles.size,
        hasExtensionTiles = pinnedDeckTiles.any { it.isPinnedExtension },
        isEditMode = state.isEditDeckMode,
        showAddTileButton = state.hasAvailableExtensionTileActions || state.isEditDeckMode,
        showWebLinksButton = state.webEnabled,
        onAddExtensionTile = onOpenAddExtensionTile,
        onToggleEditMode = onToggleEditDeckMode,
        onOpenWebLinks = onOpenWebLinks,
        onOpenAllApps = onOpenApps,
        modifier = Modifier.padding(start = 6.dp, end = 18.dp),
      )

      Box(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth(),
      ) {
        if (pinnedDeckTiles.isEmpty()) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(start = 6.dp, end = 18.dp),
          ) {
            PinnedAppsEmptyCard(onOpenAllApps = onOpenApps)
          }
        } else {
          LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            state = rightGridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 6.dp, end = 18.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            items(pinnedDeckTiles, key = { it.id }) { tile ->
              val matching = state.matchingWindowsForTile(tile)
              val isExtActive = state.isExtensionTileActive(tile)
              val liveBadge = state.extensionTileBadge(tile)
              val canConfigureInEdit = tile.isPinnedExtension &&
                state.findExtensionTileAction(tile)?.second?.paramsSchema?.isNotEmpty() == true
              ReorderableItem(reorderableState, key = tile.id) { isDragging ->
                CompactPinnedAppTile(
                  tile = tile,
                  appIconBytes = state.appIconBytesById[tile.iconId],
                  isExecuting = state.executingTileId == tile.id,
                  isDragging = isDragging,
                  isEditMode = state.isEditDeckMode,
                  isExtensionActive = isExtActive,
                  liveBadgeText = liveBadge,
                  canConfigureInEdit = canConfigureInEdit,
                  runningWindowCount = matching.size,
                  isAnyWindowFocused = matching.any { it.focused },
                  onUnpinClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUnpinDeckTile(tile)
                  },
                  onClick = {
                    if (state.isEditDeckMode || state.executingTileId == null) {
                      haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                      onDeckTileClick(tile)
                    }
                  },
                  modifier = Modifier.longPressDraggableHandle(
                    enabled = !state.isEditDeckMode,
                    onDragStarted = {
                      haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                  ),
                )
              }
            }
          }

          AexDeckScrollbarOverlay(
            gridState = rightGridState,
            modifier = Modifier.align(Alignment.CenterEnd),
          )
        }
      }
    }
  }
}

@Composable
private fun SystemBentoBlock(
  state: DashboardUiState,
  onOpenPower: (String?) -> Unit,
  onRefreshBattery: () -> Unit,
  onOpenDisplay: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .height(IntrinsicSize.Min),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Left Column: Power & Peripherals Card (Battery-backed, or Power-only Bento when battery is disabled)
    if (state.batteryEnabled) {
      PeripheralBatteryCard(
        batteryState = state.batteryState,
        isRefreshing = state.isRefreshingBattery,
        activeProfileLabel = if (state.powerEnabled) state.powerState.activeProfile?.shortLabel else null,
        title = if (state.powerEnabled) "Power" else "Battery",
        onOpenDetails = onOpenPower,
        onRefresh = onRefreshBattery,
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight(),
      )
    } else if (state.powerEnabled) {
      PowerBentoCard(
        powerState = state.powerState,
        onClick = { onOpenPower(null) },
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight(),
      )
    }

    // Right Column: Symmetrical Enriched Display Card
    if (state.displayEnabled) {
      DisplayBentoCard(
        displayState = state.displayState,
        onClick = onOpenDisplay,
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight(),
      )
    }
  }
}

@Composable
private fun PowerBentoCard(
  powerState: PowerState,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by animateFloatAsState(
    targetValue = if (isPressed) 0.97f else 1f,
    animationSpec = spring(),
    label = "powerBentoScale",
  )

  val profile = powerState.activeProfile
  val isMaxBoost = powerState.fan.supported && powerState.fan.isMaxBoost
  val accentColor = when {
    isMaxBoost -> AexDeckColors.AmberPending
    profile == PowerProfile.POWER_SAVER -> AexDeckColors.EmeraldConnected
    profile == PowerProfile.PERFORMANCE -> AexDeckColors.UbuntuCoral
    else -> AexDeckColors.AccentSky
  }
  val profileIcon = when (profile) {
    PowerProfile.POWER_SAVER -> Icons.Rounded.EnergySavingsLeaf
    PowerProfile.PERFORMANCE -> Icons.Rounded.Speed
    PowerProfile.BALANCED, null -> Icons.Rounded.Bolt
  }
  val shape = RoundedCornerShape(22.dp)

  Column(
    modifier = modifier
      .fillMaxWidth()
      .scale(scale)
      .aexDeckGlassSurface(
        shape = shape,
        accentTint = if (isMaxBoost) AexDeckColors.AmberPending else null,
        borderColor = if (isMaxBoost) AexDeckColors.AmberPending else null,
        surfaceAlpha = 0.70f,
      )
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
      )
      .padding(horizontal = 14.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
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
        Box(
          modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(accentColor.copy(alpha = 0.16f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = profileIcon,
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.size(16.dp),
          )
        }
        Text(
          text = "Power",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.TextPrimary,
          maxLines = 1,
        )
      }

      if (isMaxBoost) {
        Text(
          text = "Max",
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.AmberPending,
          modifier = Modifier
            .clip(CircleShape)
            .background(AexDeckColors.AmberPending.copy(alpha = 0.16f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        )
      }
    }

    Column(
      modifier = Modifier.weight(1f, fill = true),
      verticalArrangement = Arrangement.Center,
    ) {
      if (!powerState.synced && profile == null) {
        Text(
          text = "Syncing power...",
          style = MaterialTheme.typography.bodySmall,
          color = AexDeckColors.TextMuted,
        )
      } else {
        Text(
          text = profile?.label ?: "System Power",
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = AexDeckColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        val detailParts = buildList {
          if (powerState.fan.supported) {
            add(
              when (powerState.fan.mode) {
                FanMode.MAX -> "Fan Max"
                FanMode.AUTO -> "Fan Auto"
                FanMode.MANUAL -> "Fan Manual"
                FanMode.UNKNOWN -> "Fan"
              },
            )
          }
          powerState.resources?.takeIf { it.available }?.cpuPercent?.let { cpu ->
            add("CPU ${cpu.toInt()}%")
          }
        }
        if (detailParts.isNotEmpty()) {
          Text(
            text = detailParts.joinToString(" · "),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = UbuntuMonoFontFamily,
            color = AexDeckColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "Controls",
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

private const val MAX_INLINE_DISPLAY_ROWS = 3

@Composable
private fun DisplayBentoCard(
  displayState: DisplayState,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by animateFloatAsState(
    targetValue = if (isPressed) 0.97f else 1f,
    animationSpec = spring(),
    label = "displayBentoScale",
  )

  val isNightLightOn = displayState.nightLight.enabled || displayState.nightLight.active
  val accentColor = if (isNightLightOn) AexDeckColors.AmberPending else AexDeckColors.UbuntuCoral
  val shape = RoundedCornerShape(22.dp)
  val visibleDisplays = displayState.displays.take(MAX_INLINE_DISPLAY_ROWS)
  val remainingCount = (displayState.displays.size - visibleDisplays.size).coerceAtLeast(0)

  Column(
    modifier = modifier
      .fillMaxWidth()
      .scale(scale)
      .aexDeckGlassSurface(
        shape = shape,
        accentTint = if (isNightLightOn) AexDeckColors.AmberPending else null,
        borderColor = if (isNightLightOn) AexDeckColors.AmberPending else null,
        surfaceAlpha = 0.70f,
      )
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
      )
      .padding(horizontal = 14.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Header symmetrical with PeripheralBatteryCard
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
      ) {
        Box(
          modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(accentColor.copy(alpha = 0.16f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Brightness6,
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.size(16.dp),
          )
        }
        Text(
          text = "Display",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.TextPrimary,
          maxLines = 1,
        )
      }

      if (isNightLightOn) {
        Row(
          modifier = Modifier
            .clip(CircleShape)
            .background(AexDeckColors.AmberPending.copy(alpha = 0.16f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.NightsStay,
            contentDescription = "Night Light active",
            tint = AexDeckColors.AmberPending,
            modifier = Modifier.size(10.dp),
          )
          Text(
            text = "Night",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = AexDeckColors.AmberPending,
          )
        }
      }
    }

    // Body symmetrical with PeripheralBatteryCard
    Column(
      modifier = Modifier.weight(1f, fill = true),
      verticalArrangement = if (visibleDisplays.size >= 2) {
        Arrangement.spacedBy(9.dp)
      } else {
        Arrangement.Center
      },
    ) {
      when {
        !displayState.synced && displayState.displays.isEmpty() -> {
          Text(
            text = "Syncing displays...",
            style = MaterialTheme.typography.bodySmall,
            color = AexDeckColors.TextMuted,
          )
        }

        visibleDisplays.size >= 2 -> {
          visibleDisplays.forEach { display ->
            CompactDisplayRow(
              display = display,
              accentColor = accentColor,
            )
          }
        }

        visibleDisplays.size == 1 -> {
          SingleDisplaySummaryBody(
            display = visibleDisplays.first(),
            displayState = displayState,
            accentColor = accentColor,
            isNightLightOn = isNightLightOn,
          )
        }

        displayState.nightLight.supported -> {
          Text(
            text = if (isNightLightOn) "${displayState.nightLight.temperature}K" else "Off",
            style = MaterialTheme.typography.titleLarge.copy(
              fontFamily = UbuntuMonoFontFamily,
              fontWeight = FontWeight.Bold,
            ),
            color = if (isNightLightOn) AexDeckColors.AmberPending else AexDeckColors.TextPrimary,
          )
          Text(
            text = "Night Light",
            style = MaterialTheme.typography.labelSmall,
            color = AexDeckColors.TextSecondary,
          )
        }

        else -> {
          Text(
            text = "Unavailable",
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = AexDeckColors.TextSecondary,
          )
          Text(
            text = "Tap for display settings",
            style = MaterialTheme.typography.labelSmall,
            color = AexDeckColors.TextMuted,
          )
        }
      }
    }

    // Footer symmetrical with PeripheralBatteryCard
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      val footerText = when {
        remainingCount > 0 -> "+$remainingCount more"
        isNightLightOn && displayState.nightLight.temperature > 0 -> "Night · ${displayState.nightLight.temperature}K"
        visibleDisplays.size >= 2 && displayState.controllableDisplays.isNotEmpty() ->
          "Avg ${displayState.masterBrightness}% · Controls"
        else -> "Controls"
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
        contentDescription = "Open Display Controls",
        tint = AexDeckColors.TextMuted,
        modifier = Modifier.size(14.dp),
      )
    }
  }
}

@Composable
private fun CompactDisplayRow(
  display: DisplayInfo,
  accentColor: Color,
) {
  val label = if (display.isBuiltin) {
    "Laptop"
  } else {
    display.name.ifBlank { display.connector.ifBlank { "External" } }
  }
  val brightness = display.brightness.coerceIn(0, 100)
  val rowAccent = if (display.available) accentColor else AexDeckColors.TextMuted

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 2.dp),
    verticalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(
        imageVector = if (display.isBuiltin) Icons.Rounded.Laptop else Icons.Rounded.Monitor,
        contentDescription = null,
        tint = rowAccent,
        modifier = Modifier.size(15.dp),
      )
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = AexDeckColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Text(
        text = if (display.available) "$brightness%" else "--",
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        fontFamily = UbuntuMonoFontFamily,
        color = if (display.available) AexDeckColors.TextPrimary else AexDeckColors.TextMuted,
        maxLines = 1,
      )
    }

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(4.dp)
        .clip(CircleShape)
        .background(AexDeckColors.SlateBg.copy(alpha = 0.85f)),
    ) {
      if (display.available) {
        Box(
          modifier = Modifier
            .fillMaxWidth(fraction = (brightness / 100f).coerceAtLeast(0.04f))
            .fillMaxHeight()
            .clip(CircleShape)
            .background(accentColor),
        )
      }
    }
  }
}

@Composable
private fun SingleDisplaySummaryBody(
  display: DisplayInfo,
  displayState: DisplayState,
  accentColor: Color,
  isNightLightOn: Boolean,
) {
  val brightness = display.brightness.coerceIn(0, 100)
  val name = if (display.isBuiltin) "Laptop display" else display.name.ifBlank { "External display" }

  Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.Bottom,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = if (display.available) "$brightness%" else "--",
        style = MaterialTheme.typography.headlineSmall.copy(
          fontFamily = UbuntuMonoFontFamily,
          fontWeight = FontWeight.Bold,
        ),
        color = if (display.available) AexDeckColors.TextPrimary else AexDeckColors.TextMuted,
        maxLines = 1,
      )
      Icon(
        imageVector = if (display.isBuiltin) Icons.Rounded.Laptop else Icons.Rounded.Monitor,
        contentDescription = null,
        tint = accentColor.copy(alpha = 0.85f),
        modifier = Modifier.size(16.dp),
      )
    }

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(4.dp)
        .clip(CircleShape)
        .background(AexDeckColors.SlateBg.copy(alpha = 0.85f)),
    ) {
      if (display.available) {
        Box(
          modifier = Modifier
            .fillMaxWidth(fraction = (brightness / 100f).coerceAtLeast(0.04f))
            .fillMaxHeight()
            .clip(CircleShape)
            .background(accentColor),
        )
      }
    }

    Text(
      text = name,
      style = MaterialTheme.typography.labelMedium,
      color = AexDeckColors.TextSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )

    if (displayState.nightLight.supported) {
      Text(
        text = if (isNightLightOn) {
          "Night Light · ${displayState.nightLight.temperature}K"
        } else {
          "Night Light off"
        },
        style = MaterialTheme.typography.labelSmall,
        color = if (isNightLightOn) AexDeckColors.AmberPending else AexDeckColors.TextMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun QuickActionsStrip(
  state: DashboardUiState,
  onLockScreen: () -> Unit,
  onToggleMicMute: () -> Unit,
  onOpenAudioStudio: () -> Unit,
  onToggleFanMode: () -> Unit,
  onCyclePowerProfile: () -> Unit,
  onToggleNightLight: () -> Unit,
  onOpenDisplay: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val haptics = LocalHapticFeedback.current
  val audioState = state.audioState
  val powerState = state.powerState
  val displayState = state.displayState

  Row(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    // Slot 1: Lock Screen (instant 1x tap)
    QuickActionStripTile(
      icon = Icons.Rounded.Lock,
      label = "Lock",
      status = if (state.isLockScreenExecuting) "Locking" else "Screen",
      iconTint = AexDeckColors.UbuntuCoral,
      iconBgColor = AexDeckColors.UbuntuOrange.copy(alpha = 0.16f),
      statusColor = AexDeckColors.TextSecondary,
      isLoading = state.isLockScreenExecuting,
      onClick = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        onLockScreen()
      },
      modifier = Modifier.weight(1f),
    )

    // Slot 2: Mic (fallback -> Audio Studio)
    val hasMic = audioState.synced && audioState.micAvailable
    if (hasMic) {
      val micMuted = audioState.micMuted || audioState.micVolume == 0
      val micAccent = when {
        micMuted -> AexDeckColors.RoseError
        audioState.micInUse -> AexDeckColors.EmeraldConnected
        else -> AexDeckColors.TextPrimary
      }
      val micBg = when {
        micMuted -> AexDeckColors.RoseError.copy(alpha = 0.16f)
        audioState.micInUse -> AexDeckColors.EmeraldConnected.copy(alpha = 0.16f)
        else -> AexDeckColors.SlateBg.copy(alpha = 0.72f)
      }
      val micStatus = when {
        micMuted -> "Muted"
        audioState.micInUse -> "Live"
        else -> "Ready"
      }
      QuickActionStripTile(
        icon = if (micMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
        label = "Mic",
        status = micStatus,
        iconTint = micAccent,
        iconBgColor = micBg,
        statusColor = if (micMuted || audioState.micInUse) micAccent else AexDeckColors.TextSecondary,
        accentTint = when {
          micMuted -> AexDeckColors.RoseError
          audioState.micInUse -> AexDeckColors.EmeraldConnected
          else -> null
        },
        borderColor = when {
          micMuted -> AexDeckColors.RoseError
          audioState.micInUse -> AexDeckColors.EmeraldConnected
          else -> null
        },
        badgeDotColor = if (audioState.micInUse) {
          if (micMuted) AexDeckColors.AmberPending else AexDeckColors.EmeraldConnected
        } else {
          null
        },
        onClick = {
          haptics.performHapticFeedback(HapticFeedbackType.LongPress)
          onToggleMicMute()
        },
        modifier = Modifier.weight(1f),
      )
    } else {
      QuickActionStripTile(
        icon = Icons.Rounded.Tune,
        label = "Audio",
        status = "Studio",
        iconTint = AexDeckColors.TextPrimary,
        iconBgColor = AexDeckColors.SlateBg.copy(alpha = 0.72f),
        statusColor = AexDeckColors.TextSecondary,
        onClick = onOpenAudioStudio,
        modifier = Modifier.weight(1f),
      )
    }

    // Slot 3: Fan (fallback -> Power Profile direct cycle), gated by power extension
    if (state.powerEnabled) {
      if (powerState.fan.supported) {
        val fan = powerState.fan
        val isMax = fan.isMaxBoost
        val fanAccent = when {
          isMax -> AexDeckColors.AmberPending
          fan.setupRequired -> AexDeckColors.TextSecondary
          else -> AexDeckColors.AccentSky
        }
        val fanStatus = when {
          fan.setupRequired -> "Setup"
          isMax -> "Max"
          fan.mode == FanMode.AUTO -> "Auto"
          fan.mode == FanMode.MANUAL -> "Manual"
          else -> "--"
        }
        QuickActionStripTile(
          icon = Icons.Rounded.Air,
          label = "Fan",
          status = fanStatus,
          iconTint = fanAccent,
          iconBgColor = if (isMax) AexDeckColors.AmberPending.copy(alpha = 0.18f) else AexDeckColors.SlateBg.copy(alpha = 0.72f),
          statusColor = if (isMax || !fan.setupRequired) fanAccent else AexDeckColors.AmberPending,
          accentTint = if (isMax) AexDeckColors.AmberPending else null,
          borderColor = if (isMax) AexDeckColors.AmberPending else null,
          badgeDotColor = if (fan.setupRequired) AexDeckColors.AmberPending else null,
          isLoading = state.isTogglingFan,
          onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onToggleFanMode()
          },
          modifier = Modifier.weight(1f),
        )
      } else {
        val profile = powerState.activeProfile
        val profileIcon = when (profile) {
          PowerProfile.POWER_SAVER -> Icons.Rounded.EnergySavingsLeaf
          PowerProfile.PERFORMANCE -> Icons.Rounded.Speed
          PowerProfile.BALANCED, null -> Icons.Rounded.Bolt
        }
        val profileAccent = when (profile) {
          PowerProfile.POWER_SAVER -> AexDeckColors.EmeraldConnected
          PowerProfile.PERFORMANCE -> AexDeckColors.UbuntuCoral
          PowerProfile.BALANCED -> AexDeckColors.AccentSky
          null -> AexDeckColors.TextPrimary
        }
        QuickActionStripTile(
          icon = profileIcon,
          label = "Power",
          status = profile?.shortLabel ?: "Profile",
          iconTint = profileAccent,
          iconBgColor = profileAccent.copy(alpha = 0.16f),
          statusColor = if (profile != null) profileAccent else AexDeckColors.TextSecondary,
          accentTint = if (profile == PowerProfile.PERFORMANCE) AexDeckColors.UbuntuCoral else null,
          borderColor = if (profile == PowerProfile.PERFORMANCE) AexDeckColors.UbuntuCoral else null,
          isLoading = state.isCyclingPowerProfile,
          onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onCyclePowerProfile()
          },
          modifier = Modifier.weight(1f),
        )
      }
    }

    // Slot 4: Night Light (fallback -> Display screen), gated by display extension
    if (state.displayEnabled) {
      if (displayState.nightLight.supported) {
        val isNightOn = displayState.nightLight.enabled || displayState.nightLight.active
        val nightAccent = if (isNightOn) AexDeckColors.AmberPending else AexDeckColors.TextPrimary
        QuickActionStripTile(
          icon = Icons.Rounded.NightsStay,
          label = "Night",
          status = if (isNightOn) "On" else "Off",
          iconTint = nightAccent,
          iconBgColor = if (isNightOn) AexDeckColors.AmberPending.copy(alpha = 0.18f) else AexDeckColors.SlateBg.copy(alpha = 0.72f),
          statusColor = if (isNightOn) AexDeckColors.AmberPending else AexDeckColors.TextMuted,
          accentTint = if (isNightOn) AexDeckColors.AmberPending else null,
          borderColor = if (isNightOn) AexDeckColors.AmberPending else null,
          isLoading = state.isTogglingNightLight,
          onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onToggleNightLight()
          },
          modifier = Modifier.weight(1f),
        )
      } else {
        val brightnessText = if (displayState.controllableDisplays.isNotEmpty()) {
          "${displayState.masterBrightness}%"
        } else {
          "Open"
        }
        QuickActionStripTile(
          icon = Icons.Rounded.Brightness6,
          label = "Display",
          status = brightnessText,
          iconTint = AexDeckColors.UbuntuCoral,
          iconBgColor = AexDeckColors.UbuntuOrange.copy(alpha = 0.16f),
          statusColor = AexDeckColors.TextSecondary,
          onClick = onOpenDisplay,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

@Composable
private fun QuickActionStripTile(
  icon: ImageVector,
  label: String,
  status: String,
  iconTint: Color,
  iconBgColor: Color,
  statusColor: Color,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  accentTint: Color? = null,
  borderColor: Color? = null,
  isLoading: Boolean = false,
  badgeDotColor: Color? = null,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by animateFloatAsState(
    targetValue = if (isPressed) 0.94f else 1f,
    animationSpec = spring(),
    label = "quickActionStripScale",
  )
  val shape = RoundedCornerShape(18.dp)

  Box(
    modifier = modifier
      .height(92.dp)
      .scale(scale)
      .aexDeckGlassSurface(
        shape = shape,
        accentTint = accentTint,
        borderColor = borderColor,
        surfaceAlpha = 0.68f,
      )
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
      )
      .padding(horizontal = 6.dp, vertical = 10.dp),
  ) {
    if (badgeDotColor != null) {
      Box(
        modifier = Modifier
          .align(Alignment.TopEnd)
          .size(7.dp)
          .clip(CircleShape)
          .background(badgeDotColor),
      )
    }

    Column(
      modifier = Modifier.fillMaxSize(),
      verticalArrangement = Arrangement.SpaceBetween,
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Box(
        modifier = Modifier
          .size(32.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(iconBgColor),
        contentAlignment = Alignment.Center,
      ) {
        if (isLoading) {
          CircularProgressIndicator(
            modifier = Modifier.size(15.dp),
            color = AexDeckColors.UbuntuCoral,
            strokeWidth = 2.dp,
          )
        } else {
          Icon(
            imageVector = icon,
            contentDescription = label,
            tint = iconTint,
            modifier = Modifier.size(17.dp),
          )
        }
      }

      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(1.dp),
      ) {
        Text(
          text = label,
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = status,
          style = MaterialTheme.typography.labelSmall,
          color = statusColor,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
private fun PinnedAppsHeader(
  pinnedCount: Int,
  hasExtensionTiles: Boolean,
  isEditMode: Boolean,
  showAddTileButton: Boolean,
  showWebLinksButton: Boolean = true,
  onAddExtensionTile: () -> Unit,
  onToggleEditMode: () -> Unit,
  onOpenWebLinks: () -> Unit,
  onOpenAllApps: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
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
          text = if (hasExtensionTiles) "DECK" else "PINNED APPS",
          style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.7.sp,
          ),
          color = AexDeckColors.TextMuted,
          maxLines = 1,
        )
        if (pinnedCount > 0) {
          Text(
            text = "$pinnedCount",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = UbuntuMonoFontFamily,
            color = AexDeckColors.TextSecondary,
            modifier = Modifier
              .clip(CircleShape)
              .background(AexDeckColors.SlateSurface)
              .padding(horizontal = 6.dp, vertical = 1.dp),
          )
        }
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (showAddTileButton) {
          Row(
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .background(AexDeckColors.AccentBlue.copy(alpha = 0.16f))
              .border(1.dp, AexDeckColors.AccentSky.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
              .clickable(onClick = onAddExtensionTile)
              .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.Add,
              contentDescription = "Add extension tile",
              tint = AexDeckColors.AccentSky,
              modifier = Modifier.size(13.dp),
            )
            Text(
              text = "Add",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
              color = AexDeckColors.AccentSky,
            )
          }
        }

        if (pinnedCount > 0) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .background(
                if (isEditMode) AexDeckColors.UbuntuOrange.copy(alpha = 0.2f) else AexDeckColors.SlateSurface,
              )
              .border(
                width = 1.dp,
                color = if (isEditMode) AexDeckColors.UbuntuOrange.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.06f),
                shape = RoundedCornerShape(10.dp),
              )
              .clickable(onClick = onToggleEditMode)
              .padding(horizontal = 9.dp, vertical = 5.dp),
          ) {
            Text(
              text = if (isEditMode) "Done" else "Edit",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
              color = if (isEditMode) AexDeckColors.UbuntuCoral else AexDeckColors.TextSecondary,
            )
          }
        }

        if (showWebLinksButton) {
          Row(
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .background(AexDeckColors.SlateSurface)
              .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(10.dp))
              .clickable(onClick = onOpenWebLinks)
              .padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.Language,
              contentDescription = null,
              tint = AexDeckColors.UbuntuCoral,
              modifier = Modifier.size(14.dp),
            )
            Text(
              text = "Web",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
              color = AexDeckColors.TextPrimary,
            )
          }
        }

        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(AexDeckColors.SlateSurface)
            .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(10.dp))
            .clickable(onClick = onOpenAllApps)
            .padding(horizontal = 9.dp, vertical = 5.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.Apps,
            contentDescription = null,
            tint = AexDeckColors.UbuntuCoral,
            modifier = Modifier.size(14.dp),
          )
          Text(
            text = if (showAddTileButton) "Apps" else "All Apps",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = AexDeckColors.TextPrimary,
          )
        }
      }
    }

    if (isEditMode) {
      Text(
        text = if (hasExtensionTiles) {
          "Tap × to unpin, or tap a configured tile to edit params"
        } else {
          "Tap an app to unpin"
        },
        style = MaterialTheme.typography.labelSmall,
        color = AexDeckColors.UbuntuCoral,
      )
    }
  }
}

@Composable
private fun PinnedAppsEmptyCard(
  onOpenAllApps: () -> Unit,
) {
  val shape = RoundedCornerShape(20.dp)
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(shape)
      .background(AexDeckColors.SlateSurface)
      .border(1.dp, Color.White.copy(alpha = 0.06f), shape)
      .clickable(onClick = onOpenAllApps)
      .padding(horizontal = 14.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(
      modifier = Modifier
        .size(40.dp)
        .clip(RoundedCornerShape(13.dp))
        .background(AexDeckColors.UbuntuOrange.copy(alpha = 0.16f)),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Rounded.Apps,
        contentDescription = null,
        tint = AexDeckColors.UbuntuCoral,
        modifier = Modifier.size(20.dp),
      )
    }
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = "No pinned apps yet",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        color = AexDeckColors.TextPrimary,
      )
      Text(
        text = "Open All Apps to pin your favorite Ubuntu launchers",
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Icon(
      imageVector = Icons.Rounded.ChevronRight,
      contentDescription = "Open All Apps",
      tint = AexDeckColors.TextMuted,
      modifier = Modifier.size(18.dp),
    )
  }
}

@Composable
private fun CompactPinnedAppTile(
  tile: MacroTile,
  appIconBytes: ByteArray?,
  isExecuting: Boolean,
  isDragging: Boolean,
  isEditMode: Boolean,
  isExtensionActive: Boolean = false,
  liveBadgeText: String? = null,
  canConfigureInEdit: Boolean = false,
  runningWindowCount: Int = 0,
  isAnyWindowFocused: Boolean = false,
  onUnpinClick: () -> Unit,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by animateFloatAsState(
    targetValue = when {
      isDragging -> 1.05f
      isPressed -> 0.94f
      else -> 1f
    },
    animationSpec = spring(),
    label = "pinnedAppTileScale",
  )

  val extAccent = remember(tile.accentKey) { extensionAccentColor(tile.accentKey) }
  val shape = RoundedCornerShape(18.dp)
  val borderColor = when {
    isEditMode && canConfigureInEdit -> AexDeckColors.AccentSky.copy(alpha = 0.65f)
    isEditMode -> AexDeckColors.RoseError.copy(alpha = 0.55f)
    isDragging -> AexDeckColors.UbuntuCoral
    tile.isPinnedExtension && isExtensionActive -> extAccent.copy(alpha = 0.72f)
    else -> Color.White.copy(alpha = 0.06f)
  }
  val hasLiveBadge = tile.isPinnedExtension && !liveBadgeText.isNullOrBlank()
  val useCustomExtIcon = tile.isPinnedExtension &&
    tile.iconId.startsWith("ext-") &&
    (tile.iconKey.isBlank() || tile.iconKey == "extension")
  val resolvedIcon = if (tile.isPinnedExtension) {
    extensionIconFor(tile.iconKey)
  } else {
    macroIconFor(tile.iconKey)
  }

  Box(
    modifier = modifier
      .fillMaxWidth()
      .height(98.dp)
      .scale(scale)
      .clip(shape)
      .background(AexDeckColors.SlateSurface)
      .then(
        if (tile.isPinnedExtension && isExtensionActive && !isEditMode) {
          Modifier.background(extAccent.copy(alpha = 0.14f))
        } else {
          Modifier
        },
      )
      .border(
        width = if (isDragging || isEditMode || (tile.isPinnedExtension && isExtensionActive)) 1.4.dp else 1.dp,
        color = borderColor,
        shape = shape,
      )
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
      )
      .padding(horizontal = 8.dp, vertical = if (hasLiveBadge) 8.dp else 11.dp),
  ) {
    Column(
      modifier = Modifier.fillMaxSize(),
      verticalArrangement = Arrangement.spacedBy(if (hasLiveBadge) 4.dp else 8.dp, Alignment.CenterVertically),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      NativeAppIconBox(
        iconId = if (tile.isPinnedExtension) {
          if (useCustomExtIcon) tile.iconId else ""
        } else {
          tile.iconId
        },
        iconBytes = if (tile.isPinnedExtension) {
          if (useCustomExtIcon) appIconBytes else null
        } else {
          appIconBytes
        },
        fallbackIcon = resolvedIcon,
        contentDescription = tile.title,
        isLoading = isExecuting,
        containerSize = if (hasLiveBadge) 38.dp else 44.dp,
        fallbackTint = if (tile.isPinnedExtension) extAccent else AexDeckColors.UbuntuCoral,
        fallbackContainerColor = if (tile.isPinnedExtension) {
          extAccent.copy(alpha = if (isExtensionActive) 0.26f else 0.16f)
        } else {
          AexDeckColors.UbuntuOrange.copy(alpha = 0.18f)
        },
      )

      Text(
        text = tile.title,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
        color = AexDeckColors.TextPrimary,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(),
      )

      if (hasLiveBadge) {
        Text(
          text = liveBadgeText.orEmpty(),
          style = MaterialTheme.typography.labelSmall,
          fontFamily = UbuntuMonoFontFamily,
          color = if (isExtensionActive) extAccent else AexDeckColors.TextSecondary,
          textAlign = TextAlign.Center,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }

    if (isEditMode) {
      if (canConfigureInEdit) {
        Box(
          modifier = Modifier
            .align(Alignment.TopStart)
            .size(20.dp)
            .clip(CircleShape)
            .background(AexDeckColors.AccentBlue.copy(alpha = 0.24f))
            .border(1.dp, AexDeckColors.AccentSky.copy(alpha = 0.65f), CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Edit,
            contentDescription = "Configure ${tile.title}",
            tint = AexDeckColors.AccentSky,
            modifier = Modifier.size(11.dp),
          )
        }
      }

      Box(
        modifier = Modifier
          .align(Alignment.TopEnd)
          .size(20.dp)
          .clip(CircleShape)
          .background(AexDeckColors.RoseError.copy(alpha = 0.22f))
          .border(1.dp, AexDeckColors.RoseError.copy(alpha = 0.65f), CircleShape)
          .clickable(onClick = onUnpinClick),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.Close,
          contentDescription = "Unpin ${tile.title}",
          tint = AexDeckColors.RoseError,
          modifier = Modifier.size(12.dp),
        )
      }
    }

    if (!isEditMode && runningWindowCount > 0) {
      PinnedAppRunningIndicator(
        runningCount = runningWindowCount,
        isAnyFocused = isAnyWindowFocused,
        modifier = Modifier.align(Alignment.BottomCenter),
      )
    }
  }
}

private fun macroIconFor(iconKey: String): ImageVector = when (iconKey) {
  "lock" -> Icons.Rounded.Lock
  "media" -> Icons.Rounded.MusicNote
  "display" -> Icons.Rounded.DisplaySettings
  "apps", "app_utilities" -> Icons.Rounded.Apps
  "app_dev" -> Icons.Rounded.Code
  "app_internet" -> Icons.Rounded.Language
  "app_system" -> Icons.Rounded.Settings
  else -> Icons.Rounded.Add
}
