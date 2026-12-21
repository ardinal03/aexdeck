package com.aexdeck.client.presentation.apps

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aexdeck.client.domain.model.AppCategory
import com.aexdeck.client.domain.model.DesktopApp
import com.aexdeck.client.presentation.common.AexDeckFloatingBannerHost
import com.aexdeck.client.presentation.common.AexDeckScrollbarOverlay
import com.aexdeck.client.presentation.common.aexDeckAmbientBackdrop
import com.aexdeck.client.presentation.common.aexDeckGlassSurface
import com.aexdeck.client.presentation.theme.AexDeckColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.lazy.grid.items as gridItems

private val AppIconBitmapCache = LruCache<String, ImageBitmap>(96)

fun appCategoryIcon(category: AppCategory): ImageVector = when (category) {
  AppCategory.DEV -> Icons.Rounded.Code
  AppCategory.INTERNET -> Icons.Rounded.Language
  AppCategory.SYSTEM -> Icons.Rounded.Settings
  else -> Icons.Rounded.Apps
}

@Composable
fun AppsScreen(
  windowWidthSizeClass: WindowWidthSizeClass,
  onNavigateBack: () -> Unit,
  viewModel: AppsViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val isWideLayout = windowWidthSizeClass != WindowWidthSizeClass.Compact
  val haptics = LocalHapticFeedback.current

  Box(
    modifier = Modifier
      .fillMaxSize()
      .aexDeckAmbientBackdrop(),
  ) {
    Scaffold(
      containerColor = Color.Transparent,
      topBar = {
      AppsTopBar(
        appCount = state.catalog.apps.size,
        synced = state.catalog.synced,
        isRefreshing = state.isRefreshing || state.isLoading,
        onNavigateBack = onNavigateBack,
        onRefresh = viewModel::refresh,
      )
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
    ) {
      Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Box(modifier = Modifier.padding(horizontal = 18.dp)) {
          AppsSearchBar(
            query = state.searchQuery,
            onQueryChange = viewModel::onSearchQueryChange,
          )
        }

        CategoryFilterStrip(
          selectedCategory = state.selectedCategory,
          onSelectCategory = viewModel::onSelectCategory,
        )

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
          when {
            (state.isLoading || state.isRefreshing) && state.catalog.apps.isEmpty() -> {
              Box(modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
                AppsLoadingState()
              }
            }
            state.errorMessage.isNotBlank() && state.catalog.apps.isEmpty() -> {
              Box(modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
                AppsErrorState(
                  message = state.errorMessage,
                  onRetry = viewModel::refresh,
                )
              }
            }
            state.filteredApps.isEmpty() -> {
              Box(modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
                AppsEmptyState(
                  query = state.searchQuery,
                  selectedCategory = state.selectedCategory,
                  hasNoApps = state.catalog.apps.isEmpty(),
                  onClearFilters = viewModel::clearFilters,
                  onRefresh = viewModel::refresh,
                )
              }
            }
            isWideLayout -> {
              AppsGridContent(
                state = state,
                onEnsureIcon = viewModel::ensureIconLoaded,
                onLaunch = { app ->
                  if (state.launchingDesktopId == null) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    viewModel.launchApp(app)
                  }
                },
                onTogglePin = { app ->
                  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  viewModel.togglePin(app)
                },
              )
            }
            else -> {
              AppsListContent(
                state = state,
                onEnsureIcon = viewModel::ensureIconLoaded,
                onLaunch = { app ->
                  if (state.launchingDesktopId == null) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    viewModel.launchApp(app)
                  }
                },
                onTogglePin = { app ->
                  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  viewModel.togglePin(app)
                },
              )
            }
          }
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
private fun AppsTopBar(
  appCount: Int,
  synced: Boolean,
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
        text = "Apps",
        style = MaterialTheme.typography.headlineSmall,
        color = AexDeckColors.TextPrimary,
      )
      Text(
        text = if (synced) "$appCount installed" else "Ubuntu launcher",
        style = MaterialTheme.typography.labelSmall,
        color = AexDeckColors.TextMuted,
      )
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
          contentDescription = "Refresh apps",
          tint = AexDeckColors.TextPrimary,
          modifier = Modifier.size(19.dp),
        )
      }
    }
  }
}

