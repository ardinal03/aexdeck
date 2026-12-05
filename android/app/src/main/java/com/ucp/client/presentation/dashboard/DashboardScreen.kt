package com.ucp.client.presentation.dashboard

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
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DisplaySettings
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NetworkPing
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.ucp.client.domain.model.AudioState
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DisplayState
import com.ucp.client.domain.model.MacroTile
import com.ucp.client.domain.model.PowerState
import com.ucp.client.presentation.apps.NativeAppIconBox
import com.ucp.client.presentation.common.AboutDiagnosticsSheet
import com.ucp.client.presentation.common.DiagnosticSnapshot
import com.ucp.client.presentation.common.UcpFloatingBannerHost
import com.ucp.client.presentation.common.UcpScrollbarOverlay
import com.ucp.client.presentation.common.ucpAmbientBackdrop
import com.ucp.client.presentation.common.ucpGlassSurface
import com.ucp.client.presentation.theme.UbuntuMonoFontFamily
import com.ucp.client.presentation.theme.UcpColors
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
  onManualDisconnect: () -> Unit,
  viewModel: DashboardViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val connected = state.connectionState as? ConnectionState.Connected
  var showDiagnosticsSheet by remember { mutableStateOf(false) }

  val pinnedApps = remember(state.macroTiles) { state.pinnedApps }

  val handlePinnedAppClick: (MacroTile) -> Unit = { tile ->
    if (state.isEditDeckMode) {
      viewModel.unpinTile(tile)
    } else {
      viewModel.executeTile(tile)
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

  val handleDisconnect: () -> Unit = {
    onManualDisconnect()
    viewModel.disconnect()
  }

  val handleFanQuickClick: () -> Unit = {
    if (state.powerState.fan.setupRequired) {
      navigateToPower(null)
    } else {
      viewModel.toggleFanMode()
    }
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .ucpAmbientBackdrop(),
  ) {
    Scaffold(
      containerColor = Color.Transparent,
      topBar = {
      DashboardUnifiedTopBar(
        hostName = connected?.host?.name ?: "Ubuntu",
        hostSubtitle = connected?.let { "${it.host.address} · ${it.host.source.uppercase()}" } ?: "Local session",
        lastPingMs = state.lastPingMs,
        onOpenPairingManage = {
          viewModel.exitEditDeckMode()
          onOpenPairingManage()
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
          pinnedApps = pinnedApps,
          onOpenPower = navigateToPower,
          onRefreshBattery = viewModel::refreshBattery,
          onOpenDisplay = navigateToDisplay,
          onLockScreen = viewModel::lockScreen,
          onToggleMicMute = viewModel::toggleMicMute,
          onToggleFanMode = handleFanQuickClick,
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
          onToggleEditDeckMode = viewModel::toggleEditDeckMode,
          onPinnedAppClick = handlePinnedAppClick,
          onReorderPinnedApps = viewModel::reorderPinnedApps,
        )
      } else {
        PortraitDashboardContent(
          state = state,
          pinnedApps = pinnedApps,
          pinnedColumns = portraitPinnedColumns,
          onOpenPower = navigateToPower,
          onRefreshBattery = viewModel::refreshBattery,
          onOpenDisplay = navigateToDisplay,
          onLockScreen = viewModel::lockScreen,
          onToggleMicMute = viewModel::toggleMicMute,
          onToggleFanMode = handleFanQuickClick,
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
          onToggleEditDeckMode = viewModel::toggleEditDeckMode,
          onPinnedAppClick = handlePinnedAppClick,
          onReorderPinnedApps = viewModel::reorderPinnedApps,
        )
      }

      UcpFloatingBannerHost(
        banner = state.banner,
        onDismiss = viewModel::dismissBanner,
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .padding(start = 18.dp, end = 18.dp, bottom = 14.dp),
      )
    }
  }

    if (showDiagnosticsSheet) {
      AboutDiagnosticsSheet(
        snapshot = DiagnosticSnapshot(
          connectionState = state.connectionState,
          isLocalNetworkAvailable = state.isLocalNetworkAvailable,
          lastPingMs = state.lastPingMs,
        ),
        onDismiss = { showDiagnosticsSheet = false },
      )
    }
  }
}

@Composable
private fun DashboardUnifiedTopBar(
  hostName: String,
  hostSubtitle: String,
  lastPingMs: Long?,
  onOpenPairingManage: () -> Unit,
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
            .background(UcpColors.EmeraldConnected),
        )
        Text(
          text = hostName,
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = UcpColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        Icon(
          imageVector = Icons.Rounded.ChevronRight,
          contentDescription = "Manage connection",
          tint = UcpColors.TextMuted,
          modifier = Modifier.size(16.dp),
        )
      }

      Text(
        text = if (lastPingMs != null) "$hostSubtitle · ${lastPingMs} ms" else hostSubtitle,
        style = MaterialTheme.typography.labelSmall,
        fontFamily = UbuntuMonoFontFamily,
        color = UcpColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    // Compact Ping Pill
    Row(
      modifier = Modifier
        .clip(RoundedCornerShape(12.dp))
        .background(UcpColors.SlateSurface)
        .border(
          width = 1.dp,
          color = if (lastPingMs != null) {
            UcpColors.EmeraldConnected.copy(alpha = 0.4f)
          } else {
            Color.White.copy(alpha = 0.07f)
          },
          shape = RoundedCornerShape(12.dp),
        )
        .clickable(onClick = onPing)
        .padding(horizontal = 10.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Icon(
        imageVector = Icons.Rounded.NetworkPing,
        contentDescription = "Ping host",
        tint = if (lastPingMs != null) UcpColors.EmeraldConnected else UcpColors.TextSecondary,
        modifier = Modifier.size(15.dp),
      )
      Text(
        text = lastPingMs?.let { "${it}ms" } ?: "Ping",
        style = MaterialTheme.typography.labelMedium,
        fontFamily = if (lastPingMs != null) UbuntuMonoFontFamily else MaterialTheme.typography.labelMedium.fontFamily,
        color = if (lastPingMs != null) UcpColors.EmeraldConnected else UcpColors.TextPrimary,
      )
    }

    // Compact Diagnostics Info Squircle
    Box(
      modifier = Modifier
        .size(36.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(UcpColors.SlateSurface)
        .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(12.dp))
        .clickable(onClick = onOpenDiagnostics),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Rounded.Info,
        contentDescription = "About and diagnostics",
        tint = UcpColors.TextSecondary,
        modifier = Modifier.size(17.dp),
      )
    }

    // Compact Disconnect Squircle
    Box(
      modifier = Modifier
        .size(36.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(UcpColors.RoseError.copy(alpha = 0.14f))
        .border(1.dp, UcpColors.RoseError.copy(alpha = 0.32f), RoundedCornerShape(12.dp))
        .clickable(onClick = onDisconnect),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Rounded.PowerSettingsNew,
        contentDescription = "Disconnect",
        tint = UcpColors.RoseError,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}

@Composable
private fun PortraitDashboardContent(
  state: DashboardUiState,
  pinnedApps: List<MacroTile>,
  pinnedColumns: Int,
  onOpenPower: (String?) -> Unit,
  onRefreshBattery: () -> Unit,
  onOpenDisplay: () -> Unit,
  onLockScreen: () -> Unit,
  onToggleMicMute: () -> Unit,
  onToggleFanMode: () -> Unit,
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
  onToggleEditDeckMode: () -> Unit,
  onPinnedAppClick: (MacroTile) -> Unit,
  onReorderPinnedApps: (Int, Int) -> Unit,
) {
  val headerItemCount = 4
  val haptics = LocalHapticFeedback.current
  val lazyGridState = rememberLazyGridState()
  val reorderableState = rememberReorderableLazyGridState(lazyGridState) { from, to ->
    val fromPinnedIdx = from.index - headerItemCount
    val toPinnedIdx = to.index - headerItemCount
    if (fromPinnedIdx in pinnedApps.indices && toPinnedIdx in pinnedApps.indices) {
      onReorderPinnedApps(fromPinnedIdx, toPinnedIdx)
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
      // 1. Volume & Audio Card (always pinned at #1 for muscle memory)
      item(key = "dashboard-volume", span = { GridItemSpan(maxLineSpan) }) {
        VolumeControlCard(
          volumeState = state.volumeState,
          audioState = state.audioState,
          isDraggingVolume = state.isDraggingVolume,
          onSliderChange = onVolumeSliderChange,
          onSliderChangeFinished = onVolumeSliderChangeFinished,
          onToggleMute = onToggleVolumeMute,
          onToggleMicMute = onToggleMicMute,
          onOpenAudioStudio = onOpenAudioStudio,
          onRetryUnavailable = onRetryVolumeUnavailable,
        )
      }

      // 2. 2-Column Staggered Bento (Power left | Display + Lock/Mic/Fan right)
      item(key = "dashboard-bento", span = { GridItemSpan(maxLineSpan) }) {
        SystemBentoBlock(
          state = state,
          onOpenPower = onOpenPower,
          onRefreshBattery = onRefreshBattery,
          onOpenDisplay = onOpenDisplay,
          onLockScreen = onLockScreen,
          onToggleMicMute = onToggleMicMute,
          onToggleFanMode = onToggleFanMode,
          onOpenAudioStudio = onOpenAudioStudio,
        )
      }

      // 3. Adaptive Media Card (ambient card when playing, slim 1-line bar when idle)
      item(key = "dashboard-media", span = { GridItemSpan(maxLineSpan) }) {
        MediaControlCard(
          mediaState = state.mediaState,
          artworkBytes = state.mediaArtworkBytes,
          artworkBytesId = state.mediaArtworkBytesId,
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

      // 4. Pinned Apps Header
      item(key = "dashboard-pinned-header", span = { GridItemSpan(maxLineSpan) }) {
        PinnedAppsHeader(
          pinnedCount = pinnedApps.size,
          isEditMode = state.isEditDeckMode,
          onToggleEditMode = onToggleEditDeckMode,
          onOpenWebLinks = onOpenWebLinks,
          onOpenAllApps = onOpenApps,
          modifier = Modifier.padding(top = 4.dp),
        )
      }

      // 5. Pinned Apps 3-Column Grid (or sleek empty prompt)
      if (pinnedApps.isEmpty()) {
        item(key = "dashboard-pinned-empty", span = { GridItemSpan(maxLineSpan) }) {
          PinnedAppsEmptyCard(onOpenAllApps = onOpenApps)
        }
      } else {
        items(pinnedApps, key = { it.id }) { tile ->
          ReorderableItem(reorderableState, key = tile.id) { isDragging ->
            CompactPinnedAppTile(
              tile = tile,
              appIconBytes = state.appIconBytesById[tile.iconId],
              isExecuting = state.executingTileId == tile.id,
              isDragging = isDragging,
              isEditMode = state.isEditDeckMode,
              onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onPinnedAppClick(tile)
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

    UcpScrollbarOverlay(
      gridState = lazyGridState,
      modifier = Modifier.align(Alignment.CenterEnd),
    )
  }
}

@Composable
private fun LandscapeDashboardContent(
  state: DashboardUiState,
  pinnedApps: List<MacroTile>,
  onOpenPower: (String?) -> Unit,
  onRefreshBattery: () -> Unit,
  onOpenDisplay: () -> Unit,
  onLockScreen: () -> Unit,
  onToggleMicMute: () -> Unit,
  onToggleFanMode: () -> Unit,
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
  onToggleEditDeckMode: () -> Unit,
  onPinnedAppClick: (MacroTile) -> Unit,
  onReorderPinnedApps: (Int, Int) -> Unit,
) {
  val leftScrollState = rememberScrollState()
  val haptics = LocalHapticFeedback.current
  val rightGridState = rememberLazyGridState()
  val reorderableState = rememberReorderableLazyGridState(rightGridState) { from, to ->
    if (from.index in pinnedApps.indices && to.index in pinnedApps.indices) {
      onReorderPinnedApps(from.index, to.index)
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
          onToggleMicMute = onToggleMicMute,
          onOpenAudioStudio = onOpenAudioStudio,
          onRetryUnavailable = onRetryVolumeUnavailable,
        )
        SystemBentoBlock(
          state = state,
          onOpenPower = onOpenPower,
          onRefreshBattery = onRefreshBattery,
          onOpenDisplay = onOpenDisplay,
          onLockScreen = onLockScreen,
          onToggleMicMute = onToggleMicMute,
          onToggleFanMode = onToggleFanMode,
          onOpenAudioStudio = onOpenAudioStudio,
        )
        MediaControlCard(
          mediaState = state.mediaState,
          artworkBytes = state.mediaArtworkBytes,
          artworkBytesId = state.mediaArtworkBytesId,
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

      UcpScrollbarOverlay(
        scrollState = leftScrollState,
        modifier = Modifier.align(Alignment.CenterEnd),
      )
    }

    // Right Pane: 4-Column Pinned Apps Deck
    Column(
      modifier = Modifier
        .weight(1.25f)
        .fillMaxHeight(),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      PinnedAppsHeader(
        pinnedCount = pinnedApps.size,
        isEditMode = state.isEditDeckMode,
        onToggleEditMode = onToggleEditDeckMode,
        onOpenWebLinks = onOpenWebLinks,
        onOpenAllApps = onOpenApps,
        modifier = Modifier.padding(start = 6.dp, end = 18.dp, top = 4.dp),
      )

      Box(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth(),
      ) {
        if (pinnedApps.isEmpty()) {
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
            items(pinnedApps, key = { it.id }) { tile ->
              ReorderableItem(reorderableState, key = tile.id) { isDragging ->
                CompactPinnedAppTile(
                  tile = tile,
                  appIconBytes = state.appIconBytesById[tile.iconId],
                  isExecuting = state.executingTileId == tile.id,
                  isDragging = isDragging,
                  isEditMode = state.isEditDeckMode,
                  onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onPinnedAppClick(tile)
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

          UcpScrollbarOverlay(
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
  onLockScreen: () -> Unit,
  onToggleMicMute: () -> Unit,
  onToggleFanMode: () -> Unit,
  onOpenAudioStudio: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .height(IntrinsicSize.Min),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Left Lane: Tall Compact Power & Peripherals Card (opens PowerScreen)
    PeripheralBatteryCard(
      batteryState = state.batteryState,
      isRefreshing = state.isRefreshingBattery,
      activeProfileLabel = state.powerState.activeProfile?.shortLabel,
      onOpenDetails = onOpenPower,
      onRefresh = onRefreshBattery,
      modifier = Modifier
        .weight(1f)
        .fillMaxHeight(),
    )

    // Right Lane: Display Card stacked over Quick Actions Row (Lock + Mic/Audio + optional Fan)
    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      DisplayBentoCard(
        displayState = state.displayState,
        onClick = onOpenDisplay,
      )
      QuickActionsBentoRow(
        audioState = state.audioState,
        powerState = state.powerState,
        isLockExecuting = state.isLockScreenExecuting,
        isTogglingFan = state.isTogglingFan,
        onLockScreen = onLockScreen,
        onToggleMicMute = onToggleMicMute,
        onToggleFanMode = onToggleFanMode,
        onOpenAudioStudio = onOpenAudioStudio,
      )
    }
  }
}

@Composable
private fun DisplayBentoCard(
  displayState: DisplayState,
  onClick: () -> Unit,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by animateFloatAsState(
    targetValue = if (isPressed) 0.97f else 1f,
    animationSpec = spring(),
    label = "displayBentoScale",
  )

  val controllable = displayState.controllableDisplays
  val hasBrightness = displayState.synced && controllable.isNotEmpty()
  val brightnessLevel = if (hasBrightness) {
    if (controllable.size == 1) controllable.first().brightness.coerceIn(0, 100) else displayState.masterBrightness
  } else {
    0
  }
  val isNightLightOn = displayState.nightLight.enabled || displayState.nightLight.active
  val accentColor = if (isNightLightOn) UcpColors.AmberPending else UcpColors.UbuntuCoral
  val shape = RoundedCornerShape(22.dp)
  val borderColor = if (isNightLightOn) {
    UcpColors.AmberPending.copy(alpha = 0.34f)
  } else {
    Color.White.copy(alpha = 0.07f)
  }

  val subtitle = when {
    !displayState.synced -> "Brightness & Night"
    !displayState.available && displayState.displays.isEmpty() -> "Unavailable"
    displayState.displays.size >= 2 -> "${displayState.displays.size} displays"
    displayState.displays.size == 1 -> {
      val single = displayState.displays.first()
      if (single.isBuiltin) "Laptop display" else single.name.ifBlank { "External" }
    }
    displayState.nightLight.supported -> "Night Light"
    else -> "Unavailable"
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .scale(scale)
      .ucpGlassSurface(
        shape = shape,
        accentTint = if (isNightLightOn) UcpColors.AmberPending else null,
        borderColor = if (isNightLightOn) UcpColors.AmberPending else null,
        surfaceAlpha = 0.70f,
      )
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
      )
      .padding(horizontal = 14.dp, vertical = 13.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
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
            imageVector = Icons.Rounded.Brightness6,
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.size(16.dp),
          )
        }
        Text(
          text = "Display",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = UcpColors.TextPrimary,
          maxLines = 1,
        )
      }

      Icon(
        imageVector = Icons.Rounded.ChevronRight,
        contentDescription = "Open Display Controls",
        tint = UcpColors.TextMuted,
        modifier = Modifier.size(15.dp),
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = if (hasBrightness) "$brightnessLevel%" else "--",
        style = MaterialTheme.typography.titleLarge.copy(
          fontFamily = UbuntuMonoFontFamily,
          fontWeight = FontWeight.Bold,
        ),
        color = if (hasBrightness) UcpColors.TextPrimary else UcpColors.TextMuted,
        maxLines = 1,
      )

      if (isNightLightOn) {
        Row(
          modifier = Modifier
            .clip(CircleShape)
            .background(UcpColors.AmberPending.copy(alpha = 0.16f))
            .padding(horizontal = 7.dp, vertical = 3.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.NightsStay,
            contentDescription = "Night Light active",
            tint = UcpColors.AmberPending,
            modifier = Modifier.size(11.dp),
          )
          Text(
            text = "Night",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = UcpColors.AmberPending,
          )
        }
      }
    }

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(4.dp)
        .clip(CircleShape)
        .background(UcpColors.SlateBg.copy(alpha = 0.85f)),
    ) {
      if (hasBrightness) {
        Box(
          modifier = Modifier
            .fillMaxWidth(fraction = (brightnessLevel / 100f).coerceAtLeast(0.04f))
            .fillMaxHeight()
            .clip(CircleShape)
            .background(accentColor),
        )
      }
    }

    Text(
      text = subtitle,
      style = MaterialTheme.typography.labelSmall,
      color = UcpColors.TextSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun QuickActionsBentoRow(
  audioState: AudioState,
  powerState: PowerState,
  isLockExecuting: Boolean,
  isTogglingFan: Boolean,
  onLockScreen: () -> Unit,
  onToggleMicMute: () -> Unit,
  onToggleFanMode: () -> Unit,
  onOpenAudioStudio: () -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  val hasMic = audioState.synced && audioState.micAvailable
  val micMuted = audioState.micMuted || audioState.micVolume == 0
  val hasFan = powerState.fan.supported
  val isCompact = hasFan

  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(if (isCompact) 7.dp else 10.dp),
  ) {
    BentoQuickActionTile(
      icon = Icons.Rounded.Lock,
      label = "Lock",
      iconTint = UcpColors.UbuntuCoral,
      iconBgColor = UcpColors.UbuntuOrange.copy(alpha = 0.16f),
      surfaceTint = UcpColors.SlateSurface,
      borderColor = Color.White.copy(alpha = 0.07f),
      isLoading = isLockExecuting,
      compact = isCompact,
      onClick = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        onLockScreen()
      },
      modifier = Modifier.weight(1f),
    )

    if (hasMic) {
      val micAccent = when {
        micMuted -> UcpColors.RoseError
        audioState.micInUse -> UcpColors.EmeraldConnected
        else -> UcpColors.TextPrimary
      }
      val micBg = when {
        micMuted -> UcpColors.RoseError.copy(alpha = 0.16f)
        audioState.micInUse -> UcpColors.EmeraldConnected.copy(alpha = 0.16f)
        else -> UcpColors.SlateBg.copy(alpha = 0.72f)
      }
      val micBorder = when {
        micMuted -> UcpColors.RoseError.copy(alpha = 0.42f)
        audioState.micInUse -> UcpColors.EmeraldConnected.copy(alpha = 0.45f)
        else -> Color.White.copy(alpha = 0.07f)
      }
      BentoQuickActionTile(
        icon = if (micMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
        label = if (micMuted) "Muted" else "Mic",
        iconTint = micAccent,
        iconBgColor = micBg,
        surfaceTint = UcpColors.SlateSurface,
        borderColor = micBorder,
        badgeDotColor = if (audioState.micInUse) {
          if (micMuted) UcpColors.AmberPending else UcpColors.EmeraldConnected
        } else {
          null
        },
        compact = isCompact,
        onClick = {
          haptics.performHapticFeedback(HapticFeedbackType.LongPress)
          onToggleMicMute()
        },
        modifier = Modifier.weight(1f),
      )
    } else {
      BentoQuickActionTile(
        icon = Icons.Rounded.Tune,
        label = "Audio",
        iconTint = UcpColors.TextPrimary,
        iconBgColor = UcpColors.SlateBg.copy(alpha = 0.72f),
        surfaceTint = UcpColors.SlateSurface,
        borderColor = Color.White.copy(alpha = 0.07f),
        compact = isCompact,
        onClick = onOpenAudioStudio,
        modifier = Modifier.weight(1f),
      )
    }

    if (hasFan) {
      val fan = powerState.fan
      val isMax = fan.isMaxBoost
      val fanAccent = when {
        isMax -> UcpColors.AmberPending
        fan.setupRequired -> UcpColors.TextSecondary
        else -> UcpColors.AccentSky
      }
      val fanBg = when {
        isMax -> UcpColors.AmberPending.copy(alpha = 0.18f)
        else -> UcpColors.SlateBg.copy(alpha = 0.72f)
      }
      val fanBorder = when {
        isMax -> UcpColors.AmberPending.copy(alpha = 0.48f)
        else -> Color.White.copy(alpha = 0.07f)
      }
      BentoQuickActionTile(
        icon = Icons.Rounded.Air,
        label = if (isMax) "Max" else "Auto",
        iconTint = fanAccent,
        iconBgColor = fanBg,
        surfaceTint = UcpColors.SlateSurface,
        borderColor = fanBorder,
        isLoading = isTogglingFan,
        badgeDotColor = if (fan.setupRequired) UcpColors.AmberPending else null,
        compact = true,
        onClick = {
          haptics.performHapticFeedback(HapticFeedbackType.LongPress)
          onToggleFanMode()
        },
        modifier = Modifier.weight(1f),
      )
    }
  }
}

@Composable
private fun BentoQuickActionTile(
  icon: ImageVector,
  label: String,
  iconTint: Color,
  iconBgColor: Color,
  surfaceTint: Color,
  borderColor: Color,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  isLoading: Boolean = false,
  badgeDotColor: Color? = null,
  compact: Boolean = false,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by animateFloatAsState(
    targetValue = if (isPressed) 0.94f else 1f,
    animationSpec = spring(),
    label = "quickActionScale",
  )
  val shape = RoundedCornerShape(18.dp)

  Box(
    modifier = modifier
      .height(78.dp)
      .scale(scale)
      .clip(shape)
      .background(surfaceTint)
      .border(1.dp, borderColor, shape)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
      )
      .padding(horizontal = if (compact) 5.dp else 10.dp, vertical = 10.dp),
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
          .size(34.dp)
          .clip(RoundedCornerShape(11.dp))
          .background(iconBgColor),
        contentAlignment = Alignment.Center,
      ) {
        if (isLoading) {
          CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            color = UcpColors.UbuntuCoral,
            strokeWidth = 2.dp,
          )
        } else {
          Icon(
            imageVector = icon,
            contentDescription = label,
            tint = iconTint,
            modifier = Modifier.size(18.dp),
          )
        }
      }

      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
        color = UcpColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun PinnedAppsHeader(
  pinnedCount: Int,
  isEditMode: Boolean,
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
        horizontalArrangement = Arrangement.spacedBy(7.dp),
      ) {
        Text(
          text = "PINNED APPS",
          style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.7.sp,
          ),
          color = UcpColors.TextMuted,
        )
        if (pinnedCount > 0) {
          Text(
            text = "$pinnedCount",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = UbuntuMonoFontFamily,
            color = UcpColors.TextSecondary,
            modifier = Modifier
              .clip(CircleShape)
              .background(UcpColors.SlateSurface)
              .padding(horizontal = 6.dp, vertical = 1.dp),
          )
        }
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (pinnedCount > 0) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .background(
                if (isEditMode) UcpColors.UbuntuOrange.copy(alpha = 0.2f) else UcpColors.SlateSurface,
              )
              .border(
                width = 1.dp,
                color = if (isEditMode) UcpColors.UbuntuOrange.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.06f),
                shape = RoundedCornerShape(10.dp),
              )
              .clickable(onClick = onToggleEditMode)
              .padding(horizontal = 10.dp, vertical = 5.dp),
          ) {
            Text(
              text = if (isEditMode) "Done" else "Edit",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
              color = if (isEditMode) UcpColors.UbuntuCoral else UcpColors.TextSecondary,
            )
          }
        }

        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(UcpColors.SlateSurface)
            .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(10.dp))
            .clickable(onClick = onOpenWebLinks)
            .padding(horizontal = 10.dp, vertical = 5.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.Language,
            contentDescription = null,
            tint = UcpColors.UbuntuCoral,
            modifier = Modifier.size(14.dp),
          )
          Text(
            text = "Web",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = UcpColors.TextPrimary,
          )
        }

        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(UcpColors.SlateSurface)
            .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(10.dp))
            .clickable(onClick = onOpenAllApps)
            .padding(horizontal = 10.dp, vertical = 5.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.Apps,
            contentDescription = null,
            tint = UcpColors.UbuntuCoral,
            modifier = Modifier.size(14.dp),
          )
          Text(
            text = "All Apps",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = UcpColors.TextPrimary,
          )
        }
      }
    }

    if (isEditMode) {
      Text(
        text = "Tap an app to unpin",
        style = MaterialTheme.typography.labelSmall,
        color = UcpColors.UbuntuCoral,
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
      .background(UcpColors.SlateSurface)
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
        .background(UcpColors.UbuntuOrange.copy(alpha = 0.16f)),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Rounded.Apps,
        contentDescription = null,
        tint = UcpColors.UbuntuCoral,
        modifier = Modifier.size(20.dp),
      )
    }
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = "No pinned apps yet",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        color = UcpColors.TextPrimary,
      )
      Text(
        text = "Open All Apps to pin your favorite Ubuntu launchers",
        style = MaterialTheme.typography.bodySmall,
        color = UcpColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Icon(
      imageVector = Icons.Rounded.ChevronRight,
      contentDescription = "Open All Apps",
      tint = UcpColors.TextMuted,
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

  val shape = RoundedCornerShape(18.dp)
  val borderColor = when {
    isEditMode -> UcpColors.RoseError.copy(alpha = 0.55f)
    isDragging -> UcpColors.UbuntuCoral
    else -> Color.White.copy(alpha = 0.06f)
  }

  Box(
    modifier = modifier
      .fillMaxWidth()
      .height(98.dp)
      .scale(scale)
      .clip(shape)
      .background(UcpColors.SlateSurface)
      .border(
        width = if (isDragging || isEditMode) 1.4.dp else 1.dp,
        color = borderColor,
        shape = shape,
      )
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
      )
      .padding(horizontal = 8.dp, vertical = 11.dp),
  ) {
    if (isEditMode) {
      Box(
        modifier = Modifier
          .align(Alignment.TopEnd)
          .size(20.dp)
          .clip(CircleShape)
          .background(UcpColors.RoseError.copy(alpha = 0.22f))
          .border(1.dp, UcpColors.RoseError.copy(alpha = 0.65f), CircleShape),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.Close,
          contentDescription = "Unpin ${tile.title}",
          tint = UcpColors.RoseError,
          modifier = Modifier.size(12.dp),
        )
      }
    }

    Column(
      modifier = Modifier.fillMaxSize(),
      verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      NativeAppIconBox(
        iconId = tile.iconId,
        iconBytes = appIconBytes,
        fallbackIcon = macroIconFor(tile.iconKey),
        contentDescription = tile.title,
        isLoading = isExecuting,
        containerSize = 44.dp,
      )

      Text(
        text = tile.title,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
        color = UcpColors.TextPrimary,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(),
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
