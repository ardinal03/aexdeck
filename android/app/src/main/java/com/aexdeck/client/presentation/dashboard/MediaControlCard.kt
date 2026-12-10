package com.aexdeck.client.presentation.dashboard

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.aexdeck.client.domain.model.MediaPlaybackStatus
import com.aexdeck.client.domain.model.MediaState
import com.aexdeck.client.presentation.common.aexDeckGlassSurface
import com.aexdeck.client.presentation.theme.UbuntuMonoFontFamily
import com.aexdeck.client.presentation.theme.AexDeckColors

@Composable
fun MediaControlCard(
  mediaState: MediaState,
  artworkBytes: ByteArray?,
  artworkBytesId: String,
  failedArtworkId: String = "",
  pendingSeekSeconds: Int,
  seekPulseKey: Int,
  onTogglePlayPause: () -> Unit,
  onPrevious: () -> Unit,
  onNext: () -> Unit,
  onRewind10s: () -> Unit,
  onForward10s: () -> Unit,
  onSelectPlayer: (String) -> Unit,
  onArtworkUrlLoadFailed: (String) -> Unit,
  onRetryUnavailable: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val isActive = mediaState.available && mediaState.hasActivePlayer
  val cardShape = RoundedCornerShape(if (isActive) 22.dp else 18.dp)
  val surfaceModifier = if (isActive) {
    Modifier.aexDeckGlassSurface(
      shape = cardShape,
      accentTint = if (mediaState.isPlaying) AexDeckColors.AccentBlue else null,
      borderColor = if (mediaState.isPlaying) AexDeckColors.AccentBlue else null,
      surfaceAlpha = 0.68f,
    )
  } else {
    val simpleBorder = if (!mediaState.available) {
      AexDeckColors.RoseError.copy(alpha = 0.36f)
    } else {
      Color.White.copy(alpha = 0.06f)
    }
    Modifier
      .clip(cardShape)
      .background(AexDeckColors.SlateSurface)
      .border(width = 1.dp, color = simpleBorder, shape = cardShape)
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .then(surfaceModifier)
      .animateContentSize()
      .padding(
        horizontal = 16.dp,
        vertical = if (isActive) 14.dp else 11.dp,
      ),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    when {
      !mediaState.available -> {
        MediaUnavailableRow(onRetry = onRetryUnavailable)
      }
      !mediaState.hasActivePlayer -> {
        MediaEmptyRow()
      }
      else -> {
        ActiveMediaContent(
          mediaState = mediaState,
          artworkBytes = artworkBytes,
          artworkBytesId = artworkBytesId,
          failedArtworkId = failedArtworkId,
          pendingSeekSeconds = pendingSeekSeconds,
          seekPulseKey = seekPulseKey,
          onTogglePlayPause = onTogglePlayPause,
          onPrevious = onPrevious,
          onNext = onNext,
          onRewind10s = onRewind10s,
          onForward10s = onForward10s,
          onSelectPlayer = onSelectPlayer,
          onArtworkUrlLoadFailed = onArtworkUrlLoadFailed,
        )
      }
    }
  }
}

@Composable
private fun MediaEmptyRow() {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Box(
      modifier = Modifier
        .size(32.dp)
        .clip(RoundedCornerShape(10.dp))
        .background(AexDeckColors.SlateBg.copy(alpha = 0.75f)),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Rounded.MusicNote,
        contentDescription = null,
        tint = AexDeckColors.TextMuted,
        modifier = Modifier.size(16.dp),
      )
    }
    Text(
      text = "No media playing",
      style = MaterialTheme.typography.bodyMedium,
      color = AexDeckColors.TextSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    Text(
      text = "Idle",
      style = MaterialTheme.typography.labelSmall,
      color = AexDeckColors.TextMuted,
      modifier = Modifier
        .clip(CircleShape)
        .background(AexDeckColors.SlateBg.copy(alpha = 0.65f))
        .padding(horizontal = 8.dp, vertical = 3.dp),
    )
  }
}