@Composable
private fun AppsSearchBar(
  query: String,
  onQueryChange: (String) -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .aexDeckGlassSurface(
        shape = RoundedCornerShape(14.dp),
        surfaceAlpha = 0.72f,
      )
      .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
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
          text = "Search Ubuntu apps…",
          style = MaterialTheme.typography.bodyMedium,
          color = AexDeckColors.TextMuted,
        )
      }
      BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = AexDeckColors.TextPrimary),
        cursorBrush = SolidColor(AexDeckColors.UbuntuCoral),
        modifier = Modifier.fillMaxWidth(),
      )
    }

    if (query.isNotEmpty()) {
      Box(
        modifier = Modifier
          .size(24.dp)
          .clip(CircleShape)
          .background(AexDeckColors.SlateBg)
          .clickable { onQueryChange("") },
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.Close,
          contentDescription = "Clear search",
          tint = AexDeckColors.TextSecondary,
          modifier = Modifier.size(14.dp),
        )
      }
    }
  }
}

@Composable
private fun CategoryFilterStrip(
  selectedCategory: AppCategory,
  onSelectCategory: (AppCategory) -> Unit,
) {
  LazyRow(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 2.dp),
  ) {
    items(AppCategory.entries, key = { it.wireKey }) { category ->
      val selected = category == selectedCategory
      Row(
        modifier = Modifier
          .clip(RoundedCornerShape(12.dp))
          .background(
            if (selected) AexDeckColors.UbuntuOrange.copy(alpha = 0.2f) else AexDeckColors.SlateSurface,
          )
          .border(
            width = 1.dp,
            color = if (selected) AexDeckColors.UbuntuOrange else AexDeckColors.SlateBorder,
            shape = RoundedCornerShape(12.dp),
          )
          .clickable { onSelectCategory(category) }
          .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
      ) {
        if (category == AppCategory.FAVORITES) {
          Icon(
            imageVector = Icons.Rounded.Star,
            contentDescription = null,
            tint = if (selected) AexDeckColors.UbuntuCoral else AexDeckColors.TextMuted,
            modifier = Modifier.size(13.dp),
          )
        }
        Text(
          text = category.displayLabel,
          style = MaterialTheme.typography.labelMedium.copy(
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
          ),
          color = if (selected) AexDeckColors.TextPrimary else AexDeckColors.TextSecondary,
        )
      }
    }
  }
}

@Composable
private fun AppsListContent(
  state: AppsUiState,
  onEnsureIcon: (String) -> Unit,
  onLaunch: (DesktopApp) -> Unit,
  onTogglePin: (DesktopApp) -> Unit,
) {
  val listState = rememberLazyListState()
  Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
      state = listState,
      modifier = Modifier.fillMaxSize(),
      verticalArrangement = Arrangement.spacedBy(10.dp),
      contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 18.dp),
    ) {
      if (state.showGroupedSections) {
        item(key = "header-favorites") {
          AppsSectionHeader(title = "GNOME FAVORITES")
        }
        items(state.favoriteSectionApps, key = { "fav:${it.desktopId}" }) { app ->
          AppListItemCard(
            app = app,
            iconBytes = state.iconBytesById[app.iconId],
            isPinned = app.desktopId in state.pinnedDesktopIds,
            isLaunching = state.launchingDesktopId == app.desktopId,
            onEnsureIcon = onEnsureIcon,
            onLaunch = { onLaunch(app) },
            onTogglePin = { onTogglePin(app) },
          )
        }
        if (state.otherSectionApps.isNotEmpty()) {
          item(key = "header-all") {
            AppsSectionHeader(
              title = "ALL APPLICATIONS",
              modifier = Modifier.padding(top = 6.dp),
            )
          }
          items(state.otherSectionApps, key = { "app:${it.desktopId}" }) { app ->
            AppListItemCard(
              app = app,
              iconBytes = state.iconBytesById[app.iconId],
              isPinned = app.desktopId in state.pinnedDesktopIds,
              isLaunching = state.launchingDesktopId == app.desktopId,
              onEnsureIcon = onEnsureIcon,
              onLaunch = { onLaunch(app) },
              onTogglePin = { onTogglePin(app) },
            )
          }
        }
      } else {
        items(state.filteredApps, key = { "filtered:${it.desktopId}" }) { app ->
          AppListItemCard(
            app = app,
            iconBytes = state.iconBytesById[app.iconId],
            isPinned = app.desktopId in state.pinnedDesktopIds,
            isLaunching = state.launchingDesktopId == app.desktopId,
            onEnsureIcon = onEnsureIcon,
            onLaunch = { onLaunch(app) },
            onTogglePin = { onTogglePin(app) },
          )
        }
      }
    }

    AexDeckScrollbarOverlay(
      listState = listState,
      modifier = Modifier.align(Alignment.CenterEnd),
    )
  }
}

