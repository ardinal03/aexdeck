package com.aexdeck.client.presentation.dashboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeMute
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SpeakerGroup
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aexdeck.client.domain.model.AudioState
import com.aexdeck.client.domain.model.VolumeState
import com.aexdeck.client.presentation.common.AexDeckTactilePillSlider
import com.aexdeck.client.presentation.common.rememberAexDeckSteppedSliderState
import com.aexdeck.client.presentation.common.aexDeckGlassSurface
import com.aexdeck.client.presentation.theme.AexDeckColors

/**
 * Selects the volume icon matching docs/volume-control-spec.md:
 * - 0 (or muted) -> VolumeOff (Volume X)
 * - 1..33        -> VolumeMute (Volume 1 / Low)
 * - 34..66       -> VolumeDown (Volume 2 / Medium)
 * - 67..100      -> VolumeUp (Volume High)
 */
fun volumeIconFor(displayVolume: Int, muted: Boolean): ImageVector {
  val effective = if (muted) 0 else displayVolume.coerceIn(0, 100)
  return when {
    effective == 0 -> Icons.AutoMirrored.Rounded.VolumeOff
    effective <= 33 -> Icons.AutoMirrored.Rounded.VolumeMute
    effective <= 66 -> Icons.AutoMirrored.Rounded.VolumeDown
    else -> Icons.AutoMirrored.Rounded.VolumeUp
  }
}

@Composable
fun VolumeControlCard(
  volumeState: VolumeState,
  onSliderChange: (Int) -> Unit,
  onSliderChangeFinished: () -> Unit,
  onToggleMute: () -> Unit,
  onRetryUnavailable: () -> Unit,
  modifier: Modifier = Modifier,
  isDraggingVolume: Boolean = false,
  audioState: AudioState = AudioState(),
  onOpenAudioStudio: () -> Unit = {},
) {
  val haptics = LocalHapticFeedback.current
  val sliderState = rememberAexDeckSteppedSliderState(
    remoteValue = volumeState.displayVolume,
    valueRange = 0f..100f,
    step = 1,
    enabled = volumeState.available,
    resetKey = volumeState.sinkName,
  )
  val isLocalDragging = sliderState.isDragging

  val effectiveLevel = sliderState.displayValue
  val isMuted = effectiveLevel == 0 ||
    (!isLocalDragging && volumeState.muted && volumeState.displayVolume == effectiveLevel)

  val cardShape = RoundedCornerShape(22.dp)
  val cardBorderColor = when {
    !volumeState.available -> AexDeckColors.RoseError
    isLocalDragging -> AexDeckColors.AccentBlue
    else -> null
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .aexDeckGlassSurface(
        shape = cardShape,
        borderColor = cardBorderColor,
        surfaceAlpha = 0.70f,
      )
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Header Row: Output Sink (clickable -> Audio Studio) + Audio Studio squircle button
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier
          .weight(1f)
          .clip(RoundedCornerShape(10.dp))
          .clickable(enabled = volumeState.available, onClick = onOpenAudioStudio)
          .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.SpeakerGroup,
          contentDescription = null,
          tint = if (volumeState.available) AexDeckColors.AccentSky else AexDeckColors.RoseError,
          modifier = Modifier.size(15.dp),
        )
        Text(
          text = when {
            !volumeState.available -> "Audio service unavailable"
            audioState.activeSinkDescription.isNotBlank() -> audioState.activeSinkDescription
            volumeState.sinkName.isNotBlank() -> volumeState.sinkName
            else -> "Ubuntu Audio Output"
          },
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = if (volumeState.available) AexDeckColors.TextPrimary else AexDeckColors.RoseError,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        if (volumeState.available) {
          Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = "Open Audio Studio",
            tint = AexDeckColors.TextMuted,
            modifier = Modifier.size(16.dp),
          )
        }
      }

      if (volumeState.available) {
        Box(
          modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(AexDeckColors.SlateBg.copy(alpha = 0.72f))
            .clickable(onClick = onOpenAudioStudio),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Tune,
            contentDescription = "Open Audio Studio",
            tint = AexDeckColors.TextSecondary,
            modifier = Modifier.size(16.dp),
          )
        }
      } else {
        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(AexDeckColors.SlateBg.copy(alpha = 0.85f))
            .clickable(onClick = onRetryUnavailable)
            .padding(horizontal = 10.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.Refresh,
            contentDescription = "Retry audio sync",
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

    // Interactive Control Row: Dedicated Mute Squircle + Unified Tactile Pill-Slider
    Column(modifier = Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        val iconAccent = when {
          !volumeState.available -> AexDeckColors.TextMuted
          isMuted -> AexDeckColors.RoseError
          else -> AexDeckColors.AccentSky
        }

        Box(
          modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(
              when {
                !volumeState.available -> AexDeckColors.SlateBg.copy(alpha = 0.7f)
                isMuted -> AexDeckColors.RoseError.copy(alpha = 0.14f)
                else -> AexDeckColors.AccentBlue.copy(alpha = 0.16f)
              },
            )
            .clickable(enabled = volumeState.available) {
              haptics.performHapticFeedback(HapticFeedbackType.LongPress)
              sliderState.clearPending()
              onToggleMute()
            },
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = volumeIconFor(effectiveLevel, isMuted),
            contentDescription = if (isMuted) "Unmute Ubuntu audio" else "Mute Ubuntu audio",
            tint = iconAccent,
            modifier = Modifier.size(22.dp),
          )
        }

        AexDeckTactilePillSlider(
          value = sliderState.position,
          valueRange = 0f..100f,
          valueLabel = when {
            !volumeState.available -> "--"
            isMuted -> "MUTED"
            else -> "$effectiveLevel%"
          },
          enabled = volumeState.available,
          isMuted = isMuted,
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

      AnimatedVisibility(
        visible = volumeState.available &&
          isMuted &&
          !isLocalDragging &&
          !isDraggingVolume &&
          volumeState.lastNonZeroVolume > 0,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
      ) {
        Text(
          text = "Tap icon to restore ${volumeState.lastNonZeroVolume}%, or drag bar to unmute",
          style = MaterialTheme.typography.bodySmall,
          color = AexDeckColors.TextMuted,
          modifier = Modifier.padding(top = 8.dp),
        )
      }
    }
  }
}