@Composable
private fun MediaUnavailableRow(onRetry: () -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Box(
      modifier = Modifier
        .size(32.dp)
        .clip(RoundedCornerShape(10.dp))
        .background(AexDeckColors.RoseError.copy(alpha = 0.12f)),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Rounded.MusicNote,
        contentDescription = null,
        tint = AexDeckColors.RoseError,
        modifier = Modifier.size(16.dp),
      )
    }

    Text(
      text = "Media session unavailable",
      style = MaterialTheme.typography.bodySmall,
      color = AexDeckColors.RoseError,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )

    Row(
      modifier = Modifier
        .clip(RoundedCornerShape(10.dp))
        .background(AexDeckColors.SlateBg.copy(alpha = 0.85f))
        .clickable(onClick = onRetry)
        .padding(horizontal = 10.dp, vertical = 5.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Icon(
        imageVector = Icons.Rounded.Refresh,
        contentDescription = "Retry media sync",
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

@Composable
private fun ActiveMediaContent(
  mediaState: MediaState,
  artworkBytes: ByteArray?,
  artworkBytesId: String,
  failedArtworkId: String,
  pendingSeekSeconds: Int,
  seekPulseKey: Int,
  onTogglePlayPause: () -> Unit,
  onPrevious: () -> Unit,
  onNext: () -> Unit,
  onRewind10s: () -> Unit,
  onForward10s: () -> Unit,
  onSelectPlayer: (String) -> Unit,
  onArtworkUrlLoadFailed: (String) -> Unit,
) {
  val haptics = LocalHapticFeedback.current

  // Row 1: Album Artwork (with pooled seek overlay) + Title/Artist + Source/Switcher Chip on right
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    MediaArtworkThumbnail(
      artworkId = mediaState.artworkId,
      artworkUrl = mediaState.artworkUrl,
      artworkInline = mediaState.artworkInline,
      artworkBytes = artworkBytes,
      artworkBytesId = artworkBytesId,
      failedArtworkId = failedArtworkId,
      pendingSeekSeconds = pendingSeekSeconds,
      seekPulseKey = seekPulseKey,
      onUrlLoadFailed = onArtworkUrlLoadFailed,
    )

    val displayTitle = mediaState.title.ifBlank {
      mediaState.playerName.ifBlank { "Unknown media" }
    }
    val displaySubtitle = when {
      mediaState.artist.isNotBlank() -> mediaState.artist
      mediaState.album.isNotBlank() -> mediaState.album
      mediaState.playerName.isNotBlank() && mediaState.playerName != displayTitle -> mediaState.playerName
      else -> when (mediaState.playbackStatus) {
        MediaPlaybackStatus.PLAYING -> "Playing"
        MediaPlaybackStatus.PAUSED -> "Paused"
        MediaPlaybackStatus.STOPPED -> "Stopped"
      }
    }

    AnimatedContent(
      targetState = displayTitle to displaySubtitle,
      transitionSpec = {
        fadeIn(animationSpec = tween(240)) togetherWith fadeOut(animationSpec = tween(180))
      },
      modifier = Modifier.weight(1f),
      label = "media-metadata-crossfade",
    ) { (titleText, subtitleText) ->
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = titleText,
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = subtitleText,
          style = MaterialTheme.typography.bodySmall,
          color = AexDeckColors.TextSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    PlayerSourceBadge(
      mediaState = mediaState,
      onSelectPlayer = onSelectPlayer,
    )
  }

  // Row 2: Compact Playback Controls (hide -10s/+10s when CanSeek = false)
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(AexDeckColors.SlateBg.copy(alpha = 0.45f))
      .padding(horizontal = 6.dp, vertical = 6.dp),
    horizontalArrangement = Arrangement.SpaceEvenly,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    MediaActionButton(
      icon = Icons.Rounded.SkipPrevious,
      contentDescription = "Previous track",
      enabled = mediaState.canGoPrevious,
      onClick = {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onPrevious()
      },
    )

    AnimatedVisibility(
      visible = mediaState.canSeek,
      enter = fadeIn(tween(200)) + expandHorizontally(),
      exit = fadeOut(tween(160)) + shrinkHorizontally(),
    ) {
      MediaActionButton(
        icon = Icons.Rounded.Replay10,
        contentDescription = "Rewind 10 seconds",
        enabled = true,
        onClick = {
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onRewind10s()
        },
      )
    }

    val playPauseEnabled = mediaState.canTogglePlayPause
    Box(
      modifier = Modifier
        .size(46.dp)
        .clip(CircleShape)
        .background(
          if (playPauseEnabled) {
            Brush.linearGradient(
              colors = listOf(AexDeckColors.UbuntuOrange, AexDeckColors.UbuntuCoral),
            )
          } else {
            Brush.linearGradient(
              colors = listOf(AexDeckColors.SlateSurfaceHigh, AexDeckColors.SlateSurfaceHigh),
            )
          },
        )
        .clickable(enabled = playPauseEnabled) {
          haptics.performHapticFeedback(HapticFeedbackType.LongPress)
          onTogglePlayPause()
        }
        .alpha(if (playPauseEnabled) 1f else 0.45f),
      contentAlignment = Alignment.Center,
    ) {
      AnimatedContent(
        targetState = mediaState.isPlaying,
        transitionSpec = {
          (fadeIn(tween(180)) + scaleIn(initialScale = 0.85f, animationSpec = tween(180))) togetherWith
            (fadeOut(tween(140)) + scaleOut(targetScale = 0.85f, animationSpec = tween(140)))
        },
        label = "media-play-pause-crossfade",
      ) { playing ->
        Icon(
          imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
          contentDescription = if (playing) "Pause" else "Play",
          tint = Color.White,
          modifier = Modifier.size(26.dp),
        )
      }
    }

    AnimatedVisibility(
      visible = mediaState.canSeek,
      enter = fadeIn(tween(200)) + expandHorizontally(),
      exit = fadeOut(tween(160)) + shrinkHorizontally(),
    ) {
      MediaActionButton(
        icon = Icons.Rounded.Forward10,
        contentDescription = "Forward 10 seconds",
        enabled = true,
        onClick = {
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onForward10s()
        },
      )
    }

    MediaActionButton(
      icon = Icons.Rounded.SkipNext,
      contentDescription = "Next track",
      enabled = mediaState.canGoNext,
      onClick = {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onNext()
      },
    )
  }
}

@Composable
private fun MediaArtworkThumbnail(
  artworkId: String,
  artworkUrl: String,
  artworkInline: Boolean,
  artworkBytes: ByteArray?,
  artworkBytesId: String,
  failedArtworkId: String,
  pendingSeekSeconds: Int,
  seekPulseKey: Int,
  onUrlLoadFailed: (String) -> Unit,
) {
  val context = LocalContext.current
  val isArtworkFailed = artworkId.isNotBlank() && artworkId == failedArtworkId
  val hasMatchingBytes = artworkBytes != null && artworkBytes.isNotEmpty() && artworkBytesId == artworkId && artworkId.isNotBlank()
  val directModel: Any? = when {
    isArtworkFailed -> null
    hasMatchingBytes -> artworkBytes
    !artworkInline && artworkUrl.isNotBlank() -> artworkUrl
    else -> null
  }
  var lastArtworkModel by remember { mutableStateOf<Any?>(null) }
  var lastDisplayedPainter by remember { mutableStateOf<Painter?>(null) }
  LaunchedEffect(artworkId, directModel, isArtworkFailed) {
    if (artworkId.isBlank() || isArtworkFailed) {
      lastArtworkModel = null
      lastDisplayedPainter = null
    } else if (directModel != null) {
      lastArtworkModel = directModel
    }
  }
  val effectiveModel = if (isArtworkFailed) {
    null
  } else {
    directModel ?: if (artworkId.isNotBlank()) lastArtworkModel else null
  }

  val isSeekOverlayVisible = pendingSeekSeconds != 0
  val lastDisplayedDelta = remember { mutableStateOf("") }
  if (isSeekOverlayVisible) {
    lastDisplayedDelta.value = if (pendingSeekSeconds > 0) "+${pendingSeekSeconds}s" else "${pendingSeekSeconds}s"
  }
  val popScale = remember { Animatable(1f) }
  LaunchedEffect(seekPulseKey) {
    if (pendingSeekSeconds != 0) {
      popScale.snapTo(1.18f)
      popScale.animateTo(
        targetValue = 1f,
        animationSpec = spring(
          dampingRatio = Spring.DampingRatioMediumBouncy,
          stiffness = Spring.StiffnessMedium,
        ),
      )
    }
  }

  val shape = RoundedCornerShape(15.dp)
  Box(
    modifier = Modifier
      .size(58.dp)
      .clip(shape)
      .background(AexDeckColors.SlateBg)
      .border(
        width = 1.dp,
        color = if (isSeekOverlayVisible) AexDeckColors.UbuntuCoral.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.08f),
        shape = shape,
      ),
    contentAlignment = Alignment.Center,
  ) {
    if (effectiveModel != null) {
      val imageRequest = remember(effectiveModel, context) {
        ImageRequest.Builder(context)
          .data(effectiveModel)
          .crossfade(260)
          .build()
      }
      SubcomposeAsyncImage(
        model = imageRequest,
        contentDescription = "Album artwork",
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
        onSuccess = { success ->
          lastDisplayedPainter = success.painter
        },
        onError = {
          if (!artworkInline && artworkId.isNotBlank() && !hasMatchingBytes) {
            onUrlLoadFailed(artworkId)
          }
        },
        loading = {
          val previous = lastDisplayedPainter
          if (previous != null) {
            Image(
              painter = previous,
              contentDescription = null,
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize(),
            )
          } else {
            DefaultArtworkFallback()
          }
        },
        error = {
          val previous = lastDisplayedPainter
          if (previous != null && !artworkInline && artworkId.isNotBlank() && !hasMatchingBytes) {
            Image(
              painter = previous,
              contentDescription = null,
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize(),
            )
          } else {
            DefaultArtworkFallback()
          }
        },
      )
    } else {
      DefaultArtworkFallback()
    }

    AnimatedVisibility(
      visible = isSeekOverlayVisible,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier.fillMaxSize(),
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(Color.Black.copy(alpha = 0.74f)),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = lastDisplayedDelta.value,
          style = MaterialTheme.typography.labelMedium.copy(
            fontFamily = UbuntuMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
          ),
          color = AexDeckColors.UbuntuCoral,
          maxLines = 1,
          modifier = Modifier.scale(popScale.value),
        )
      }
    }
  }
}

