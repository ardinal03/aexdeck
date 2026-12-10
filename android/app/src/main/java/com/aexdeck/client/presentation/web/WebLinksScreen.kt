package com.aexdeck.client.presentation.web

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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WebAsset
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aexdeck.client.domain.model.WebCategory
import com.aexdeck.client.domain.model.WebLink
import com.aexdeck.client.domain.model.WebLinkUtils
import com.aexdeck.client.domain.model.WebOpenMode
import com.aexdeck.client.domain.model.WebProfilesCatalog
import com.aexdeck.client.presentation.common.AexDeckFloatingBannerHost
import com.aexdeck.client.presentation.common.AexDeckScrollbarOverlay
import com.aexdeck.client.presentation.common.aexDeckAmbientBackdrop
import com.aexdeck.client.presentation.common.aexDeckGlassSurface
import com.aexdeck.client.presentation.theme.UbuntuMonoFontFamily
import com.aexdeck.client.presentation.theme.AexDeckColors
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebLinksScreen(
  windowWidthSizeClass: WindowWidthSizeClass,
  onNavigateBack: () -> Unit,
  viewModel: WebLinksViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val haptics = LocalHapticFeedback.current

  Box(
    modifier = Modifier
      .fillMaxSize()
      .aexDeckAmbientBackdrop(),
  ) {
    Scaffold(
      containerColor = Color.Transparent,
      topBar = {
        WebLinksTopBar(
          linkCount = state.links.size,
          activeProfileLabel = state.activeProfileLabel,
          isRefreshingProfiles = state.isRefreshingProfiles,
          onNavigateBack = onNavigateBack,
          onRefreshProfiles = { viewModel.refreshProfiles(silent = false) },
          onAddLink = viewModel::openAddLinkSheet,
        )
      },
    ) { innerPadding ->
      BoxWithConstraints(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding),
      ) {
        val columns = if (windowWidthSizeClass != WindowWidthSizeClass.Compact && maxWidth > maxHeight) 3 else 2
        val gridState = rememberLazyGridState()
        val headerItemCount = 3
        val reorderState = rememberReorderableLazyGridState(gridState) { from, to ->
          val fromIdx = from.index - headerItemCount
          val toIdx = to.index - headerItemCount
          if (fromIdx in state.filteredLinks.indices && toIdx in state.filteredLinks.indices) {
            viewModel.reorderLinks(fromIdx, toIdx)
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          }
        }

        LazyVerticalGrid(
          state = gridState,
          columns = GridCells.Fixed(columns),
          contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 92.dp),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
          modifier = Modifier.fillMaxSize(),
        ) {
          item(key = "profile-switcher", span = { GridItemSpan(maxLineSpan) }) {
            ChromeProfileSwitcherCard(
              catalog = state.profilesCatalog,
              activeProfileDir = state.activeProfileDir,
              isRefreshing = state.isRefreshingProfiles,
              syncError = state.profileSyncError,
              onSelectProfile = { profileDir ->
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.selectHeaderProfile(profileDir)
              },
              onRefresh = { viewModel.refreshProfiles(silent = false) },
            )
          }

          item(key = "search-bar", span = { GridItemSpan(maxLineSpan) }) {
            WebLinksSearchBar(
              query = state.searchQuery,
              onQueryChange = viewModel::onSearchQueryChange,
            )
          }

          item(key = "category-chips", span = { GridItemSpan(maxLineSpan) }) {
            WebCategoryFilterRow(
              selected = state.selectedCategory,
              links = state.links,
              onSelect = { category ->
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.selectCategory(category)
              },
            )
          }

          if (state.filteredLinks.isEmpty()) {
            item(key = "empty-state", span = { GridItemSpan(maxLineSpan) }) {
              WebLinksEmptyState(
                hasAnyLinks = state.links.isNotEmpty(),
                onAddLink = viewModel::openAddLinkSheet,
                onResetFilters = {
                  viewModel.onSearchQueryChange("")
                  viewModel.selectCategory(WebCategory.ALL)
                },
              )
            }
          } else {
            items(
              count = state.filteredLinks.size,
              key = { idx -> state.filteredLinks[idx].id },
            ) { idx ->
              val link = state.filteredLinks[idx]
              ReorderableItem(
                state = reorderState,
                key = link.id,
                enabled = state.canReorder,
              ) { isDragging ->
                val dragModifier = if (state.canReorder) {
                  Modifier.longPressDraggableHandle(
                    onDragStarted = {
                      haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDragStopped = {
                      viewModel.flushPendingReorder()
                    },
                  )
                } else {
                  Modifier
                }

                WebLinkCard(
                  link = link,
                  isDragging = isDragging,
                  onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.openLaunchSheet(link)
                  },
                  onEdit = { viewModel.openEditLinkSheet(link) },
                  onDelete = { viewModel.deleteLink(link) },
                  modifier = dragModifier,
                )
              }
            }
          }
        }

        AexDeckScrollbarOverlay(
          gridState = gridState,
          modifier = Modifier.align(Alignment.CenterEnd),
        )

        AexDeckFloatingBannerHost(
          banner = state.banner,
          onDismiss = viewModel::dismissBanner,
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(start = 18.dp, end = 18.dp, bottom = 14.dp),
        )
      }
    }

    val launchLink = state.pendingLaunchLink
    if (launchLink != null) {
      val currentIsLaunching by rememberUpdatedState(state.isLaunching)
      val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !currentIsLaunching },
      )
      ModalBottomSheet(
        onDismissRequest = viewModel::dismissLaunchSheet,
        sheetState = sheetState,
        containerColor = AexDeckColors.SlateSurface,
        contentColor = AexDeckColors.TextPrimary,
      ) {
        WebLinkLaunchSheetContent(
          link = launchLink,
          catalog = state.profilesCatalog,
          selectedProfileDir = state.launchSheetProfileDir,
          selectedOpenMode = state.launchSheetOpenMode,
          isLaunching = state.isLaunching,
          launchError = state.launchError,
          onSelectProfile = viewModel::selectLaunchProfile,
          onSelectOpenMode = viewModel::selectLaunchOpenMode,
          onConfirm = viewModel::confirmLaunch,
        )
      }
    }

    if (state.isEditorOpen) {
      val currentIsSaving by rememberUpdatedState(state.isSaving)
      val editorSheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !currentIsSaving },
      )
      ModalBottomSheet(
        onDismissRequest = viewModel::dismissEditorSheet,
        sheetState = editorSheetState,
        containerColor = AexDeckColors.SlateSurface,
        contentColor = AexDeckColors.TextPrimary,
      ) {
        WebLinkEditorSheetContent(
          existing = state.editingLink,
          isSaving = state.isSaving,
          onCancel = viewModel::dismissEditorSheet,
          onSave = viewModel::saveLink,
        )
      }
    }
  }
}

