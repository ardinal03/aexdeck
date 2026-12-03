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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DisplaySettings
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NetworkPing
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ucp.client.data.local.UcpDatabase
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.MacroTile
import com.ucp.client.presentation.apps.NativeAppIconBox
import com.ucp.client.presentation.theme.UbuntuMonoFontFamily
import com.ucp.client.presentation.theme.UcpColors
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

@Composable
fun DashboardScreen(
  windowWidthSizeClass: WindowWidthSizeClass,
  onOpenPairingManage: () -> Unit,
  onOpenDisplay: () -> Unit,
  onOpenApps: () -> Unit,
  onOpenAudio: () -> Unit,
  onManualDisconnect: () -> Unit,
  viewModel: DashboardViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val connected = state.connectionState as? ConnectionState.Connected
  val isWideLayout = windowWidthSizeClass != WindowWidthSizeClass.Compact
  val handleTileClick: (MacroTile) -> Unit = { tile ->
    if (state.isEditDeckMode) {
      if (tile.isPinnedApp) {
        viewModel.unpinTile(tile)
      }
    } else if (tile.enabled && (tile.action == UcpDatabase.ACTION_OPEN_DISPLAY || tile.id == UcpDatabase.DISPLAY_TILE_ID)) {
      viewModel.exitEditDeckMode()
      onOpenDisplay()
    } else if (tile.enabled && (tile.action == UcpDatabase.ACTION_OPEN_APPS || tile.id == UcpDatabase.APPS_TILE_ID)) {
      viewModel.exitEditDeckMode()
      onOpenApps()
    } else {
      viewModel.executeTile(tile)
    }
  }

  Scaffold(
    containerColor = UcpColors.SlateBg,
    topBar = {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .statusBarsPadding()
          .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "Macropad",
          style = MaterialTheme.typography.headlineSmall,
          color = UcpColors.TextPrimary,
        )

        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(UcpColors.SlateSurface)
            .border(1.dp, UcpColors.EmeraldConnected.copy(alpha = 0.55f), RoundedCornerShape(50))
            .clickable(onClick = onOpenPairingManage)
            .padding(start = 10.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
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
            text = connected?.host?.name ?: "Ubuntu",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = UcpColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 150.dp),
          )
          Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = "Manage connection",
            tint = UcpColors.TextSecondary,
            modifier = Modifier.size(16.dp),
          )
        }
      }
    },
  ) { innerPadding ->
    val contentModifier = Modifier
      .fillMaxSize()
      .padding(innerPadding)
      .padding(horizontal = 18.dp)

    if (isWideLayout) {
      // Landscape / Tablet Stream-Deck layout: scrollable left telemetry + volume + media column, right 3-column key deck
      Row(
        modifier = contentModifier.padding(bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
      ) {
        Column(
          modifier = Modifier.weight(0.95f),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          SystemControlHeader()
          Column(
            modifier = Modifier
              .weight(1f)
              .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            TelemetryBar(
              hostSubtitle = connected?.let { "${it.host.address} · ${it.host.source.uppercase()}" } ?: "Local session",
              lastPingMs = state.lastPingMs,
              onPing = viewModel::ping,
              onDisconnect = {
                onManualDisconnect()
                viewModel.disconnect()
              },
            )
            PeripheralBatteryCard(
              batteryState = state.batteryState,
              selectedDeviceId = state.selectedBatteryDeviceId,
              isRefreshing = state.isRefreshingBattery,
              onSelectDevice = viewModel::selectBatteryDevice,
              onRefresh = viewModel::refreshBattery,
            )
            VolumeControlCard(
              volumeState = state.volumeState,
              audioState = state.audioState,
              isDraggingVolume = state.isDraggingVolume,
              onSliderChange = viewModel::onVolumeSliderChange,
              onSliderChangeFinished = viewModel::onVolumeSliderChangeFinished,
              onToggleMute = viewModel::toggleVolumeMute,
              onToggleMicMute = viewModel::toggleMicMute,
              onOpenAudioStudio = {
                viewModel.exitEditDeckMode()
                onOpenAudio()
              },
              onRetryUnavailable = viewModel::refreshVolume,
            )
            MediaControlCard(
              mediaState = state.mediaState,
              artworkBytes = state.mediaArtworkBytes,
              artworkBytesId = state.mediaArtworkBytesId,
              pendingSeekSeconds = state.pendingMediaSeekSeconds,
              seekPulseKey = state.mediaSeekPulseKey,
              onTogglePlayPause = viewModel::toggleMediaPlayPause,
              onPrevious = viewModel::mediaPrevious,
              onNext = viewModel::mediaNext,
              onRewind10s = viewModel::mediaRewind10s,
              onForward10s = viewModel::mediaForward10s,
              onSelectPlayer = viewModel::selectMediaPlayer,
              onArtworkUrlLoadFailed = viewModel::onMediaArtworkUrlLoadFailed,
              onRetryUnavailable = viewModel::refreshMedia,
            )
          }
          StatusFooterPill(message = state.lastMessage)
        }

        Column(
          modifier = Modifier.weight(1.35f),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          DeckHeader(
            hasPinnedApps = state.hasPinnedApps,
            isEditMode = state.isEditDeckMode,
            onToggleEditMode = viewModel::toggleEditDeckMode,
          )
          ReorderableMacroGrid(
            tiles = state.macroTiles,
            appIconBytesById = state.appIconBytesById,
            columns = 3,
            executingTileId = state.executingTileId,
            isEditMode = state.isEditDeckMode,
            onExecute = handleTileClick,
            onReorder = viewModel::reorderTiles,
            modifier = Modifier.weight(1f),
          )
        }
      }
    } else {
      // Portrait compact layout: unified scroll (telemetry -> full-width volume -> full-width media -> 2-col macro grid)
      Column(
        modifier = contentModifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        PortraitDashboardGrid(
          state = state,
          hostSubtitle = connected?.let { "${it.host.address} · ${it.host.source.uppercase()}" } ?: "Local session",
          onPing = viewModel::ping,
          onDisconnect = {
            onManualDisconnect()
            viewModel.disconnect()
          },
          onSelectBatteryDevice = viewModel::selectBatteryDevice,
          onRefreshBattery = viewModel::refreshBattery,
          onVolumeSliderChange = viewModel::onVolumeSliderChange,
          onVolumeSliderChangeFinished = viewModel::onVolumeSliderChangeFinished,
          onToggleVolumeMute = viewModel::toggleVolumeMute,
          onToggleMicMute = viewModel::toggleMicMute,
          onOpenAudioStudio = {
            viewModel.exitEditDeckMode()
            onOpenAudio()
          },
          onRetryVolumeUnavailable = viewModel::refreshVolume,
          onToggleMediaPlayPause = viewModel::toggleMediaPlayPause,
          onMediaPrevious = viewModel::mediaPrevious,
          onMediaNext = viewModel::mediaNext,
          onMediaRewind10s = viewModel::mediaRewind10s,
          onMediaForward10s = viewModel::mediaForward10s,
          onSelectMediaPlayer = viewModel::selectMediaPlayer,
          onMediaArtworkUrlLoadFailed = viewModel::onMediaArtworkUrlLoadFailed,
          onRetryMediaUnavailable = viewModel::refreshMedia,
          onExecuteTile = handleTileClick,
          onReorderTiles = viewModel::reorderTiles,
          onToggleEditDeckMode = viewModel::toggleEditDeckMode,
          modifier = Modifier.weight(1f),
        )

        StatusFooterPill(
          message = state.lastMessage,
          modifier = Modifier.padding(bottom = 14.dp),
        )
      }
    }
  }
}

