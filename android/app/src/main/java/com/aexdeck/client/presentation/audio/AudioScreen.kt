package com.aexdeck.client.presentation.audio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aexdeck.client.domain.model.AudioAppStream
import com.aexdeck.client.domain.model.AudioSink
import com.aexdeck.client.domain.model.AudioSource
import com.aexdeck.client.domain.model.AudioState
import com.aexdeck.client.presentation.common.AexDeckFloatingBannerHost
import com.aexdeck.client.presentation.common.AexDeckScrollbarOverlay
import com.aexdeck.client.presentation.common.AexDeckTactilePillSlider
import com.aexdeck.client.presentation.common.rememberAexDeckSteppedSliderState
import com.aexdeck.client.presentation.common.aexDeckAmbientBackdrop
import com.aexdeck.client.presentation.common.aexDeckGlassSurface
import com.aexdeck.client.presentation.dashboard.volumeIconFor
import com.aexdeck.client.presentation.theme.UbuntuMonoFontFamily
import com.aexdeck.client.presentation.theme.AexDeckColors

fun audioOutputIconFor(deviceType: String): ImageVector = when (deviceType.lowercase()) {
  "bluetooth" -> Icons.Rounded.BluetoothAudio
  "headphones" -> Icons.Rounded.Headphones
  "usb" -> Icons.Rounded.Usb
  "hdmi" -> Icons.Rounded.Monitor
  else -> Icons.Rounded.Speaker
}

fun audioInputIconFor(deviceType: String): ImageVector = when (deviceType.lowercase()) {
  "bluetooth" -> Icons.Rounded.BluetoothAudio
  "usb" -> Icons.Rounded.Usb
  else -> Icons.Rounded.Mic
}