@Composable
private fun WebLinksTopBar(
  linkCount: Int,
  activeProfileLabel: String,
  isRefreshingProfiles: Boolean,
  onNavigateBack: () -> Unit,
  onRefreshProfiles: () -> Unit,
  onAddLink: () -> Unit,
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
        text = "Web Links",
        style = MaterialTheme.typography.headlineSmall,
        color = AexDeckColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = "$linkCount link${if (linkCount == 1) "" else "s"} · $activeProfileLabel",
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
        .clickable(enabled = !isRefreshingProfiles, onClick = onRefreshProfiles),
      contentAlignment = Alignment.Center,
    ) {
      if (isRefreshingProfiles) {
        CircularProgressIndicator(
          modifier = Modifier.size(18.dp),
          strokeWidth = 2.dp,
          color = AexDeckColors.UbuntuCoral,
        )
      } else {
        Icon(
          imageVector = Icons.Rounded.Refresh,
          contentDescription = "Refresh Chrome Profiles",
          tint = AexDeckColors.TextPrimary,
          modifier = Modifier.size(19.dp),
        )
      }
    }

    Row(
      modifier = Modifier
        .height(38.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(AexDeckColors.AccentBlue.copy(alpha = 0.20f))
        .border(1.dp, AexDeckColors.AccentBlue.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
        .clickable(onClick = onAddLink)
        .padding(horizontal = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Icon(
        imageVector = Icons.Rounded.Add,
        contentDescription = null,
        tint = AexDeckColors.AccentSky,
        modifier = Modifier.size(16.dp),
      )
      Text(
        text = "Add",
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        color = AexDeckColors.TextPrimary,
      )
    }
  }
}

@Composable
private fun ChromeProfileSwitcherCard(
  catalog: WebProfilesCatalog,
  activeProfileDir: String,
  isRefreshing: Boolean,
  syncError: String?,
  onSelectProfile: (String) -> Unit,
  onRefresh: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .aexDeckGlassSurface(
        shape = RoundedCornerShape(20.dp),
        surfaceAlpha = 0.70f,
      )
      .padding(horizontal = 14.dp, vertical = 12.dp),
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
        Icon(
          imageVector = Icons.Rounded.Person,
          contentDescription = null,
          tint = AexDeckColors.AccentSky,
          modifier = Modifier.size(15.dp),
        )
        Text(
          text = "CHROME PROFILE",
          style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.7.sp,
          ),
          color = AexDeckColors.TextMuted,
        )
      }

      val statusText = when {
        isRefreshing -> "Syncing…"
        syncError != null && !catalog.synced -> "Sync failed"
        catalog.profiles.isNotEmpty() -> "${catalog.profiles.size} detected"
        catalog.synced && !catalog.chromeAvailable -> "Fallback browser"
        catalog.synced -> "Default"
        else -> "Connecting…"
      }
      Text(
        text = statusText,
        style = MaterialTheme.typography.labelSmall,
        fontFamily = UbuntuMonoFontFamily,
        color = AexDeckColors.TextSecondary,
      )
    }

    if (catalog.profiles.isNotEmpty()) {
      LazyRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        items(catalog.profiles, key = { it.profileDir }) { profile ->
          val selected = profile.profileDir == activeProfileDir
          UniformChromeProfileCard(
            label = profile.displayLabel,
            sublabel = resolveProfileSublabel(profile),
            avatarSeed = profile.profileDir.ifBlank { profile.displayLabel },
            isDefaultBrowser = false,
            selected = selected,
            onClick = { onSelectProfile(profile.profileDir) },
          )
        }
        item(key = "default-browser") {
          UniformChromeProfileCard(
            label = "Default Browser",
            sublabel = DEFAULT_BROWSER_SUBLABEL,
            avatarSeed = "default-browser",
            isDefaultBrowser = true,
            selected = activeProfileDir.isBlank(),
            onClick = { onSelectProfile("") },
          )
        }
      }
    } else {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = when {
            syncError != null && !catalog.synced -> syncError
            catalog.synced -> "No Chrome profiles detected · links open in Ubuntu's default browser."
            else -> "Loading Google Chrome profiles from Ubuntu…"
          },
          style = MaterialTheme.typography.bodySmall,
          color = if (syncError != null && !catalog.synced) AexDeckColors.RoseError else AexDeckColors.TextSecondary,
          modifier = Modifier.weight(1f),
        )
        if (catalog.synced || syncError != null) {
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text = "Retry",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = AexDeckColors.UbuntuCoral,
            modifier = Modifier
              .clip(RoundedCornerShape(8.dp))
              .clickable(enabled = !isRefreshing, onClick = onRefresh)
              .padding(horizontal = 8.dp, vertical = 4.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun UniformChromeProfileCard(
  label: String,
  sublabel: String,
  avatarSeed: String,
  isDefaultBrowser: Boolean,
  selected: Boolean,
  onClick: () -> Unit,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by animateFloatAsState(
    targetValue = if (isPressed) 0.97f else 1f,
    animationSpec = spring(),
    label = "chromeProfileCardScale",
  )

  val shape = RoundedCornerShape(14.dp)
  val bg = if (selected) AexDeckColors.AccentBlue.copy(alpha = 0.18f) else AexDeckColors.SlateBg.copy(alpha = 0.72f)
  val borderColor = if (selected) AexDeckColors.AccentBlue.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.07f)
  val avatarAccent = remember(avatarSeed) { profileAvatarColor(avatarSeed) }

  Row(
    modifier = Modifier
      .height(56.dp)
      .widthIn(min = 132.dp, max = 204.dp)
      .scale(scale)
      .clip(shape)
      .background(bg)
      .border(if (selected) 1.2.dp else 1.dp, borderColor, shape)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
      )
      .padding(horizontal = 11.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(9.dp),
  ) {
    Box(
      modifier = Modifier.size(32.dp),
      contentAlignment = Alignment.Center,
    ) {
      if (isDefaultBrowser) {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .clip(CircleShape)
            .background(AexDeckColors.SlateSurfaceHigh)
            .border(1.dp, Color.White.copy(alpha = 0.10f), CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Language,
            contentDescription = null,
            tint = if (selected) AexDeckColors.AccentSky else AexDeckColors.TextSecondary,
            modifier = Modifier.size(16.dp),
          )
        }
      } else {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .clip(CircleShape)
            .background(avatarAccent.copy(alpha = 0.22f))
            .border(1.dp, avatarAccent.copy(alpha = 0.50f), CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = deriveProfileInitials(label),
            style = MaterialTheme.typography.labelSmall.copy(
              fontWeight = FontWeight.Bold,
              fontSize = 11.sp,
            ),
            color = Color.White,
            maxLines = 1,
          )
        }
      }

      if (selected) {
        Box(
          modifier = Modifier
            .align(Alignment.BottomEnd)
            .size(9.dp)
            .clip(CircleShape)
            .background(AexDeckColors.EmeraldConnected)
            .border(1.5.dp, AexDeckColors.SlateBg, CircleShape),
        )
      }
    }

    Column(
      verticalArrangement = Arrangement.Center,
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium.copy(
          fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        ),
        color = if (selected) AexDeckColors.TextPrimary else AexDeckColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = sublabel,
        style = MaterialTheme.typography.labelSmall.copy(
          fontSize = 10.5.sp,
          lineHeight = 13.sp,
        ),
        color = AexDeckColors.TextMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun WebLinksSearchBar(
  query: String,
  onQueryChange: (String) -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .aexDeckGlassSurface(shape = RoundedCornerShape(14.dp), surfaceAlpha = 0.72f)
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
          text = "Filter links by name or URL…",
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
private fun WebCategoryFilterRow(
  selected: WebCategory,
  links: List<WebLink>,
  onSelect: (WebCategory) -> Unit,
) {
  LazyRow(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    items(WebCategory.entries, key = { it.name }) { category ->
      val count = if (category == WebCategory.ALL) links.size else links.count { it.category == category }
      val isSelected = category == selected
      Row(
        modifier = Modifier
          .clip(RoundedCornerShape(11.dp))
          .background(
            if (isSelected) AexDeckColors.AccentBlue.copy(alpha = 0.20f) else AexDeckColors.SlateSurface,
          )
          .border(
            1.dp,
            if (isSelected) AexDeckColors.AccentBlue.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.06f),
            RoundedCornerShape(11.dp),
          )
          .clickable { onSelect(category) }
          .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
      ) {
        Text(
          text = category.label,
          style = MaterialTheme.typography.labelMedium.copy(
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
          ),
          color = if (isSelected) AexDeckColors.TextPrimary else AexDeckColors.TextSecondary,
        )
        if (count > 0) {
          Text(
            text = "$count",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = UbuntuMonoFontFamily,
            color = if (isSelected) AexDeckColors.AccentSky else AexDeckColors.TextMuted,
          )
        }
      }
    }
  }
}

@Composable
private fun WebLinkCard(
  link: WebLink,
  isDragging: Boolean,
  onClick: () -> Unit,
  onEdit: () -> Unit,
  onDelete: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var menuExpanded by remember { mutableStateOf(false) }
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by animateFloatAsState(
    targetValue = when {
      isDragging -> 1.04f
      isPressed -> 0.96f
      else -> 1f
    },
    animationSpec = spring(),
    label = "webLinkCardScale",
  )

  val shape = RoundedCornerShape(20.dp)
  val brandColor = Color(link.badgeColorHex)
  val borderBrush = remember(link.badgeColorHex, isDragging) {
    if (isDragging) {
      SolidColor(AexDeckColors.AccentSky)
    } else {
      Brush.linearGradient(
        colors = listOf(
          brandColor.copy(alpha = 0.30f),
          Color.White.copy(alpha = 0.08f),
          Color.White.copy(alpha = 0.04f),
        ),
      )
    }
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .height(142.dp)
      .scale(scale)
      .clip(shape)
      .drawWithCache {
        val glowBrush = Brush.radialGradient(
          colors = listOf(
            brandColor.copy(alpha = 0.18f),
            brandColor.copy(alpha = 0.06f),
            Color.Transparent,
          ),
          center = Offset(size.width * 0.18f, size.height * 0.16f),
          radius = maxOf(size.width, size.height) * 0.85f,
        )
        val sheenBrush = Brush.linearGradient(
          colors = listOf(
            Color.White.copy(alpha = 0.045f),
            Color.Transparent,
          ),
        )
        onDrawBehind {
          drawRect(color = AexDeckColors.SlateSurface)
          drawRect(brush = glowBrush)
          drawRect(brush = sheenBrush)
        }
      }
      .border(if (isDragging) 1.5.dp else 1.dp, borderBrush, shape)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
      )
      .padding(14.dp),
    verticalArrangement = Arrangement.SpaceBetween,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      WebBrandBadge(
        url = link.url,
        title = link.title,
        badgeText = link.resolvedBadgeText,
        colorHex = link.badgeColorHex,
        size = 42.dp,
      )

      Box {
        Box(
          modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(Color.White.copy(alpha = 0.04f))
            .clickable { menuExpanded = true },
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.MoreVert,
            contentDescription = "Link options",
            tint = AexDeckColors.TextMuted,
            modifier = Modifier.size(16.dp),
          )
        }
        DropdownMenu(
          expanded = menuExpanded,
          onDismissRequest = { menuExpanded = false },
          containerColor = AexDeckColors.SlateSurfaceHigh,
        ) {
          DropdownMenuItem(
            text = { Text("Edit", color = AexDeckColors.TextPrimary) },
            leadingIcon = {
              Icon(
                Icons.Rounded.Edit,
                contentDescription = null,
                tint = AexDeckColors.TextSecondary,
                modifier = Modifier.size(18.dp),
              )
            },
            onClick = {
              menuExpanded = false
              onEdit()
            },
          )
          DropdownMenuItem(
            text = { Text("Delete", color = AexDeckColors.RoseError) },
            leadingIcon = {
              Icon(
                Icons.Rounded.DeleteOutline,
                contentDescription = null,
                tint = AexDeckColors.RoseError,
                modifier = Modifier.size(18.dp),
              )
            },
            onClick = {
              menuExpanded = false
              onDelete()
            },
          )
        }
      }
    }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = link.title,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = AexDeckColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = link.displayHost,
        style = MaterialTheme.typography.labelSmall,
        fontFamily = UbuntuMonoFontFamily,
        color = AexDeckColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Box(
        modifier = Modifier
          .size(6.dp)
          .clip(CircleShape)
          .background(webCategoryDotColor(link.category)),
      )
      Text(
        text = link.category.label,
        style = MaterialTheme.typography.labelSmall.copy(
          fontSize = 10.5.sp,
          fontWeight = FontWeight.Medium,
        ),
        color = AexDeckColors.TextMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun WebLinksEmptyState(
  hasAnyLinks: Boolean,
  onAddLink: () -> Unit,
  onResetFilters: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(20.dp))
      .background(AexDeckColors.SlateSurface)
      .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(20.dp))
      .padding(horizontal = 20.dp, vertical = 28.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icon(
      imageVector = Icons.Rounded.Language,
      contentDescription = null,
      tint = AexDeckColors.UbuntuCoral,
      modifier = Modifier.size(30.dp),
    )
    Text(
      text = if (hasAnyLinks) "No matching links" else "No web links yet",
      style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
      color = AexDeckColors.TextPrimary,
    )
    Text(
      text = if (hasAnyLinks) {
        "Try clearing your search or switching category."
      } else {
        "Add your favorite websites to launch them straight into any Ubuntu Chrome profile."
      },
      style = MaterialTheme.typography.bodySmall,
      color = AexDeckColors.TextSecondary,
    )
    Button(
      onClick = if (hasAnyLinks) onResetFilters else onAddLink,
      colors = ButtonDefaults.buttonColors(
        containerColor = AexDeckColors.UbuntuOrange,
        contentColor = Color.White,
      ),
      shape = RoundedCornerShape(12.dp),
    ) {
      Text(if (hasAnyLinks) "Reset Filters" else "Add Web Link")
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WebLinkLaunchSheetContent(
  link: WebLink,
  catalog: WebProfilesCatalog,
  selectedProfileDir: String,
  selectedOpenMode: WebOpenMode,
  isLaunching: Boolean,
  launchError: String?,
  onSelectProfile: (String) -> Unit,
  onSelectOpenMode: (WebOpenMode) -> Unit,
  onConfirm: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .verticalScroll(rememberScrollState())
      .padding(horizontal = 20.dp)
      .padding(bottom = 26.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      WebBrandBadge(
        url = link.url,
        title = link.title,
        badgeText = link.resolvedBadgeText,
        colorHex = link.badgeColorHex,
        size = 48.dp,
      )
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = link.title,
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = AexDeckColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = link.url,
          style = MaterialTheme.typography.labelSmall,
          fontFamily = UbuntuMonoFontFamily,
          color = AexDeckColors.TextSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(
        text = "CHROME PROFILE",
        style = MaterialTheme.typography.labelSmall.copy(
          fontWeight = FontWeight.SemiBold,
          letterSpacing = 0.7.sp,
        ),
        color = AexDeckColors.TextMuted,
      )
      LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        items(catalog.profiles, key = { it.profileDir }) { profile ->
          UniformChromeProfileCard(
            label = profile.displayLabel,
            sublabel = resolveProfileSublabel(profile),
            avatarSeed = profile.profileDir.ifBlank { profile.displayLabel },
            isDefaultBrowser = false,
            selected = selectedProfileDir == profile.profileDir,
            onClick = { onSelectProfile(profile.profileDir) },
          )
        }
        item(key = "sheet-default-browser") {
          UniformChromeProfileCard(
            label = "Default Browser",
            sublabel = DEFAULT_BROWSER_SUBLABEL,
            avatarSeed = "default-browser",
            isDefaultBrowser = true,
            selected = selectedProfileDir.isBlank(),
            onClick = { onSelectProfile("") },
          )
        }
      }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(
        text = "OPEN MODE",
        style = MaterialTheme.typography.labelSmall.copy(
          fontWeight = FontWeight.SemiBold,
          letterSpacing = 0.7.sp,
        ),
        color = AexDeckColors.TextMuted,
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        WebOpenMode.entries.forEach { mode ->
          SheetSelectableChip(
            label = mode.label,
            icon = openModeIcon(mode),
            selected = selectedOpenMode == mode,
            onClick = { onSelectOpenMode(mode) },
          )
        }
      }
    }

    if (!launchError.isNullOrBlank()) {
      Text(
        text = launchError,
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.RoseError,
      )
    }

    val ctaLabel = if (selectedProfileDir.isBlank() && selectedOpenMode == WebOpenMode.NEW_TAB) {
      "Open in Default Browser"
    } else {
      "Open in Chrome"
    }

    Button(
      onClick = onConfirm,
      enabled = !isLaunching,
      modifier = Modifier
        .fillMaxWidth()
        .height(48.dp),
      shape = RoundedCornerShape(14.dp),
      colors = ButtonDefaults.buttonColors(
        containerColor = AexDeckColors.UbuntuOrange,
        contentColor = Color.White,
      ),
    ) {
      if (isLaunching) {
        CircularProgressIndicator(
          modifier = Modifier.size(18.dp),
          strokeWidth = 2.dp,
          color = Color.White,
        )
        Spacer(modifier = Modifier.width(8.dp))
      } else {
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
      }
      Text(
        text = ctaLabel,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
      )
    }
  }
}

@Composable
private fun SheetSelectableChip(
  label: String,
  icon: ImageVector,
  selected: Boolean,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier
      .height(40.dp)
      .clip(RoundedCornerShape(12.dp))
      .background(
        if (selected) AexDeckColors.AccentBlue.copy(alpha = 0.20f) else AexDeckColors.SlateBg.copy(alpha = 0.75f),
      )
      .border(
        1.dp,
        if (selected) AexDeckColors.AccentBlue.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.08f),
        RoundedCornerShape(12.dp),
      )
      .clickable(onClick = onClick)
      .padding(horizontal = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = if (selected) AexDeckColors.AccentSky else AexDeckColors.TextSecondary,
      modifier = Modifier.size(15.dp),
    )
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium.copy(
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      ),
      color = if (selected) AexDeckColors.TextPrimary else AexDeckColors.TextSecondary,
    )
  }
}

