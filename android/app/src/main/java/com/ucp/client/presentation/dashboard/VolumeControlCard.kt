package com.ucp.client.presentation.dashboard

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeMute
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SpeakerGroup
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ucp.client.domain.model.AudioState
import com.ucp.client.domain.model.VolumeState
import com.ucp.client.presentation.theme.UbuntuMonoFontFamily
import com.ucp.client.presentation.theme.UcpColors
import kotlin.math.roundToInt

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
  onToggleMicMute: () -> Unit = {},
  onOpenAudioStudio: () -> Unit = {},
) {
  val haptics = LocalHapticFeedback.current
  var isLocalDragging by remember { mutableStateOf(false) }
  var localSliderPosition by remember { mutableFloatStateOf(volumeState.displayVolume.toFloat()) }
  var lastEmittedLevel by remember { mutableIntStateOf(volumeState.displayVolume) }

  LaunchedEffect(volumeState.displayVolume, volumeState.muted, volumeState.available) {
    if (!volumeState.available) {
      isLocalDragging = false
    }
    if (!isLocalDragging) {
      localSliderPosition = volumeState.displayVolume.toFloat()
      lastEmittedLevel = volumeState.displayVolume
    }
  }

  val effectiveLevel = localSliderPosition.roundToInt().coerceIn(0, 100)
  val isMuted = effectiveLevel == 0 ||
    (!isLocalDragging && volumeState.muted && volumeState.displayVolume == effectiveLevel)

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(22.dp))
      .background(UcpColors.SlateSurface)
      .border(
        width = 1.dp,
        color = if (!volumeState.available) {
          UcpColors.RoseError.copy(alpha = 0.4f)
        } else if (isMuted) {
          UcpColors.SlateBorder
        } else {
          UcpColors.UbuntuOrange.copy(alpha = 0.35f)
        },
        shape = RoundedCornerShape(22.dp),
      )
      .padding(horizontal = 18.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Header Row: Title + Clickable Output Sink + Quick Mic Mute + Mixer
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = "System Volume",
          style = MaterialTheme.typography.titleMedium,
          color = UcpColors.TextPrimary,
        )
        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = volumeState.available, onClick = onOpenAudioStudio)
            .padding(vertical = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.SpeakerGroup,
            contentDescription = null,
            tint = UcpColors.TextMuted,
            modifier = Modifier.size(13.dp),
          )
          Text(
            text = when {
              !volumeState.available -> "Audio service unavailable"
              audioState.activeSinkDescription.isNotBlank() -> audioState.activeSinkDescription
              volumeState.sinkName.isNotBlank() -> volumeState.sinkName
              else -> "Ubuntu Audio Output"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (volumeState.available) UcpColors.TextSecondary else UcpColors.RoseError,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          if (volumeState.available) {
            Icon(
              imageVector = Icons.Rounded.ChevronRight,
              contentDescription = "Open Audio Studio",
              tint = UcpColors.TextMuted,
              modifier = Modifier.size(14.dp),
            )
          }
        }
      }

      if (volumeState.available) {
        if (audioState.synced && audioState.micAvailable) {
          val micMuted = audioState.micMuted || audioState.micVolume == 0
          Box(
            modifier = Modifier
              .size(34.dp)
              .clip(RoundedCornerShape(10.dp))
              .background(
                when {
                  micMuted -> UcpColors.RoseError.copy(alpha = 0.16f)
                  audioState.micInUse -> UcpColors.EmeraldConnected.copy(alpha = 0.16f)
                  else -> UcpColors.SlateBg
                },
              )
              .border(
                width = 1.dp,
                color = when {
                  micMuted -> UcpColors.RoseError.copy(alpha = 0.55f)
                  audioState.micInUse -> UcpColors.EmeraldConnected.copy(alpha = 0.6f)
                  else -> UcpColors.SlateBorder
                },
                shape = RoundedCornerShape(10.dp),
              )
              .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onToggleMicMute()
              },
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = if (micMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
              contentDescription = if (micMuted) "Unmute microphone" else "Mute microphone",
              tint = when {
                micMuted -> UcpColors.RoseError
                audioState.micInUse -> UcpColors.EmeraldConnected
                else -> UcpColors.TextSecondary
              },
              modifier = Modifier.size(17.dp),
            )
            if (audioState.micInUse) {
              Box(
                modifier = Modifier
                  .align(Alignment.TopEnd)
                  .padding(4.dp)
                  .size(6.dp)
                  .clip(CircleShape)
                  .background(if (micMuted) UcpColors.AmberPending else UcpColors.EmeraldConnected),
              )
            }
          }
        }

        Box(
          modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(UcpColors.SlateBg)
            .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(10.dp))
            .clickable(onClick = onOpenAudioStudio),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Tune,
            contentDescription = "Open Audio Studio",
            tint = UcpColors.TextSecondary,
            modifier = Modifier.size(17.dp),
          )
        }
      } else {
        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(UcpColors.SlateSurfaceHigh)
            .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(10.dp))
            .clickable(onClick = onRetryUnavailable)
            .padding(horizontal = 10.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.Refresh,
            contentDescription = "Retry audio sync",
            tint = UcpColors.TextPrimary,
            modifier = Modifier.size(15.dp),
          )
          Text(
            text = "Retry",
            style = MaterialTheme.typography.labelMedium,
            color = UcpColors.TextPrimary,
          )
        }
      }
    }

    // Interactive Control Row: Mute Toggle Icon Button + Real-Time 0..100 Slider
    Column(modifier = Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        val iconAccent = when {
          !volumeState.available -> UcpColors.TextMuted
          isMuted -> UcpColors.RoseError
          else -> UcpColors.UbuntuCoral
        }

        Box(
          modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(
              if (isMuted || !volumeState.available) {
                UcpColors.SlateBg
              } else {
                UcpColors.UbuntuOrange.copy(alpha = 0.16f)
              },
            )
            .border(
              width = 1.dp,
              color = if (isMuted || !volumeState.available) {
                UcpColors.SlateBorder
              } else {
                UcpColors.UbuntuOrange.copy(alpha = 0.5f)
              },
              shape = CircleShape,
            )
            .clickable(enabled = volumeState.available) {
              haptics.performHapticFeedback(HapticFeedbackType.LongPress)
              isLocalDragging = false
              onToggleMute()
            },
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = volumeIconFor(effectiveLevel, isMuted),
            contentDescription = if (isMuted) "Unmute Ubuntu audio" else "Mute Ubuntu audio",
            tint = iconAccent,
            modifier = Modifier.size(24.dp),
          )
        }

        Slider(
          value = localSliderPosition,
          onValueChange = { raw ->
            val clamped = raw.coerceIn(0f, 100f)
            val rounded = clamped.roundToInt()
            val wasDragging = isLocalDragging
            isLocalDragging = true
            localSliderPosition = clamped
            if (!wasDragging || rounded != lastEmittedLevel) {
              lastEmittedLevel = rounded
              onSliderChange(rounded)
            }
          },
          onValueChangeFinished = {
            val finalLevel = localSliderPosition.roundToInt().coerceIn(0, 100)
            localSliderPosition = finalLevel.toFloat()
            if (finalLevel != lastEmittedLevel) {
              lastEmittedLevel = finalLevel
              onSliderChange(finalLevel)
            }
            isLocalDragging = false
            onSliderChangeFinished()
          },
          valueRange = 0f..100f,
          enabled = volumeState.available,
          modifier = Modifier.weight(1f),
          colors = SliderDefaults.colors(
            thumbColor = if (isMuted) UcpColors.TextSecondary else UcpColors.UbuntuCoral,
            activeTrackColor = if (isMuted) UcpColors.SlateBorder else UcpColors.UbuntuOrange,
            inactiveTrackColor = UcpColors.SlateSurfaceHigh,
            disabledThumbColor = UcpColors.TextMuted,
            disabledActiveTrackColor = UcpColors.SlateBorder,
            disabledInactiveTrackColor = UcpColors.SlateBg,
          ),
        )

        if (volumeState.available) {
          Box(
            modifier = Modifier
              .widthIn(min = 60.dp)
              .clip(RoundedCornerShape(10.dp))
              .background(
                if (isMuted) UcpColors.SlateSurfaceHigh else UcpColors.UbuntuOrange.copy(alpha = 0.16f),
              )
              .border(
                width = 1.dp,
                color = if (isMuted) UcpColors.SlateBorder else UcpColors.UbuntuOrange.copy(alpha = 0.45f),
                shape = RoundedCornerShape(10.dp),
              )
              .padding(horizontal = 10.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = if (isMuted) "MUTED" else "$effectiveLevel%",
              style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = UbuntuMonoFontFamily,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp,
              ),
              color = if (isMuted) UcpColors.TextMuted else UcpColors.UbuntuCoral,
              maxLines = 1,
            )
          }
        }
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
          text = "Tap the icon to restore ${volumeState.lastNonZeroVolume}%, or drag slider to unmute",
          style = MaterialTheme.typography.bodySmall,
          color = UcpColors.TextMuted,
          modifier = Modifier.padding(top = 8.dp),
        )
      }
    }
  }
}
