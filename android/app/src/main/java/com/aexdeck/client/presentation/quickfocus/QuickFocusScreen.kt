package com.aexdeck.client.presentation.quickfocus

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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aexdeck.client.domain.model.DesktopWindow
import com.aexdeck.client.domain.model.WindowsState
import com.aexdeck.client.presentation.apps.NativeAppIconBox
import com.aexdeck.client.presentation.common.AexDeckFloatingBannerHost
import com.aexdeck.client.presentation.common.AexDeckScrollbarOverlay
import com.aexdeck.client.presentation.common.aexDeckAmbientBackdrop
import com.aexdeck.client.presentation.common.aexDeckGlassSurface
import com.aexdeck.client.presentation.theme.AexDeckColors
import com.aexdeck.client.presentation.theme.UbuntuMonoFontFamily

@Composable
fun QuickFocusScreen(
  windowWidthSizeClass: WindowWidthSizeClass,
  onNavigateBack: () -> Unit,
  viewModel: QuickFocusViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val haptics = LocalHapticFeedback.current
  val focusManager = LocalFocusManager.current

  Box(
    modifier = Modifier
      .fillMaxSize()
      .aexDeckAmbientBackdrop(),
  ) {
    Scaffold(
      containerColor = Color.Transparent,
      topBar = {
        QuickFocusTopBar(
          windowsState = state.windowsState,
          isRefreshing = state.isRefreshing,
          onNavigateBack = onNavigateBack,
          onRefresh = viewModel::refreshWindows,
        )
      },
    ) { innerPadding ->
      BoxWithConstraints(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding),
      ) {
        val isTwoColGrid = windowWidthSizeClass != WindowWidthSizeClass.Compact &&
          maxWidth > maxHeight

        Column(
          modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          if (state.windowsState.synced && !state.windowsState.available) {
            QuickFocusSetupRequiredCard(
              setupHint = state.windowsState.setupHint,
              isRefreshing = state.isRefreshing,
              onCommandCopied = viewModel::notifyCommandCopied,
              onRetry = viewModel::refreshWindows,
            )
          } else if (!state.windowsState.synced && state.loadError.isNotBlank()) {
            QuickFocusErrorCard(
              message = state.loadError,
              isRefreshing = state.isRefreshing,
              onRetry = viewModel::refreshWindows,
            )
          } else {
            QuickFocusSearchBar(
              query = state.searchQuery,
              onQueryChange = viewModel::onSearchQueryChange,
              onSearchSubmit = { focusManager.clearFocus() },
            )

            if (state.windowsState.hasMultipleWorkspaces || state.windowsState.distinctMonitors.size > 1) {
              QuickFocusFilterRow(
                windowsState = state.windowsState,
                selectedWorkspace = state.selectedWorkspace,
                selectedMonitorIndex = state.selectedMonitorIndex,
                onSelectAll = viewModel::clearFilters,
                onSelectWorkspace = viewModel::selectWorkspace,
                onSelectMonitor = viewModel::selectMonitor,
              )
            }

            QuickFocusWindowsList(
              windows = state.filteredWindows,
              synced = state.windowsState.synced,
              searchQuery = state.searchQuery,
              hasActiveFilters = state.selectedWorkspace != null || state.selectedMonitorIndex != null,
              focusingWindowId = state.focusingWindowId,
              appIconBytesById = state.appIconBytesById,
              isTwoColGrid = isTwoColGrid,
              onClearSearch = { viewModel.onSearchQueryChange("") },
              onClearFilters = viewModel::clearFilters,
              onWindowClick = { window ->
                focusManager.clearFocus()
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                viewModel.focusWindow(window)
              },
              modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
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
private fun QuickFocusTopBar(
  windowsState: WindowsState,
  isRefreshing: Boolean,
  onNavigateBack: () -> Unit,
  onRefresh: () -> Unit,
) {
  val count = windowsState.windows.size
  val windowWord = if (count == 1) "window" else "windows"
  val subtitle = when {
    !windowsState.synced -> "Syncing open windows..."
    !windowsState.available -> "Setup required"
    count == 0 -> "No open windows"
    windowsState.hasMultipleWorkspaces ->
      "$count $windowWord · ${windowsState.workspaceCount} workspaces"
    else -> "$count open $windowWord"
  }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .statusBarsPadding()
      .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(
      modifier = Modifier
        .size(38.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(AexDeckColors.SlateSurface)
        .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(12.dp))
        .clickable(onClick = onNavigateBack),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
        contentDescription = "Back",
        tint = AexDeckColors.TextPrimary,
        modifier = Modifier.size(18.dp),
      )
    }

    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = "Quick Focus",
        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
        color = AexDeckColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.labelSmall,
        color = if (windowsState.setupRequired) AexDeckColors.AmberPending else AexDeckColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Box(
      modifier = Modifier
        .size(38.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(AexDeckColors.SlateSurface)
        .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(12.dp))
        .clickable(enabled = !isRefreshing, onClick = onRefresh),
      contentAlignment = Alignment.Center,
    ) {
      if (isRefreshing) {
        CircularProgressIndicator(
          modifier = Modifier.size(16.dp),
          color = AexDeckColors.UbuntuCoral,
          strokeWidth = 2.dp,
        )
      } else {
        Icon(
          imageVector = Icons.Rounded.Refresh,
          contentDescription = "Refresh windows",
          tint = AexDeckColors.TextSecondary,
          modifier = Modifier.size(18.dp),
        )
      }
    }
  }
}

@Composable
private fun QuickFocusSearchBar(
  query: String,
  onQueryChange: (String) -> Unit,
  onSearchSubmit: () -> Unit,
) {
  val shape = RoundedCornerShape(16.dp)
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .aexDeckGlassSurface(shape = shape, surfaceAlpha = 0.68f)
      .padding(horizontal = 14.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icon(
      imageVector = Icons.Rounded.Search,
      contentDescription = null,
      tint = AexDeckColors.TextMuted,
      modifier = Modifier.size(18.dp),
    )

    Box(modifier = Modifier.weight(1f)) {
      if (query.isEmpty()) {
        Text(
          text = "Search open windows, apps, monitors...",
          style = MaterialTheme.typography.bodyMedium,
          color = AexDeckColors.TextMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearchSubmit() }),
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = AexDeckColors.TextPrimary),
        cursorBrush = SolidColor(AexDeckColors.UbuntuCoral),
        modifier = Modifier.fillMaxWidth(),
      )
    }

    if (query.isNotEmpty()) {
      Icon(
        imageVector = Icons.Rounded.Close,
        contentDescription = "Clear search",
        tint = AexDeckColors.TextSecondary,
        modifier = Modifier
          .size(18.dp)
          .clip(CircleShape)
          .clickable { onQueryChange("") },
      )
    }
  }
}

@Composable
private fun QuickFocusFilterRow(
  windowsState: WindowsState,
  selectedWorkspace: Int?,
  selectedMonitorIndex: Int?,
  onSelectAll: () -> Unit,
  onSelectWorkspace: (Int?) -> Unit,
  onSelectMonitor: (Int?) -> Unit,
) {
  val wsCounts = remember(windowsState.windows) {
    windowsState.windows.groupingBy { it.workspaceIndex }.eachCount()
  }
  val monCounts = remember(windowsState.windows) {
    windowsState.windows.groupingBy { it.monitorIndex }.eachCount()
  }
  val monitors = windowsState.distinctMonitors

  LazyRow(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item(key = "filter-all") {
      QuickFocusFilterChip(
        label = "All · ${windowsState.windows.size}",
        selected = selectedWorkspace == null && selectedMonitorIndex == null,
        onClick = onSelectAll,
      )
    }
    if (windowsState.hasMultipleWorkspaces) {
      items(windowsState.workspaceCount, key = { "ws-$it" }) { wsIdx ->
        val isActive = wsIdx == windowsState.activeWorkspace
        val wsCount = wsCounts[wsIdx] ?: 0
        QuickFocusFilterChip(
          label = "WS ${wsIdx + 1} · $wsCount",
          selected = selectedWorkspace == wsIdx,
          showActiveDot = isActive,
          onClick = { onSelectWorkspace(wsIdx) },
        )
      }
    }
    if (windowsState.hasMultipleWorkspaces && monitors.size > 1) {
      item(key = "filter-divider") {
        Box(
          modifier = Modifier
            .width(1.dp)
            .height(18.dp)
            .background(Color.White.copy(alpha = 0.14f)),
        )
      }
    }
    if (monitors.size > 1) {
      items(monitors, key = { "mon-${it.first}" }) { (monIdx, monName) ->
        val monCount = monCounts[monIdx] ?: 0
        QuickFocusFilterChip(
          label = "$monName · $monCount",
          selected = selectedMonitorIndex == monIdx,
          onClick = { onSelectMonitor(monIdx) },
        )
      }
    }
  }
}

@Composable
private fun QuickFocusFilterChip(
  label: String,
  selected: Boolean,
  showActiveDot: Boolean = false,
  onClick: () -> Unit,
) {
  val shape = RoundedCornerShape(12.dp)
  val bg = if (selected) AexDeckColors.UbuntuOrange.copy(alpha = 0.18f) else AexDeckColors.SlateSurface
  val border = if (selected) AexDeckColors.UbuntuCoral.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.06f)
  Row(
    modifier = Modifier
      .clip(shape)
      .background(bg)
      .border(1.dp, border, shape)
      .clickable(onClick = onClick)
      .padding(horizontal = 12.dp, vertical = 7.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    if (showActiveDot) {
      Box(
        modifier = Modifier
          .size(6.dp)
          .clip(CircleShape)
          .background(AexDeckColors.EmeraldConnected),
      )
    }
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
      color = if (selected) AexDeckColors.UbuntuCoral else AexDeckColors.TextSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun QuickFocusWindowsList(
  windows: List<DesktopWindow>,
  synced: Boolean,
  searchQuery: String,
  hasActiveFilters: Boolean,
  focusingWindowId: String?,
  appIconBytesById: Map<String, ByteArray>,
  isTwoColGrid: Boolean,
  onClearSearch: () -> Unit,
  onClearFilters: () -> Unit,
  onWindowClick: (DesktopWindow) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (windows.isEmpty()) {
    val hasSearch = searchQuery.isNotBlank()
    Box(
      modifier = modifier,
      contentAlignment = Alignment.Center,
    ) {
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(24.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.DesktopWindows,
          contentDescription = null,
          tint = AexDeckColors.TextMuted,
          modifier = Modifier.size(34.dp),
        )
        Text(
          text = when {
            !synced -> "Loading open windows..."
            hasSearch -> "No windows match \"$searchQuery\""
            hasActiveFilters -> "No windows match the active filter"
            else -> "No open desktop windows"
          },
          style = MaterialTheme.typography.titleSmall,
          color = AexDeckColors.TextSecondary,
        )
        if (hasActiveFilters || hasSearch) {
          val resetLabel = when {
            hasActiveFilters && hasSearch -> "Reset search & filters"
            hasActiveFilters -> "Reset filters"
            else -> "Clear search"
          }
          Text(
            text = resetLabel,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = AexDeckColors.UbuntuCoral,
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .background(AexDeckColors.SlateSurface)
              .border(1.dp, AexDeckColors.UbuntuCoral.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
              .clickable {
                if (hasActiveFilters) onClearFilters()
                if (hasSearch) onClearSearch()
              }
              .padding(horizontal = 12.dp, vertical = 6.dp),
          )
        }
      }
    }
    return
  }

  Box(modifier = modifier) {
    if (isTwoColGrid) {
      val gridState = rememberLazyGridState()
      LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 22.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        gridItems(windows, key = { it.id }) { window ->
          QuickFocusWindowCard(
            window = window,
            iconBytes = appIconBytesById[window.iconId],
            isFocusing = focusingWindowId == window.id,
            enabled = focusingWindowId == null,
            onClick = { onWindowClick(window) },
            modifier = Modifier.animateItem(),
          )
        }
      }
      AexDeckScrollbarOverlay(
        gridState = gridState,
        modifier = Modifier.align(Alignment.CenterEnd),
      )
    } else {
      val listState = rememberLazyListState()
      LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        items(windows, key = { it.id }) { window ->
          QuickFocusWindowCard(
            window = window,
            iconBytes = appIconBytesById[window.iconId],
            isFocusing = focusingWindowId == window.id,
            enabled = focusingWindowId == null,
            onClick = { onWindowClick(window) },
            modifier = Modifier.animateItem(),
          )
        }
      }
      AexDeckScrollbarOverlay(
        listState = listState,
        modifier = Modifier.align(Alignment.CenterEnd),
      )
    }
  }
}

@Composable
private fun QuickFocusWindowCard(
  window: DesktopWindow,
  iconBytes: ByteArray?,
  isFocusing: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by animateFloatAsState(
    targetValue = if (isPressed && enabled) 0.97f else 1f,
    animationSpec = spring(),
    label = "quickFocusCardScale",
  )

  val shape = RoundedCornerShape(18.dp)
  val borderColor = when {
    window.focused -> AexDeckColors.EmeraldConnected.copy(alpha = 0.55f)
    window.demandsAttention -> AexDeckColors.AmberPending.copy(alpha = 0.50f)
    else -> Color.White.copy(alpha = 0.06f)
  }
  val bgColor = if (window.focused) {
    AexDeckColors.EmeraldConnected.copy(alpha = 0.08f)
  } else {
    AexDeckColors.SlateSurface
  }

  val subtitleParts = buildList {
    if (window.appName.isNotBlank()) add(window.appName)
    if (window.monitorName.isNotBlank()) add(window.monitorName)
    if (window.workspaceIndex >= 0) add("WS ${window.workspaceIndex + 1}")
  }

  Row(
    modifier = modifier
      .fillMaxWidth()
      .scale(scale)
      .clip(shape)
      .background(bgColor)
      .border(1.dp, borderColor, shape)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        enabled = enabled,
        onClick = onClick,
      )
      .padding(horizontal = 13.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    NativeAppIconBox(
      iconId = window.iconId,
      iconBytes = iconBytes,
      fallbackIcon = Icons.Rounded.DesktopWindows,
      contentDescription = window.appName.ifBlank { window.title },
      isLoading = isFocusing,
      containerSize = 42.dp,
    )

    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Text(
        text = window.title.ifBlank { window.appName.ifBlank { "Untitled Window" } },
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        color = AexDeckColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (subtitleParts.isNotEmpty()) {
        Text(
          text = subtitleParts.joinToString(" · "),
          style = MaterialTheme.typography.labelSmall,
          color = AexDeckColors.TextSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    when {
      window.focused -> WindowStatusBadge(
        text = "Focused",
        color = AexDeckColors.EmeraldConnected,
      )
      window.demandsAttention -> WindowStatusBadge(
        text = "Attention",
        color = AexDeckColors.AmberPending,
      )
      window.minimized -> WindowStatusBadge(
        text = "Minimized",
        color = AexDeckColors.TextMuted,
      )
    }
  }
}

@Composable
internal fun WindowStatusBadge(
  text: String,
  color: Color,
) {
  Text(
    text = text,
    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
    color = color,
    modifier = Modifier
      .clip(CircleShape)
      .background(color.copy(alpha = 0.16f))
      .padding(horizontal = 8.dp, vertical = 3.dp),
  )
}

@Composable
private fun QuickFocusSetupRequiredCard(
  setupHint: String,
  isRefreshing: Boolean,
  onCommandCopied: () -> Unit,
  onRetry: () -> Unit,
) {
  @Suppress("DEPRECATION")
  val clipboard = LocalClipboardManager.current
  val haptics = LocalHapticFeedback.current
  val command = if (setupHint.contains("./scripts/setup-quick-focus.sh")) {
    "./scripts/setup-quick-focus.sh"
  } else {
    "/usr/share/aexdeck/scripts/setup-quick-focus.sh"
  }
  val shape = RoundedCornerShape(20.dp)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(shape)
      .background(AexDeckColors.AmberPending.copy(alpha = 0.10f))
      .border(1.dp, AexDeckColors.AmberPending.copy(alpha = 0.35f), shape)
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        imageVector = Icons.Rounded.Info,
        contentDescription = null,
        tint = AexDeckColors.AmberPending,
        modifier = Modifier
          .padding(top = 2.dp)
          .size(18.dp),
      )
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = "Enable Quick Focus Bridge on Ubuntu",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = AexDeckColors.TextPrimary,
        )
        Text(
          text = setupHint.ifBlank {
            "Run the setup script on Ubuntu, then log out and log back in once so GNOME Shell loads the AEXDeck Window Bridge."
          },
          style = MaterialTheme.typography.bodySmall,
          color = AexDeckColors.TextSecondary,
        )
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(AexDeckColors.SlateBg.copy(alpha = 0.85f))
        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
        .clickable {
          haptics.performHapticFeedback(HapticFeedbackType.LongPress)
          clipboard.setText(AnnotatedString(command))
          onCommandCopied()
        }
        .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = command,
        style = MaterialTheme.typography.labelSmall,
        fontFamily = UbuntuMonoFontFamily,
        color = AexDeckColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Icon(
        imageVector = Icons.Rounded.ContentCopy,
        contentDescription = "Copy command",
        tint = AexDeckColors.UbuntuCoral,
        modifier = Modifier.size(16.dp),
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.End,
    ) {
      Row(
        modifier = Modifier
          .clip(RoundedCornerShape(12.dp))
          .background(AexDeckColors.UbuntuOrange.copy(alpha = 0.2f))
          .border(1.dp, AexDeckColors.UbuntuCoral.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
          .clickable(enabled = !isRefreshing, onClick = onRetry)
          .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.Refresh,
          contentDescription = null,
          tint = AexDeckColors.UbuntuCoral,
          modifier = Modifier.size(15.dp),
        )
        Text(
          text = if (isRefreshing) "Checking..." else "Retry",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.UbuntuCoral,
        )
      }
    }
  }
}

@Composable
private fun QuickFocusErrorCard(
  message: String,
  isRefreshing: Boolean,
  onRetry: () -> Unit,
) {
  val shape = RoundedCornerShape(20.dp)
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(shape)
      .background(AexDeckColors.SlateSurface)
      .border(1.dp, AexDeckColors.RoseError.copy(alpha = 0.40f), shape)
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        imageVector = Icons.Rounded.Info,
        contentDescription = null,
        tint = AexDeckColors.RoseError,
        modifier = Modifier
          .padding(top = 2.dp)
          .size(18.dp),
      )
      Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextSecondary,
      )
    }
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.End,
    ) {
      Row(
        modifier = Modifier
          .clip(RoundedCornerShape(12.dp))
          .background(AexDeckColors.UbuntuOrange.copy(alpha = 0.2f))
          .border(1.dp, AexDeckColors.UbuntuCoral.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
          .clickable(enabled = !isRefreshing, onClick = onRetry)
          .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.Refresh,
          contentDescription = null,
          tint = AexDeckColors.UbuntuCoral,
          modifier = Modifier.size(15.dp),
        )
        Text(
          text = if (isRefreshing) "Retrying..." else "Retry",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.UbuntuCoral,
        )
      }
    }
  }
}