@Composable
private fun DefaultArtworkFallback() {
  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(AexDeckColors.SlateSurfaceHigh),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = Icons.Rounded.MusicNote,
      contentDescription = null,
      tint = AexDeckColors.UbuntuCoral,
      modifier = Modifier.size(22.dp),
    )
  }
}

@Composable
private fun PlayerSourceBadge(
  mediaState: MediaState,
  onSelectPlayer: (String) -> Unit,
) {
  val hasMultiple = mediaState.players.size > 1
  var menuExpanded by remember { mutableStateOf(false) }

  LaunchedEffect(hasMultiple) {
    if (!hasMultiple) menuExpanded = false
  }

  val statusDotColor = when (mediaState.playbackStatus) {
    MediaPlaybackStatus.PLAYING -> AexDeckColors.EmeraldConnected
    MediaPlaybackStatus.PAUSED -> AexDeckColors.AmberPending
    MediaPlaybackStatus.STOPPED -> AexDeckColors.TextMuted
  }
  val label = mediaState.playerName.ifBlank { "Media" }

  Box {
    Row(
      modifier = Modifier
        .clip(CircleShape)
        .background(AexDeckColors.SlateBg.copy(alpha = 0.72f))
        .then(
          if (hasMultiple) {
            Modifier
              .border(1.dp, AexDeckColors.UbuntuOrange.copy(alpha = 0.35f), CircleShape)
              .clickable { menuExpanded = true }
          } else {
            Modifier
          },
        )
        .padding(horizontal = 8.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Box(
        modifier = Modifier
          .size(6.dp)
          .clip(CircleShape)
          .background(statusDotColor),
      )
      Text(
        text = if (hasMultiple) "$label · ${mediaState.players.size}" else label,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
        color = AexDeckColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 112.dp),
      )
      if (hasMultiple) {
        Icon(
          imageVector = Icons.Rounded.KeyboardArrowDown,
          contentDescription = "Switch media player",
          tint = AexDeckColors.TextSecondary,
          modifier = Modifier.size(14.dp),
        )
      }
    }

    if (hasMultiple) {
      DropdownMenu(
        expanded = menuExpanded,
        onDismissRequest = { menuExpanded = false },
        modifier = Modifier.background(AexDeckColors.SlateSurfaceHigh),
      ) {
        mediaState.players.forEach { player ->
          val isSelected = player.playerId == mediaState.playerId
          val pDotColor = when (player.playbackStatus) {
            MediaPlaybackStatus.PLAYING -> AexDeckColors.EmeraldConnected
            MediaPlaybackStatus.PAUSED -> AexDeckColors.AmberPending
            MediaPlaybackStatus.STOPPED -> AexDeckColors.TextMuted
          }
          DropdownMenuItem(
            text = {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Box(
                  modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(pDotColor),
                )
                Text(
                  text = player.playerName.ifBlank { "Media Player" },
                  style = MaterialTheme.typography.bodyMedium,
                  color = if (isSelected) AexDeckColors.TextPrimary else AexDeckColors.TextSecondary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            },
            trailingIcon = if (isSelected) {
              {
                Icon(
                  imageVector = Icons.Rounded.Check,
                  contentDescription = "Selected",
                  tint = AexDeckColors.UbuntuCoral,
                  modifier = Modifier.size(16.dp),
                )
              }
            } else {
              null
            },
            onClick = {
              menuExpanded = false
              onSelectPlayer(player.playerId)
            },
          )
        }
      }
    }
  }
}

@Composable
private fun MediaActionButton(
  icon: ImageVector,
  contentDescription: String,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  Box(
    modifier = Modifier
      .size(40.dp)
      .clip(CircleShape)
      .clickable(enabled = enabled, onClick = onClick)
      .alpha(if (enabled) 1f else 0.30f),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = if (enabled) AexDeckColors.TextPrimary else AexDeckColors.TextMuted,
      modifier = Modifier.size(23.dp),
    )
  }
}