@Composable
private fun AppsGridContent(
  state: AppsUiState,
  onEnsureIcon: (String) -> Unit,
  onLaunch: (DesktopApp) -> Unit,
  onTogglePin: (DesktopApp) -> Unit,
) {
  val gridState = rememberLazyGridState()
  Box(modifier = Modifier.fillMaxSize()) {
    LazyVerticalGrid(
      columns = GridCells.Fixed(2),
      state = gridState,
      modifier = Modifier.fillMaxSize(),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
      contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 18.dp),
    ) {
      if (state.showGroupedSections) {
        item(key = "header-favorites", span = { GridItemSpan(maxLineSpan) }) {
          AppsSectionHeader(title = "GNOME FAVORITES")
        }
        gridItems(state.favoriteSectionApps, key = { "fav:${it.desktopId}" }) { app ->
          AppListItemCard(
            app = app,
            iconBytes = state.iconBytesById[app.iconId],
            isPinned = app.desktopId in state.pinnedDesktopIds,
            isLaunching = state.launchingDesktopId == app.desktopId,
            onEnsureIcon = onEnsureIcon,
            onLaunch = { onLaunch(app) },
            onTogglePin = { onTogglePin(app) },
          )
        }
        if (state.otherSectionApps.isNotEmpty()) {
          item(key = "header-all", span = { GridItemSpan(maxLineSpan) }) {
            AppsSectionHeader(
              title = "ALL APPLICATIONS",
              modifier = Modifier.padding(top = 6.dp),
            )
          }
          gridItems(state.otherSectionApps, key = { "app:${it.desktopId}" }) { app ->
            AppListItemCard(
              app = app,
              iconBytes = state.iconBytesById[app.iconId],
              isPinned = app.desktopId in state.pinnedDesktopIds,
              isLaunching = state.launchingDesktopId == app.desktopId,
              onEnsureIcon = onEnsureIcon,
              onLaunch = { onLaunch(app) },
              onTogglePin = { onTogglePin(app) },
            )
          }
        }
      } else {
        gridItems(state.filteredApps, key = { "filtered:${it.desktopId}" }) { app ->
          AppListItemCard(
            app = app,
            iconBytes = state.iconBytesById[app.iconId],
            isPinned = app.desktopId in state.pinnedDesktopIds,
            isLaunching = state.launchingDesktopId == app.desktopId,
            onEnsureIcon = onEnsureIcon,
            onLaunch = { onLaunch(app) },
            onTogglePin = { onTogglePin(app) },
          )
        }
      }
    }

    AexDeckScrollbarOverlay(
      gridState = gridState,
      modifier = Modifier.align(Alignment.CenterEnd),
    )
  }
}

@Composable
private fun AppsSectionHeader(
  title: String,
  modifier: Modifier = Modifier,
) {
  Text(
    text = title,
    style = MaterialTheme.typography.labelSmall,
    color = AexDeckColors.TextMuted,
    modifier = modifier.padding(horizontal = 2.dp, vertical = 2.dp),
  )
}

