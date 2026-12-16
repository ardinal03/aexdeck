package com.aexdeck.client.presentation.dashboard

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aexdeck.client.domain.model.DesktopWindow
import com.aexdeck.client.domain.model.MacroTile
import com.aexdeck.client.domain.model.WindowsState
import com.aexdeck.client.presentation.apps.NativeAppIconBox
import com.aexdeck.client.presentation.common.AexDeckScrollbarOverlay
import com.aexdeck.client.presentation.common.aexDeckGlassSurface
import com.aexdeck.client.presentation.quickfocus.WindowStatusBadge
import com.aexdeck.client.presentation.theme.AexDeckColors
import com.aexdeck.client.presentation.theme.UbuntuMonoFontFamily

@Composable
internal fun QuickFocusDashboardPill(
  windowsState: WindowsState,
  appIconBytesById: Map<String, ByteArray>,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by animateFloatAsState(
    targetValue = if (isPressed) 0.97f else 1f,
    animationSpec = spring(),
    label = "quickFocusPillScale",
  )

  val focused = windowsState.focusedWindow
  val shape = RoundedCornerShape(18.dp)
  val borderColor = if (windowsState.setupRequired) {
    AexDeckColors.AmberPending.copy(alpha = 0.45f)
  } else {
    null
  }

  val primaryText = when {
    !windowsState.synced -> "Quick Focus"
    windowsState.setupRequired -> "Set up Quick Focus"
    focused != null -> focused.appName.ifBlank { focused.title }
    windowsState.windows.isEmpty() -> "No open windows"
    else -> "Quick Focus"
  }

  val secondaryText = when {
    !windowsState.synced -> "Syncing open windows..."
    windowsState.setupRequired -> "Tap to enable GNOME window bridge"
    focused != null -> {
      val baseTitle = focused.title.ifBlank { focused.monitorName.ifBlank { "Focused window" } }
      val loc = listOfNotNull(
        focused.monitorName.takeIf { it.isNotBlank() && it != baseTitle },
        if (focused.workspaceIndex >= 0) "WS ${focused.workspaceIndex + 1}" else null,
      ).joinToString(" · ")
      if (baseTitle == primaryText && loc.isNotEmpty()) loc else baseTitle
    }
    windowsState.windows.isEmpty() -> "Tap to open window switcher"
    else -> "${windowsState.windows.size} open windows"
  }

  Row(
    modifier = modifier
      .fillMaxWidth()
      .scale(scale)
      .aexDeckGlassSurface(
        shape = shape,
        accentTint = if (windowsState.setupRequired) AexDeckColors.AmberPending else null,
        borderColor = borderColor,
        surfaceAlpha = 0.68f,
      )
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
      )
      .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    if (focused != null) {
      NativeAppIconBox(
        iconId = focused.iconId,
        iconBytes = appIconBytesById[focused.iconId],
        fallbackIcon = Icons.Rounded.DesktopWindows,
        contentDescription = focused.appName,
        containerSize = 34.dp,
      )
    } else {
      Box(
        modifier = Modifier
          .size(34.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(
            if (windowsState.setupRequired) {
              AexDeckColors.AmberPending.copy(alpha = 0.16f)
            } else {
              AexDeckColors.UbuntuOrange.copy(alpha = 0.16f)
            },
          ),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.DesktopWindows,
          contentDescription = null,
          tint = if (windowsState.setupRequired) AexDeckColors.AmberPending else AexDeckColors.UbuntuCoral,
          modifier = Modifier.size(18.dp),
        )
      }
    }

    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (focused != null) {
          Box(
            modifier = Modifier
              .size(6.dp)
              .clip(CircleShape)
              .background(AexDeckColors.EmeraldConnected),
          )
        }
        Text(
          text = primaryText,
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Text(
        text = secondaryText,
        style = MaterialTheme.typography.labelSmall,
        color = if (windowsState.setupRequired) AexDeckColors.AmberPending else AexDeckColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    if (windowsState.setupRequired) {
      Text(
        text = "Setup",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        color = AexDeckColors.AmberPending,
        modifier = Modifier
          .clip(CircleShape)
          .background(AexDeckColors.AmberPending.copy(alpha = 0.16f))
          .padding(horizontal = 8.dp, vertical = 3.dp),
      )
    } else if (windowsState.synced && windowsState.windows.isNotEmpty()) {
      Text(
        text = "${windowsState.windows.size} open",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        fontFamily = UbuntuMonoFontFamily,
        color = AexDeckColors.EmeraldConnected,
        modifier = Modifier
          .clip(CircleShape)
          .background(AexDeckColors.EmeraldConnected.copy(alpha = 0.15f))
          .padding(horizontal = 8.dp, vertical = 3.dp),
      )
    }

    Icon(
      imageVector = Icons.Rounded.ChevronRight,
      contentDescription = "Open Quick Focus",
      tint = AexDeckColors.TextMuted,
      modifier = Modifier.size(18.dp),
    )
  }
}

@Composable
internal fun PinnedAppRunningIndicator(
  runningCount: Int,
  isAnyFocused: Boolean,
  modifier: Modifier = Modifier,
) {
  if (runningCount <= 0) return
  val activeColor = if (isAnyFocused) AexDeckColors.EmeraldConnected else AexDeckColors.UbuntuCoral
  Row(
    modifier = modifier,
    horizontalArrangement = Arrangement.spacedBy(3.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    val dotCount = runningCount.coerceAtMost(3)
    repeat(dotCount) {
      Box(
        modifier = Modifier
          .size(width = if (dotCount == 1) 12.dp else 5.dp, height = 4.dp)
          .clip(CircleShape)
          .background(activeColor),
      )
    }
    if (runningCount > 3) {
      Text(
        text = "$runningCount",
        style = MaterialTheme.typography.labelSmall,
        fontFamily = UbuntuMonoFontFamily,
        color = activeColor,
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppWindowsPickerBottomSheet(
  tile: MacroTile,
  windows: List<DesktopWindow>,
  appIconBytes: ByteArray?,
  isExecuting: Boolean,
  onFocusWindow: (DesktopWindow) -> Unit,
  onOpenNewWindow: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val listState = rememberLazyListState()
  val haptics = LocalHapticFeedback.current

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = AexDeckColors.SlateSurface,
    contentColor = AexDeckColors.TextPrimary,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 20.dp)
        .padding(bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        NativeAppIconBox(
          iconId = tile.iconId,
          iconBytes = appIconBytes,
          fallbackIcon = Icons.Rounded.DesktopWindows,
          contentDescription = tile.title,
          containerSize = 38.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = tile.title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = AexDeckColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = if (windows.size == 1) "1 open window" else "${windows.size} open windows",
            style = MaterialTheme.typography.labelSmall,
            color = AexDeckColors.TextSecondary,
          )
        }
      }

      Box(
        modifier = Modifier
          .fillMaxWidth()
          .widthIn(max = 600.dp)
          .heightIn(max = 340.dp),
      ) {
        LazyColumn(
          state = listState,
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(windows, key = { it.id }) { window ->
            val subtitle = buildList {
              if (window.monitorName.isNotBlank()) add(window.monitorName)
              if (window.workspaceIndex >= 0) add("WS ${window.workspaceIndex + 1}")
            }.joinToString(" · ")
            val itemShape = RoundedCornerShape(14.dp)
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(itemShape)
                .background(
                  if (window.focused) AexDeckColors.EmeraldConnected.copy(alpha = 0.10f)
                  else AexDeckColors.SlateBg.copy(alpha = 0.72f),
                )
                .border(
                  width = 1.dp,
                  color = if (window.focused) AexDeckColors.EmeraldConnected.copy(alpha = 0.45f)
                  else Color.White.copy(alpha = 0.06f),
                  shape = itemShape,
                )
                .clickable(enabled = !isExecuting) {
                  haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                  onFocusWindow(window)
                }
                .padding(horizontal = 14.dp, vertical = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                  text = window.title.ifBlank { tile.title },
                  style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                  color = AexDeckColors.TextPrimary,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotEmpty()) {
                  Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = AexDeckColors.TextSecondary,
                    maxLines = 1,
                  )
                }
              }
              when {
                window.focused -> WindowStatusBadge(text = "Focused", color = AexDeckColors.EmeraldConnected)
                window.demandsAttention -> WindowStatusBadge(text = "Attention", color = AexDeckColors.AmberPending)
                window.minimized -> WindowStatusBadge(text = "Minimized", color = AexDeckColors.TextMuted)
              }
            }
          }
        }
        AexDeckScrollbarOverlay(
          listState = listState,
          modifier = Modifier.align(Alignment.CenterEnd),
        )
      }

      Spacer(modifier = Modifier.size(2.dp))

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(14.dp))
          .background(AexDeckColors.UbuntuOrange.copy(alpha = 0.18f))
          .border(1.dp, AexDeckColors.UbuntuCoral.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
          .clickable(enabled = !isExecuting) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onOpenNewWindow()
          }
          .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          imageVector = Icons.Rounded.Add,
          contentDescription = null,
          tint = AexDeckColors.UbuntuCoral,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.size(6.dp))
        Text(
          text = "Open New Window",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.UbuntuCoral,
        )
      }
    }
  }
}