private fun openModeIcon(mode: WebOpenMode): ImageVector = when (mode) {
  WebOpenMode.NEW_TAB -> Icons.Rounded.Tab
  WebOpenMode.NEW_WINDOW -> Icons.AutoMirrored.Rounded.OpenInNew
  WebOpenMode.INCOGNITO -> Icons.Rounded.VisibilityOff
  WebOpenMode.APP -> Icons.Rounded.WebAsset
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WebLinkEditorSheetContent(
  existing: WebLink?,
  isSaving: Boolean,
  onCancel: () -> Unit,
  onSave: (title: String, rawUrl: String, category: WebCategory, badgeText: String, badgeColorHex: Long) -> String?,
) {
  var title by remember(existing?.id) { mutableStateOf(existing?.title.orEmpty()) }
  var url by remember(existing?.id) { mutableStateOf(existing?.url.orEmpty()) }
  var category by remember(existing?.id) { mutableStateOf(existing?.category ?: WebCategory.WORK) }
  var badgeText by remember(existing?.id) { mutableStateOf(existing?.badgeText.orEmpty()) }
  var badgeColorHex by remember(existing?.id) {
    mutableLongStateOf(existing?.badgeColorHex ?: WebLinkUtils.badgeColorSwatches.first())
  }
  var validationError by remember(existing?.id) { mutableStateOf<String?>(null) }

  val previewMonogram = badgeText.trim().take(2).uppercase()
    .ifBlank { WebLinkUtils.deriveMonogram(title, url) }
  val detectedBrand = remember(url) { resolveWebBrandKey(url) }

  val fieldColors = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = AexDeckColors.UbuntuCoral,
    unfocusedBorderColor = Color.White.copy(alpha = 0.14f),
    focusedTextColor = AexDeckColors.TextPrimary,
    unfocusedTextColor = AexDeckColors.TextPrimary,
    focusedLabelColor = AexDeckColors.UbuntuCoral,
    unfocusedLabelColor = AexDeckColors.TextSecondary,
    cursorColor = AexDeckColors.UbuntuCoral,
  )

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .verticalScroll(rememberScrollState())
      .padding(horizontal = 20.dp)
      .padding(bottom = 26.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      WebBrandBadge(
        url = url,
        title = title,
        badgeText = previewMonogram,
        colorHex = badgeColorHex,
        size = 46.dp,
      )
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = if (existing != null) "Edit Web Link" else "Add Web Link",
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = AexDeckColors.TextPrimary,
        )
        Text(
          text = if (detectedBrand != null) {
            "${detectedBrand.displayName} icon matched · Monogram used as fallback"
          } else {
            "Launches directly in Ubuntu Chrome"
          },
          style = MaterialTheme.typography.labelSmall,
          color = if (detectedBrand != null) AexDeckColors.AccentSky else AexDeckColors.TextSecondary,
        )
      }
    }

    OutlinedTextField(
      value = title,
      onValueChange = {
        title = it
        validationError = null
      },
      label = { Text("Title") },
      placeholder = { Text("e.g. YouTube", color = AexDeckColors.TextMuted) },
      singleLine = true,
      colors = fieldColors,
      shape = RoundedCornerShape(13.dp),
      modifier = Modifier.fillMaxWidth(),
    )

    OutlinedTextField(
      value = url,
      onValueChange = {
        url = it
        validationError = null
      },
      label = { Text("URL") },
      placeholder = { Text("https://youtube.com", color = AexDeckColors.TextMuted) },
      singleLine = true,
      colors = fieldColors,
      shape = RoundedCornerShape(13.dp),
      modifier = Modifier.fillMaxWidth(),
    )

    OutlinedTextField(
      value = badgeText,
      onValueChange = { badgeText = it.take(2).uppercase() },
      label = { Text("Monogram (optional, 1–2 chars)") },
      placeholder = { Text(previewMonogram, color = AexDeckColors.TextMuted) },
      singleLine = true,
      colors = fieldColors,
      shape = RoundedCornerShape(13.dp),
      modifier = Modifier.fillMaxWidth(),
    )

    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
      Text(
        text = "CATEGORY",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.7.sp),
        color = AexDeckColors.TextMuted,
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        WebCategory.editableCategories.forEach { cat ->
          val selected = cat == category
          Row(
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .background(if (selected) AexDeckColors.AccentBlue.copy(alpha = 0.20f) else AexDeckColors.SlateBg)
              .border(
                1.dp,
                if (selected) AexDeckColors.AccentBlue.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.08f),
                RoundedCornerShape(10.dp),
              )
              .clickable { category = cat }
              .padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Box(
              modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(webCategoryDotColor(cat)),
            )
            Text(
              text = cat.label,
              style = MaterialTheme.typography.labelMedium,
              color = if (selected) AexDeckColors.TextPrimary else AexDeckColors.TextSecondary,
            )
          }
        }
      }
    }

    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
      Text(
        text = "BADGE COLOR",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.7.sp),
        color = AexDeckColors.TextMuted,
      )
      LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(WebLinkUtils.badgeColorSwatches, key = { it }) { hex ->
          val selected = hex == badgeColorHex
          Box(
            modifier = Modifier
              .size(34.dp)
              .clip(CircleShape)
              .background(Color(hex))
              .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) Color.White else Color.White.copy(alpha = 0.16f),
                shape = CircleShape,
              )
              .clickable { badgeColorHex = hex },
            contentAlignment = Alignment.Center,
          ) {
            if (selected) {
              Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "Selected color",
                tint = Color.White,
                modifier = Modifier.size(16.dp),
              )
            }
          }
        }
      }
    }

    if (!validationError.isNullOrBlank()) {
      Text(
        text = validationError!!,
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.RoseError,
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Button(
        onClick = onCancel,
        enabled = !isSaving,
        modifier = Modifier
          .weight(1f)
          .height(46.dp),
        shape = RoundedCornerShape(13.dp),
        colors = ButtonDefaults.buttonColors(
          containerColor = AexDeckColors.SlateSurfaceHigh,
          contentColor = AexDeckColors.TextPrimary,
        ),
      ) {
        Text("Cancel")
      }
      Button(
        onClick = {
          validationError = onSave(title, url, category, badgeText, badgeColorHex)
        },
        enabled = !isSaving,
        modifier = Modifier
          .weight(1.4f)
          .height(46.dp),
        shape = RoundedCornerShape(13.dp),
        colors = ButtonDefaults.buttonColors(
          containerColor = AexDeckColors.UbuntuOrange,
          contentColor = Color.White,
        ),
      ) {
        Text(
          text = if (existing != null) "Save Changes" else "Add Link",
          fontWeight = FontWeight.SemiBold,
        )
      }
    }
  }
}