@Composable
private fun AppListItemCard(
  app: DesktopApp,
  iconBytes: ByteArray?,
  isPinned: Boolean,
  isLaunching: Boolean,
  onEnsureIcon: (String) -> Unit,
  onLaunch: () -> Unit,
  onTogglePin: () -> Unit,
) {
  LaunchedEffect(app.iconId) {
    if (app.iconId.isNotBlank() && iconBytes == null) {
      onEnsureIcon(app.iconId)
    }
  }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(AexDeckColors.SlateSurface)
      .border(
        width = 1.dp,
        color = if (isPinned) AexDeckColors.UbuntuOrange.copy(alpha = 0.45f) else AexDeckColors.SlateBorder,
        shape = RoundedCornerShape(16.dp),
      )
      .clickable(enabled = !isLaunching, onClick = onLaunch)
      .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    NativeAppIconBox(
      iconId = app.iconId,
      iconBytes = iconBytes,
      fallbackIcon = appCategoryIcon(app.category),
      contentDescription = app.name,
      isLoading = isLaunching,
      containerSize = 44.dp,
    )

    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
      ) {
        Text(
          text = app.name,
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        if (app.isFavorite) {
          Icon(
            imageVector = Icons.Rounded.Star,
            contentDescription = "GNOME Favorite",
            tint = AexDeckColors.UbuntuCoral,
            modifier = Modifier.size(13.dp),
          )
        }
      }

      val subtitle = app.comment.takeIf { it.isNotBlank() } ?: app.category.displayLabel
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Box(
      modifier = Modifier
        .size(44.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(
          if (isPinned) AexDeckColors.UbuntuOrange.copy(alpha = 0.18f) else AexDeckColors.SlateBg,
        )
        .border(
          width = 1.dp,
          color = if (isPinned) AexDeckColors.UbuntuOrange.copy(alpha = 0.6f) else AexDeckColors.SlateBorder,
          shape = RoundedCornerShape(12.dp),
        )
        .clickable(onClick = onTogglePin),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = if (isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
        contentDescription = if (isPinned) "Unpin from Macro Deck" else "Pin to Macro Deck",
        tint = if (isPinned) AexDeckColors.UbuntuCoral else AexDeckColors.TextMuted,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}

@Composable
fun NativeAppIconBox(
  iconId: String,
  iconBytes: ByteArray?,
  fallbackIcon: ImageVector,
  contentDescription: String,
  isLoading: Boolean = false,
  containerSize: Dp = 44.dp,
  fallbackTint: Color = AexDeckColors.UbuntuCoral,
  fallbackContainerColor: Color = AexDeckColors.UbuntuOrange.copy(alpha = 0.18f),
) {
  val cachedBitmap = remember(iconId) {
    if (iconId.isNotBlank()) AppIconBitmapCache.get(iconId) else null
  }
  val bitmap by produceState<ImageBitmap?>(
    initialValue = cachedBitmap,
    key1 = iconId,
    key2 = iconBytes,
  ) {
    if (iconId.isNotBlank()) {
      AppIconBitmapCache.get(iconId)?.let { hit ->
        value = hit
        return@produceState
      }
    }
    val bytes = iconBytes
    if (bytes == null || bytes.isEmpty()) {
      value = null
      return@produceState
    }
    val decoded = withContext(Dispatchers.Default) {
      runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..MAX_ICON_DECODE_DIM || bounds.outHeight !in 1..MAX_ICON_DECODE_DIM) {
          return@runCatching null
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
      }.getOrNull()
    }
    if (decoded != null && iconId.isNotBlank()) {
      AppIconBitmapCache.put(iconId, decoded)
    }
    value = decoded
  }

  val resolvedBitmap = bitmap

  Box(
    modifier = Modifier
      .size(containerSize)
      .clip(RoundedCornerShape(14.dp))
      .background(
        if (resolvedBitmap != null) AexDeckColors.SlateBg else fallbackContainerColor,
      ),
    contentAlignment = Alignment.Center,
  ) {
    when {
      isLoading -> {
        CircularProgressIndicator(
          modifier = Modifier.size(20.dp),
          color = fallbackTint,
          strokeWidth = 2.2.dp,
        )
      }
      resolvedBitmap != null -> {
        Image(
          bitmap = resolvedBitmap,
          contentDescription = contentDescription,
          contentScale = ContentScale.Fit,
          modifier = Modifier
            .size(containerSize - 10.dp)
            .clip(RoundedCornerShape(8.dp)),
        )
      }
      else -> {
        Icon(
          imageVector = fallbackIcon,
          contentDescription = contentDescription,
          tint = fallbackTint,
          modifier = Modifier.size(22.dp),
        )
      }
    }
  }
}

@Composable
private fun AppsLoadingState() {
  Column(
    modifier = Modifier.fillMaxSize(),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    CircularProgressIndicator(
      modifier = Modifier.size(28.dp),
      color = AexDeckColors.UbuntuCoral,
      strokeWidth = 2.5.dp,
    )
    Spacer(modifier = Modifier.height(12.dp))
    Text(
      text = "Loading Ubuntu apps…",
      style = MaterialTheme.typography.bodyMedium,
      color = AexDeckColors.TextSecondary,
    )
  }
}

@Composable
private fun AppsErrorState(
  message: String,
  onRetry: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(AexDeckColors.SlateSurface)
      .border(1.dp, AexDeckColors.RoseError.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
      .padding(18.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(
      imageVector = Icons.Rounded.WarningAmber,
      contentDescription = null,
      tint = AexDeckColors.RoseError,
      modifier = Modifier.size(28.dp),
    )
    Text(
      text = message,
      style = MaterialTheme.typography.bodyMedium,
      color = AexDeckColors.TextPrimary,
    )
    Box(
      modifier = Modifier
        .clip(RoundedCornerShape(10.dp))
        .background(AexDeckColors.UbuntuOrange.copy(alpha = 0.2f))
        .border(1.dp, AexDeckColors.UbuntuOrange, RoundedCornerShape(10.dp))
        .clickable(onClick = onRetry)
        .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
      Text(
        text = "Retry",
        style = MaterialTheme.typography.labelLarge,
        color = AexDeckColors.TextPrimary,
      )
    }
  }
}

@Composable
private fun AppsEmptyState(
  query: String,
  selectedCategory: AppCategory,
  hasNoApps: Boolean,
  onClearFilters: () -> Unit,
  onRefresh: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(top = 36.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    val hasActiveFilter = query.isNotBlank() || selectedCategory != AppCategory.ALL
    val text = when {
      query.isNotBlank() -> "No apps matching \"${query.trim()}\""
      selectedCategory == AppCategory.FAVORITES -> "No GNOME Dock favorites found"
      hasNoApps && !hasActiveFilter -> "No Ubuntu apps available"
      else -> "No apps in ${selectedCategory.displayLabel}"
    }
    Text(
      text = text,
      style = MaterialTheme.typography.bodyMedium,
      color = AexDeckColors.TextSecondary,
    )
    if (hasActiveFilter) {
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(10.dp))
          .background(AexDeckColors.SlateSurface)
          .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(10.dp))
          .clickable(onClick = onClearFilters)
          .padding(horizontal = 14.dp, vertical = 7.dp),
      ) {
        Text(
          text = "Clear filter",
          style = MaterialTheme.typography.labelMedium,
          color = AexDeckColors.TextPrimary,
        )
      }
    } else if (hasNoApps) {
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(10.dp))
          .background(AexDeckColors.SlateSurface)
          .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(10.dp))
          .clickable(onClick = onRefresh)
          .padding(horizontal = 14.dp, vertical = 7.dp),
      ) {
        Text(
          text = "Refresh",
          style = MaterialTheme.typography.labelMedium,
          color = AexDeckColors.TextPrimary,
        )
      }
    }
  }
}

private const val MAX_ICON_DECODE_DIM = 512