@Composable
private fun SystemControlHeader() {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = "SYSTEM CONTROL",
      style = MaterialTheme.typography.labelSmall,
      color = UcpColors.TextMuted,
    )
  }
}

@Composable
private fun DeckHeader(
  hasPinnedApps: Boolean,
  isEditMode: Boolean,
  onToggleEditMode: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = "MACRO DECK",
      style = MaterialTheme.typography.labelSmall,
      color = UcpColors.TextMuted,
    )
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = if (isEditMode) "Tap pinned app to remove" else "Hold to reorder",
        style = MaterialTheme.typography.labelSmall,
        color = if (isEditMode) UcpColors.UbuntuCoral else UcpColors.TextMuted,
      )
      if (hasPinnedApps) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
              if (isEditMode) UcpColors.UbuntuOrange.copy(alpha = 0.2f) else UcpColors.SlateSurface,
            )
            .border(
              width = 1.dp,
              color = if (isEditMode) UcpColors.UbuntuOrange else UcpColors.SlateBorder,
              shape = RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onToggleEditMode)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        ) {
          Text(
            text = if (isEditMode) "Done" else "Edit",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = if (isEditMode) UcpColors.UbuntuCoral else UcpColors.TextSecondary,
          )
        }
      }
    }
  }
}

@Composable
private fun TelemetryBar(
  hostSubtitle: String,
  lastPingMs: Long?,
  onPing: () -> Unit,
  onDisconnect: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(UcpColors.SlateSurface)
      .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(16.dp))
      .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = hostSubtitle,
      style = MaterialTheme.typography.bodySmall,
      fontFamily = UbuntuMonoFontFamily,
      color = UcpColors.TextSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )

    Row(
      modifier = Modifier
        .clip(RoundedCornerShape(10.dp))
        .background(UcpColors.SlateBg)
        .border(
          width = 1.dp,
          color = if (lastPingMs != null) UcpColors.EmeraldConnected.copy(alpha = 0.5f) else UcpColors.SlateBorder,
          shape = RoundedCornerShape(10.dp),
        )
        .clickable(onClick = onPing)
        .padding(horizontal = 10.dp, vertical = 6.dp),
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
        text = lastPingMs?.let { "${it} ms" } ?: "Ping",
        style = MaterialTheme.typography.labelMedium,
        fontFamily = if (lastPingMs != null) UbuntuMonoFontFamily else MaterialTheme.typography.labelMedium.fontFamily,
        color = if (lastPingMs != null) UcpColors.EmeraldConnected else UcpColors.TextPrimary,
      )
    }

    Box(
      modifier = Modifier
        .size(34.dp)
        .clip(RoundedCornerShape(10.dp))
        .background(UcpColors.RoseError.copy(alpha = 0.14f))
        .border(1.dp, UcpColors.RoseError.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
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
private fun PortraitDashboardGrid(
  state: DashboardUiState,
  hostSubtitle: String,
  onPing: () -> Unit,
  onDisconnect: () -> Unit,
  onSelectBatteryDevice: (String) -> Unit,
  onRefreshBattery: () -> Unit,
  onVolumeSliderChange: (Int) -> Unit,
  onVolumeSliderChangeFinished: () -> Unit,
  onToggleVolumeMute: () -> Unit,
  onToggleMicMute: () -> Unit,
  onOpenAudioStudio: () -> Unit,
  onRetryVolumeUnavailable: () -> Unit,
  onToggleMediaPlayPause: () -> Unit,
  onMediaPrevious: () -> Unit,
  onMediaNext: () -> Unit,
  onMediaRewind10s: () -> Unit,
  onMediaForward10s: () -> Unit,
  onSelectMediaPlayer: (String) -> Unit,
  onMediaArtworkUrlLoadFailed: (String) -> Unit,
  onRetryMediaUnavailable: () -> Unit,
  onExecuteTile: (MacroTile) -> Unit,
  onReorderTiles: (Int, Int) -> Unit,
  onToggleEditDeckMode: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val headerItemCount = 6
  val haptics = LocalHapticFeedback.current
  val lazyGridState = rememberLazyGridState()
  val reorderableState = rememberReorderableLazyGridState(lazyGridState) { from, to ->
    val fromTileIdx = from.index - headerItemCount
    val toTileIdx = to.index - headerItemCount
    if (fromTileIdx in state.macroTiles.indices && toTileIdx in state.macroTiles.indices) {
      onReorderTiles(fromTileIdx, toTileIdx)
      haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
  }

  LazyVerticalGrid(
    columns = GridCells.Fixed(2),
    state = lazyGridState,
    modifier = modifier.fillMaxWidth(),
    contentPadding = PaddingValues(bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item(key = "dashboard-system-header", span = { GridItemSpan(maxLineSpan) }) {
      SystemControlHeader()
    }

    item(key = "dashboard-telemetry", span = { GridItemSpan(maxLineSpan) }) {
      TelemetryBar(
        hostSubtitle = hostSubtitle,
        lastPingMs = state.lastPingMs,
        onPing = onPing,
        onDisconnect = onDisconnect,
      )
    }

    item(key = "dashboard-battery", span = { GridItemSpan(maxLineSpan) }) {
      PeripheralBatteryCard(
        batteryState = state.batteryState,
        selectedDeviceId = state.selectedBatteryDeviceId,
        isRefreshing = state.isRefreshingBattery,
        onSelectDevice = onSelectBatteryDevice,
        onRefresh = onRefreshBattery,
      )
    }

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

    item(key = "dashboard-deck-header", span = { GridItemSpan(maxLineSpan) }) {
      DeckHeader(
        hasPinnedApps = state.hasPinnedApps,
        isEditMode = state.isEditDeckMode,
        onToggleEditMode = onToggleEditDeckMode,
      )
    }

    items(state.macroTiles, key = { it.id }) { tile ->
      ReorderableItem(reorderableState, key = tile.id) { isDragging ->
        MacroKeyTile(
          tile = tile,
          appIconBytes = if (tile.isPinnedApp) state.appIconBytesById[tile.iconId] else null,
          isExecuting = state.executingTileId == tile.id,
          isDragging = isDragging,
          isEditMode = state.isEditDeckMode,
          onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onExecuteTile(tile)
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

@Composable
private fun ReorderableMacroGrid(
  tiles: List<MacroTile>,
  appIconBytesById: Map<String, ByteArray>,
  columns: Int,
  executingTileId: String?,
  isEditMode: Boolean,
  onExecute: (MacroTile) -> Unit,
  onReorder: (Int, Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  val haptics = LocalHapticFeedback.current
  val lazyGridState = rememberLazyGridState()
  val reorderableState = rememberReorderableLazyGridState(lazyGridState) { from, to ->
    onReorder(from.index, to.index)
    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
  }

  LazyVerticalGrid(
    columns = GridCells.Fixed(columns),
    state = lazyGridState,
    modifier = modifier.fillMaxWidth(),
    contentPadding = PaddingValues(bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    items(tiles, key = { it.id }) { tile ->
      ReorderableItem(reorderableState, key = tile.id) { isDragging ->
        MacroKeyTile(
          tile = tile,
          appIconBytes = if (tile.isPinnedApp) appIconBytesById[tile.iconId] else null,
          isExecuting = executingTileId == tile.id,
          isDragging = isDragging,
          isEditMode = isEditMode,
          onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onExecute(tile)
          },
          modifier = Modifier.longPressDraggableHandle(
            enabled = !isEditMode,
            onDragStarted = {
              haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            },
          ),
        )
      }
    }
  }
}

@Composable
private fun MacroKeyTile(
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
  val isRemovableInEdit = isEditMode && tile.isPinnedApp
  val isProtectedInEdit = isEditMode && !tile.isPinnedApp
  val scale by animateFloatAsState(
    targetValue = when {
      isDragging -> 1.04f
      isPressed && (tile.enabled || isRemovableInEdit) && !isProtectedInEdit -> 0.95f
      else -> 1f
    },
    animationSpec = spring(),
    label = "tileScale",
  )

  val shape = RoundedCornerShape(22.dp)
  val borderColor = when {
    isRemovableInEdit -> UcpColors.RoseError.copy(alpha = 0.7f)
    isDragging -> UcpColors.UbuntuCoral
    tile.enabled -> UcpColors.UbuntuOrange.copy(alpha = 0.55f)
    else -> UcpColors.SlateBorder
  }

  val baseModifier = modifier
    .fillMaxWidth()
    .aspectRatio(1.08f)
    .scale(scale)
    .alpha(if (isProtectedInEdit) 0.58f else 1f)
    .clip(shape)

  val styledModifier = if (tile.enabled) {
    baseModifier
      .background(
        Brush.verticalGradient(
          colors = listOf(UcpColors.SlateSurfaceHigh, UcpColors.SlateSurface),
        ),
      )
      .border(width = if (isDragging || isRemovableInEdit) 1.6.dp else 1.2.dp, color = borderColor, shape = shape)
  } else {
    baseModifier
      .background(UcpColors.SlateSurface.copy(alpha = 0.55f))
      .drawBehind {
        drawRoundRect(
          color = if (isDragging) UcpColors.UbuntuCoral else UcpColors.SlateBorder,
          cornerRadius = CornerRadius(22.dp.toPx(), 22.dp.toPx()),
          style = Stroke(
            width = 1.2.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f),
          ),
        )
      }
  }

  Box(
    modifier = styledModifier
      .clickable(
        enabled = !isProtectedInEdit,
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
      )
      .padding(16.dp),
  ) {
    if (isRemovableInEdit) {
      Box(
        modifier = Modifier
          .align(Alignment.TopEnd)
          .size(22.dp)
          .clip(CircleShape)
          .background(UcpColors.RoseError.copy(alpha = 0.2f))
          .border(1.dp, UcpColors.RoseError.copy(alpha = 0.65f), CircleShape),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.Close,
          contentDescription = "Unpin ${tile.title}",
          tint = UcpColors.RoseError,
          modifier = Modifier.size(13.dp),
        )
      }
    } else if (!isEditMode) {
      // Subtle drag grip cue in top-right
      Icon(
        imageVector = Icons.Rounded.DragIndicator,
        contentDescription = null,
        tint = if (isDragging) UcpColors.UbuntuCoral else UcpColors.TextMuted.copy(alpha = 0.5f),
        modifier = Modifier
          .align(Alignment.TopEnd)
          .size(16.dp),
      )
    }

    Column(
      modifier = Modifier.fillMaxSize(),
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      if (tile.isPinnedApp) {
        NativeAppIconBox(
          iconId = tile.iconId,
          iconBytes = appIconBytes,
          fallbackIcon = macroIconFor(tile.iconKey),
          contentDescription = tile.title,
          isLoading = isExecuting,
          containerSize = 44.dp,
        )
      } else {
        Box(
          modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
              if (tile.enabled) UcpColors.UbuntuOrange.copy(alpha = 0.18f) else UcpColors.SlateBg,
            ),
          contentAlignment = Alignment.Center,
        ) {
          if (isExecuting) {
            CircularProgressIndicator(
              modifier = Modifier.size(20.dp),
              color = UcpColors.UbuntuCoral,
              strokeWidth = 2.2.dp,
            )
          } else {
            Icon(
              imageVector = macroIconFor(tile.iconKey),
              contentDescription = tile.title,
              tint = if (tile.enabled) UcpColors.UbuntuCoral else UcpColors.TextMuted,
              modifier = Modifier.size(22.dp),
            )
          }
        }
      }

      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = tile.title,
          style = MaterialTheme.typography.titleMedium,
          color = if (tile.enabled) UcpColors.TextPrimary else UcpColors.TextSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = if (isRemovableInEdit) "Tap to unpin" else tile.subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = when {
            isRemovableInEdit -> UcpColors.RoseError
            tile.enabled -> UcpColors.TextSecondary
            else -> UcpColors.TextMuted
          },
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
private fun StatusFooterPill(
  message: String,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(UcpColors.SlateSurface)
      .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(12.dp))
      .padding(horizontal = 14.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Box(
      modifier = Modifier
        .size(6.dp)
        .clip(CircleShape)
        .background(UcpColors.UbuntuCoral),
    )
    Text(
      text = message,
      style = MaterialTheme.typography.bodySmall,
      color = UcpColors.TextSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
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