@Composable
fun AudioScreen(
  windowWidthSizeClass: WindowWidthSizeClass,
  onNavigateBack: () -> Unit,
  viewModel: AudioViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()

  Box(
    modifier = Modifier
      .fillMaxSize()
      .aexDeckAmbientBackdrop(),
  ) {
    Scaffold(
      containerColor = Color.Transparent,
      topBar = {
        AudioTopBar(
          audioState = state.audioState,
          isRefreshing = state.isRefreshing,
          onNavigateBack = onNavigateBack,
          onRefresh = viewModel::refresh,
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

        if (isSideBySideLayout) {
          val leftScrollState = rememberScrollState()
          val rightScrollState = rememberScrollState()
          Row(
            modifier = Modifier
              .fillMaxSize()
              .padding(bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Box(
              modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            ) {
              Column(
                modifier = Modifier
                  .fillMaxSize()
                  .verticalScroll(leftScrollState)
                  .padding(start = 18.dp, end = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
              ) {
                OutputSection(
                  state = state,
                  onToggleOutputMute = viewModel::toggleOutputMute,
                  onOutputVolumeChange = viewModel::onOutputVolumeChange,
                  onOutputVolumeFinished = viewModel::onOutputVolumeChangeFinished,
                  onSelectSink = viewModel::selectOutputSink,
                )
                MicrophoneSection(
                  audioState = state.audioState,
                  isRefreshing = state.isRefreshing,
                  switchingSourceName = state.switchingSourceName,
                  onToggleMicMute = viewModel::toggleMicMute,
                  onMicVolumeChange = viewModel::onMicVolumeChange,
                  onMicVolumeFinished = viewModel::onMicVolumeChangeFinished,
                  onSelectSource = viewModel::selectInputSource,
                )
              }
              AexDeckScrollbarOverlay(
                scrollState = leftScrollState,
                modifier = Modifier.align(Alignment.CenterEnd),
              )
            }

            Box(
              modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            ) {
              Column(
                modifier = Modifier
                  .fillMaxSize()
                  .verticalScroll(rightScrollState)
                  .padding(start = 6.dp, end = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
              ) {
                AppMixerSection(
                  streams = state.audioState.appStreams,
                  sinks = state.audioState.sinks,
                  movingStreamIds = state.movingStreamIds,
                  onAppVolumeChange = viewModel::onAppVolumeChange,
                  onAppVolumeFinished = viewModel::onAppVolumeChangeFinished,
                  onToggleAppMute = viewModel::toggleAppMute,
                  onMoveAppToSink = viewModel::moveAppToSink,
                )
              }
              AexDeckScrollbarOverlay(
                scrollState = rightScrollState,
                modifier = Modifier.align(Alignment.CenterEnd),
              )
            }
          }
        } else {
          val portraitScrollState = rememberScrollState()
          Box(modifier = Modifier.fillMaxSize()) {
            Column(
              modifier = Modifier
                .fillMaxSize()
                .verticalScroll(portraitScrollState)
                .padding(start = 18.dp, end = 18.dp, bottom = 18.dp),
              verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
              OutputSection(
                state = state,
                onToggleOutputMute = viewModel::toggleOutputMute,
                onOutputVolumeChange = viewModel::onOutputVolumeChange,
                onOutputVolumeFinished = viewModel::onOutputVolumeChangeFinished,
                onSelectSink = viewModel::selectOutputSink,
              )
              MicrophoneSection(
                audioState = state.audioState,
                isRefreshing = state.isRefreshing,
                switchingSourceName = state.switchingSourceName,
                onToggleMicMute = viewModel::toggleMicMute,
                onMicVolumeChange = viewModel::onMicVolumeChange,
                onMicVolumeFinished = viewModel::onMicVolumeChangeFinished,
                onSelectSource = viewModel::selectInputSource,
              )
              AppMixerSection(
                streams = state.audioState.appStreams,
                sinks = state.audioState.sinks,
                movingStreamIds = state.movingStreamIds,
                onAppVolumeChange = viewModel::onAppVolumeChange,
                onAppVolumeFinished = viewModel::onAppVolumeChangeFinished,
                onToggleAppMute = viewModel::toggleAppMute,
                onMoveAppToSink = viewModel::moveAppToSink,
              )
            }
            AexDeckScrollbarOverlay(
              scrollState = portraitScrollState,
              modifier = Modifier.align(Alignment.CenterEnd),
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
private fun AudioTopBar(
  audioState: AudioState,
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
        text = "Audio Studio",
        style = MaterialTheme.typography.headlineSmall,
        color = AexDeckColors.TextPrimary,
      )
      val subtitle = if (audioState.synced) {
        "${audioState.sinks.size} outputs · ${audioState.appStreams.size} active apps"
      } else {
        "PipeWire mixer & mic control"
      }
      Text(
        text = subtitle,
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
          contentDescription = "Refresh audio state",
          tint = AexDeckColors.TextPrimary,
          modifier = Modifier.size(19.dp),
        )
      }
    }
  }
}

@Composable
private fun OutputSection(
  state: AudioUiState,
  onToggleOutputMute: () -> Unit,
  onOutputVolumeChange: (Int) -> Unit,
  onOutputVolumeFinished: (Int) -> Unit,
  onSelectSink: (AudioSink) -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  val sinks = state.audioState.sinks
  val hasOutput = state.hasControllableOutput
  val sliderState = rememberAexDeckSteppedSliderState(
    remoteValue = state.effectiveOutputVolume,
    valueRange = 0f..100f,
    step = 1,
    enabled = hasOutput,
    resetKey = state.audioState.defaultSinkName,
  )

  val level = sliderState.displayValue
  val isMuted = level == 0 || (!sliderState.isDragging && state.isOutputMuted)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .aexDeckGlassSurface(
        shape = RoundedCornerShape(20.dp),
        borderColor = if (hasOutput && isMuted) AexDeckColors.RoseError else null,
        surfaceAlpha = 0.72f,
      )
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = "OUTPUT",
          style = MaterialTheme.typography.labelSmall,
          color = AexDeckColors.TextMuted,
        )
        if (state.activeOutputLabel.isNotBlank()) {
          Text(
            text = state.activeOutputLabel,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = AexDeckColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      if (sinks.size > 1) {
        Text(
          text = "Moves active apps",
          style = MaterialTheme.typography.labelSmall,
          color = AexDeckColors.TextMuted,
          modifier = Modifier.padding(start = 10.dp),
        )
      }
    }

    if (!hasOutput) {
      val emptyText = when {
        state.isRefreshing || (!state.audioState.synced && !state.volumeState.synced) -> "Syncing audio..."
        !state.audioState.available && !state.volumeState.available -> "Audio service unavailable"
        else -> "No audio output devices found"
      }
      Text(
        text = emptyText,
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextSecondary,
      )
    } else {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Box(
          modifier = Modifier
            .size(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (isMuted) AexDeckColors.RoseError.copy(alpha = 0.16f) else AexDeckColors.AccentBlue.copy(alpha = 0.16f))
            .clickable {
              haptics.performHapticFeedback(HapticFeedbackType.LongPress)
              sliderState.clearPending()
              onToggleOutputMute()
            },
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = volumeIconFor(displayVolume = level, muted = isMuted),
            contentDescription = if (isMuted) "Unmute output" else "Mute output",
            tint = if (isMuted) AexDeckColors.RoseError else AexDeckColors.AccentSky,
            modifier = Modifier.size(21.dp),
          )
        }

        AexDeckTactilePillSlider(
          value = sliderState.position,
          valueRange = 0f..100f,
          valueLabel = if (isMuted) "MUTED" else "$level%",
          isMuted = isMuted,
          height = 46.dp,
          cornerRadius = 14.dp,
          onDragStateChanged = sliderState::onDragStateChanged,
          onValueChange = { raw ->
            sliderState.onRawValueChange(raw, onOutputVolumeChange)
          },
          onValueChangeFinished = { raw ->
            sliderState.onRawValueChangeFinished(
              raw = raw,
              onStepChange = onOutputVolumeChange,
              onStepFinished = onOutputVolumeFinished,
            )
          },
          modifier = Modifier.weight(1f),
        )
      }

      if (sinks.size > 1) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          sinks.forEach { sink ->
            key(sink.name) {
              val isSwitching = state.switchingSinkName == sink.name
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(12.dp))
                  .background(if (sink.isDefault) AexDeckColors.UbuntuOrange.copy(alpha = 0.12f) else AexDeckColors.SlateBg)
                  .border(
                    width = 1.dp,
                    color = if (sink.isDefault) AexDeckColors.UbuntuOrange.copy(alpha = 0.55f) else AexDeckColors.SlateBorder,
                    shape = RoundedCornerShape(12.dp),
                  )
                  .clickable(enabled = !sink.isDefault && state.switchingSinkName == null) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onSelectSink(sink)
                  }
                  .padding(horizontal = 11.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
              ) {
                Icon(
                  imageVector = audioOutputIconFor(sink.deviceType),
                  contentDescription = null,
                  tint = if (sink.isDefault) AexDeckColors.UbuntuCoral else AexDeckColors.TextMuted,
                  modifier = Modifier.size(17.dp),
                )
                Text(
                  text = sink.description,
                  style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = if (sink.isDefault) FontWeight.SemiBold else FontWeight.Normal,
                  ),
                  color = AexDeckColors.TextPrimary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                Text(
                  text = if (sink.muted) "Muted" else "${sink.volume}%",
                  style = MaterialTheme.typography.labelSmall,
                  fontFamily = UbuntuMonoFontFamily,
                  color = if (sink.isDefault) AexDeckColors.UbuntuCoral else AexDeckColors.TextMuted,
                )
                if (isSwitching) {
                  CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    color = AexDeckColors.UbuntuCoral,
                    strokeWidth = 2.dp,
                  )
                } else if (sink.isDefault) {
                  Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Active output",
                    tint = AexDeckColors.UbuntuCoral,
                    modifier = Modifier.size(16.dp),
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun MicrophoneSection(
  audioState: AudioState,
  isRefreshing: Boolean,
  switchingSourceName: String?,
  onToggleMicMute: () -> Unit,
  onMicVolumeChange: (Int) -> Unit,
  onMicVolumeFinished: (Int) -> Unit,
  onSelectSource: (AudioSource) -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  val sliderState = rememberAexDeckSteppedSliderState(
    remoteValue = audioState.effectiveMicVolume,
    valueRange = 0f..100f,
    step = 1,
    enabled = audioState.micAvailable,
    resetKey = audioState.defaultSourceName,
  )

  val level = sliderState.displayValue
  val isMuted = level == 0 || (!sliderState.isDragging && audioState.micMuted)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .aexDeckGlassSurface(
        shape = RoundedCornerShape(20.dp),
        borderColor = when {
          audioState.micInUse && !isMuted -> AexDeckColors.EmeraldConnected
          isMuted && audioState.micAvailable -> AexDeckColors.RoseError
          else -> null
        },
        surfaceAlpha = 0.72f,
      )
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = "MICROPHONE",
          style = MaterialTheme.typography.labelSmall,
          color = AexDeckColors.TextMuted,
        )
        if (audioState.micInUse) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.padding(top = 1.dp),
          ) {
            Box(
              modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (isMuted) AexDeckColors.AmberPending else AexDeckColors.EmeraldConnected),
            )
            Text(
              text = "Mic in use · ${audioState.micActiveApps.joinToString(", ")}",
              style = MaterialTheme.typography.labelSmall,
              color = if (isMuted) AexDeckColors.AmberPending else AexDeckColors.EmeraldConnected,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        } else if (audioState.activeSourceDescription.isNotBlank()) {
          Text(
            text = audioState.activeSourceDescription,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = AexDeckColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }

    if (!audioState.micAvailable) {
      val emptyText = when {
        isRefreshing || !audioState.synced -> "Syncing audio..."
        !audioState.available -> "Audio service unavailable"
        else -> "No microphone detected"
      }
      Text(
        text = emptyText,
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextSecondary,
      )
    } else {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Box(
          modifier = Modifier
            .size(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (isMuted) AexDeckColors.RoseError.copy(alpha = 0.16f) else AexDeckColors.AccentBlue.copy(alpha = 0.16f))
            .clickable {
              haptics.performHapticFeedback(HapticFeedbackType.LongPress)
              sliderState.clearPending()
              onToggleMicMute()
            },
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = if (isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
            contentDescription = if (isMuted) "Unmute microphone" else "Mute microphone",
            tint = if (isMuted) AexDeckColors.RoseError else AexDeckColors.AccentSky,
            modifier = Modifier.size(21.dp),
          )
        }

        AexDeckTactilePillSlider(
          value = sliderState.position,
          valueRange = 0f..100f,
          valueLabel = if (isMuted) "MUTED" else "$level%",
          isMuted = isMuted,
          height = 46.dp,
          cornerRadius = 14.dp,
          onDragStateChanged = sliderState::onDragStateChanged,
          onValueChange = { raw ->
            sliderState.onRawValueChange(raw, onMicVolumeChange)
          },
          onValueChangeFinished = { raw ->
            sliderState.onRawValueChangeFinished(
              raw = raw,
              onStepChange = onMicVolumeChange,
              onStepFinished = onMicVolumeFinished,
            )
          },
          modifier = Modifier.weight(1f),
        )
      }

      if (audioState.sources.size > 1) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          audioState.sources.forEach { src ->
            key(src.name) {
              val isSwitching = switchingSourceName == src.name
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(12.dp))
                  .background(if (src.isDefault) AexDeckColors.UbuntuOrange.copy(alpha = 0.12f) else AexDeckColors.SlateBg)
                  .border(
                    1.dp,
                    if (src.isDefault) AexDeckColors.UbuntuOrange.copy(alpha = 0.55f) else AexDeckColors.SlateBorder,
                    RoundedCornerShape(12.dp),
                  )
                  .clickable(enabled = !src.isDefault && switchingSourceName == null) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSelectSource(src)
                  }
                  .padding(horizontal = 11.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
              ) {
                Icon(
                  imageVector = audioInputIconFor(src.deviceType),
                  contentDescription = null,
                  tint = if (src.isDefault) AexDeckColors.UbuntuCoral else AexDeckColors.TextMuted,
                  modifier = Modifier.size(17.dp),
                )
                Text(
                  text = src.description,
                  style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = if (src.isDefault) FontWeight.SemiBold else FontWeight.Normal,
                  ),
                  color = AexDeckColors.TextPrimary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                if (isSwitching) {
                  CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    color = AexDeckColors.UbuntuCoral,
                    strokeWidth = 2.dp,
                  )
                } else if (src.isDefault) {
                  Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Active microphone",
                    tint = AexDeckColors.UbuntuCoral,
                    modifier = Modifier.size(16.dp),
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun AppMixerSection(
  streams: List<AudioAppStream>,
  sinks: List<AudioSink>,
  movingStreamIds: Set<Int>,
  onAppVolumeChange: (AudioAppStream, Int) -> Unit,
  onAppVolumeFinished: (AudioAppStream, Int) -> Unit,
  onToggleAppMute: (AudioAppStream) -> Unit,
  onMoveAppToSink: (AudioAppStream, AudioSink) -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .aexDeckGlassSurface(
        shape = RoundedCornerShape(20.dp),
        surfaceAlpha = 0.72f,
      )
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "APP VOLUME MIXER",
        style = MaterialTheme.typography.labelSmall,
        color = AexDeckColors.TextMuted,
      )
      Text(
        text = "${streams.size} active",
        style = MaterialTheme.typography.labelSmall,
        fontFamily = UbuntuMonoFontFamily,
        color = AexDeckColors.TextMuted,
      )
    }

    if (streams.isEmpty()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(14.dp))
          .background(AexDeckColors.SlateBg)
          .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.GraphicEq,
          contentDescription = null,
          tint = AexDeckColors.TextMuted,
          modifier = Modifier.size(20.dp),
        )
        Text(
          text = "No apps playing audio right now",
          style = MaterialTheme.typography.bodySmall,
          color = AexDeckColors.TextSecondary,
        )
      }
    } else {
      streams.forEach { stream ->
        key(stream.id) {
          AppStreamCard(
            stream = stream,
            sinks = sinks,
            isMoving = stream.id in movingStreamIds,
            onVolumeChange = { pct -> onAppVolumeChange(stream, pct) },
            onVolumeFinished = { pct -> onAppVolumeFinished(stream, pct) },
            onToggleMute = { onToggleAppMute(stream) },
            onMoveToSink = { sink -> onMoveAppToSink(stream, sink) },
          )
        }
      }
    }
  }
}

@Composable
private fun AppStreamCard(
  stream: AudioAppStream,
  sinks: List<AudioSink>,
  isMoving: Boolean,
  onVolumeChange: (Int) -> Unit,
  onVolumeFinished: (Int) -> Unit,
  onToggleMute: () -> Unit,
  onMoveToSink: (AudioSink) -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  val remoteLevel = if (stream.muted) 0 else stream.volume.coerceIn(0, 100)
  val sliderState = rememberAexDeckSteppedSliderState(
    remoteValue = remoteLevel,
    valueRange = 0f..100f,
    step = 1,
    resetKey = stream.id,
  )
  var sinkMenuExpanded by remember(stream.id) { mutableStateOf(false) }

  LaunchedEffect(sinks.size, isMoving) {
    if (sinks.size <= 1 || isMoving) sinkMenuExpanded = false
  }

  val effective = sliderState.displayValue
  val isMuted = effective == 0 || (!sliderState.isDragging && stream.muted)
  val currentSink = sinks.firstOrNull { it.name == stream.sinkName || it.index == stream.sinkIndex }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(AexDeckColors.SlateBg)
      .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(14.dp))
      .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = stream.appName,
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (stream.streamName.isNotBlank()) {
          Text(
            text = stream.streamName,
            style = MaterialTheme.typography.labelSmall,
            color = AexDeckColors.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      if (sinks.size > 1) {
        Box {
          Row(
            modifier = Modifier
              .widthIn(max = 136.dp)
              .clip(RoundedCornerShape(9.dp))
              .background(AexDeckColors.SlateSurface)
              .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(9.dp))
              .clickable(enabled = !isMoving) { sinkMenuExpanded = true }
              .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(
              imageVector = audioOutputIconFor(currentSink?.deviceType ?: "speaker"),
              contentDescription = null,
              tint = AexDeckColors.AccentSky,
              modifier = Modifier.size(13.dp),
            )
            Text(
              text = currentSink?.description ?: "Output",
              style = MaterialTheme.typography.labelSmall,
              color = AexDeckColors.TextSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false),
            )
            if (isMoving) {
              CircularProgressIndicator(
                modifier = Modifier.size(12.dp),
                strokeWidth = 1.6.dp,
                color = AexDeckColors.AccentSky,
              )
            } else {
              Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = "Route app output",
                tint = AexDeckColors.TextMuted,
                modifier = Modifier.size(14.dp),
              )
            }
          }

          DropdownMenu(
            expanded = sinkMenuExpanded,
            onDismissRequest = { sinkMenuExpanded = false },
            containerColor = AexDeckColors.SlateSurfaceHigh,
          ) {
            sinks.forEach { sink ->
              val isCurrent = sink.name == currentSink?.name
              DropdownMenuItem(
                text = {
                  Text(
                    text = sink.description,
                    color = if (isCurrent) AexDeckColors.AccentSky else AexDeckColors.TextPrimary,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                },
                leadingIcon = {
                  Icon(
                    imageVector = audioOutputIconFor(sink.deviceType),
                    contentDescription = null,
                    tint = if (isCurrent) AexDeckColors.AccentSky else AexDeckColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                  )
                },
                onClick = {
                  sinkMenuExpanded = false
                  onMoveToSink(sink)
                },
              )
            }
          }
        }
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Box(
        modifier = Modifier
          .size(40.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(if (isMuted) AexDeckColors.RoseError.copy(alpha = 0.16f) else AexDeckColors.AccentBlue.copy(alpha = 0.14f))
          .clickable {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            sliderState.clearPending()
            onToggleMute()
          },
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = if (isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
          contentDescription = if (isMuted) "Unmute ${stream.appName}" else "Mute ${stream.appName}",
          tint = if (isMuted) AexDeckColors.RoseError else AexDeckColors.AccentSky,
          modifier = Modifier.size(18.dp),
        )
      }

      AexDeckTactilePillSlider(
        value = sliderState.position,
        valueRange = 0f..100f,
        valueLabel = if (isMuted) "MUTED" else "$effective%",
        isMuted = isMuted,
        height = 40.dp,
        cornerRadius = 12.dp,
        trackColor = AexDeckColors.SlateSurface.copy(alpha = 0.92f),
        onDragStateChanged = sliderState::onDragStateChanged,
        onValueChange = { raw ->
          sliderState.onRawValueChange(raw, onVolumeChange)
        },
        onValueChangeFinished = { raw ->
          sliderState.onRawValueChangeFinished(
            raw = raw,
            onStepChange = onVolumeChange,
            onStepFinished = onVolumeFinished,
          )
        },
        modifier = Modifier.weight(1f),
      )
    }
  }
}
