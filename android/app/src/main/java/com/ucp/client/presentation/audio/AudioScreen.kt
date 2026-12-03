package com.ucp.client.presentation.audio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ucp.client.domain.model.AudioAppStream
import com.ucp.client.domain.model.AudioSink
import com.ucp.client.domain.model.AudioSource
import com.ucp.client.domain.model.AudioState
import com.ucp.client.presentation.theme.UbuntuMonoFontFamily
import com.ucp.client.presentation.theme.UcpColors
import kotlin.math.roundToInt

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
  val isWideLayout = windowWidthSizeClass != WindowWidthSizeClass.Compact

  Scaffold(
    containerColor = UcpColors.SlateBg,
    topBar = {
      AudioTopBar(
        audioState = state.audioState,
        isRefreshing = state.isRefreshing,
        onNavigateBack = onNavigateBack,
        onRefresh = viewModel::refresh,
      )
    },
  ) { innerPadding ->
    val contentModifier = Modifier
      .fillMaxSize()
      .padding(innerPadding)
      .padding(horizontal = 18.dp)

    if (isWideLayout) {
      Row(
        modifier = contentModifier.padding(bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
      ) {
        Column(
          modifier = Modifier
            .weight(1f)
            .verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          OutputDevicesSection(
            sinks = state.audioState.sinks,
            switchingSinkName = state.switchingSinkName,
            onSelectSink = viewModel::selectOutputSink,
          )
          MicrophoneSection(
            audioState = state.audioState,
            switchingSourceName = state.switchingSourceName,
            onToggleMicMute = viewModel::toggleMicMute,
            onMicVolumeChange = viewModel::onMicVolumeChange,
            onMicVolumeFinished = viewModel::onMicVolumeChangeFinished,
            onSelectSource = viewModel::selectInputSource,
          )
        }

        Column(
          modifier = Modifier
            .weight(1f)
            .verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          AppMixerSection(
            streams = state.audioState.appStreams,
            sinks = state.audioState.sinks,
            onAppVolumeChange = viewModel::onAppVolumeChange,
            onAppVolumeFinished = viewModel::onAppVolumeChangeFinished,
            onToggleAppMute = viewModel::toggleAppMute,
            onMoveAppToSink = viewModel::moveAppToSink,
          )
          if (state.statusMessage.isNotBlank()) {
            AudioStatusBanner(message = state.statusMessage)
          }
        }
      }
    } else {
      Column(
        modifier = contentModifier
          .verticalScroll(rememberScrollState())
          .padding(bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        OutputDevicesSection(
          sinks = state.audioState.sinks,
          switchingSinkName = state.switchingSinkName,
          onSelectSink = viewModel::selectOutputSink,
        )
        MicrophoneSection(
          audioState = state.audioState,
          switchingSourceName = state.switchingSourceName,
          onToggleMicMute = viewModel::toggleMicMute,
          onMicVolumeChange = viewModel::onMicVolumeChange,
          onMicVolumeFinished = viewModel::onMicVolumeChangeFinished,
          onSelectSource = viewModel::selectInputSource,
        )
        AppMixerSection(
          streams = state.audioState.appStreams,
          sinks = state.audioState.sinks,
          onAppVolumeChange = viewModel::onAppVolumeChange,
          onAppVolumeFinished = viewModel::onAppVolumeChangeFinished,
          onToggleAppMute = viewModel::toggleAppMute,
          onMoveAppToSink = viewModel::moveAppToSink,
        )
        if (state.statusMessage.isNotBlank()) {
          AudioStatusBanner(message = state.statusMessage)
        }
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
        .background(UcpColors.SlateSurface)
        .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(12.dp))
        .clickable(onClick = onNavigateBack),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
        contentDescription = "Back to Dashboard",
        tint = UcpColors.TextPrimary,
        modifier = Modifier.size(20.dp),
      )
    }

    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = "Audio Studio",
        style = MaterialTheme.typography.headlineSmall,
        color = UcpColors.TextPrimary,
      )
      val subtitle = if (audioState.synced) {
        "${audioState.sinks.size} outputs · ${audioState.appStreams.size} active apps"
      } else {
        "PipeWire mixer & mic control"
      }
      Text(
        text = subtitle,
        style = MaterialTheme.typography.labelSmall,
        color = UcpColors.TextMuted,
      )
    }

    Box(
      modifier = Modifier
        .size(38.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(UcpColors.SlateSurface)
        .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(12.dp))
        .clickable(enabled = !isRefreshing, onClick = onRefresh),
      contentAlignment = Alignment.Center,
    ) {
      if (isRefreshing) {
        CircularProgressIndicator(
          modifier = Modifier.size(18.dp),
          color = UcpColors.UbuntuCoral,
          strokeWidth = 2.dp,
        )
      } else {
        Icon(
          imageVector = Icons.Rounded.Refresh,
          contentDescription = "Refresh audio state",
          tint = UcpColors.TextPrimary,
          modifier = Modifier.size(19.dp),
        )
      }
    }
  }
}

@Composable
private fun OutputDevicesSection(
  sinks: List<AudioSink>,
  switchingSinkName: String?,
  onSelectSink: (AudioSink) -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(20.dp))
      .background(UcpColors.SlateSurface)
      .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(20.dp))
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "OUTPUT DEVICES",
        style = MaterialTheme.typography.labelSmall,
        color = UcpColors.TextMuted,
      )
      Text(
        text = "Moves active apps",
        style = MaterialTheme.typography.labelSmall,
        color = UcpColors.TextMuted,
      )
    }

    if (sinks.isEmpty()) {
      Text(
        text = "No audio output devices found",
        style = MaterialTheme.typography.bodySmall,
        color = UcpColors.TextSecondary,
      )
    } else {
      sinks.forEach { sink ->
        key(sink.name) {
          val isSwitching = switchingSinkName == sink.name
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(14.dp))
              .background(
                if (sink.isDefault) UcpColors.UbuntuOrange.copy(alpha = 0.14f) else UcpColors.SlateBg,
              )
              .border(
                width = 1.dp,
                color = if (sink.isDefault) UcpColors.UbuntuOrange.copy(alpha = 0.65f) else UcpColors.SlateBorder,
                shape = RoundedCornerShape(14.dp),
              )
              .clickable(enabled = !sink.isDefault && switchingSinkName == null) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onSelectSink(sink)
              }
              .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              imageVector = audioOutputIconFor(sink.deviceType),
              contentDescription = null,
              tint = if (sink.isDefault) UcpColors.UbuntuCoral else UcpColors.TextSecondary,
              modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = sink.description,
                style = MaterialTheme.typography.bodyMedium.copy(
                  fontWeight = if (sink.isDefault) FontWeight.SemiBold else FontWeight.Normal,
                ),
                color = UcpColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              val meta = buildString {
                append(if (sink.muted) "Muted" else "${sink.volume}%")
                if (sink.isDefault) append(" · Active")
              }
              Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = UbuntuMonoFontFamily,
                color = if (sink.isDefault) UcpColors.UbuntuCoral else UcpColors.TextMuted,
              )
            }
            if (isSwitching) {
              CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = UcpColors.UbuntuCoral,
                strokeWidth = 2.dp,
              )
            } else if (sink.isDefault) {
              Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = "Active output",
                tint = UcpColors.UbuntuCoral,
                modifier = Modifier.size(18.dp),
              )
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
  switchingSourceName: String?,
  onToggleMicMute: () -> Unit,
  onMicVolumeChange: (Int) -> Unit,
  onMicVolumeFinished: (Int) -> Unit,
  onSelectSource: (AudioSource) -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  var isDragging by remember { mutableStateOf(false) }
  var sliderPos by remember { mutableFloatStateOf(audioState.effectiveMicVolume.toFloat()) }

  LaunchedEffect(audioState.effectiveMicVolume, audioState.micMuted) {
    if (!isDragging) {
      sliderPos = audioState.effectiveMicVolume.toFloat()
    }
  }

  val level = sliderPos.roundToInt().coerceIn(0, 100)
  val isMuted = level == 0 || (!isDragging && audioState.micMuted)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(20.dp))
      .background(UcpColors.SlateSurface)
      .border(
        width = 1.dp,
        color = when {
          audioState.micInUse && !isMuted -> UcpColors.EmeraldConnected.copy(alpha = 0.55f)
          isMuted -> UcpColors.RoseError.copy(alpha = 0.4f)
          else -> UcpColors.SlateBorder
        },
        shape = RoundedCornerShape(20.dp),
      )
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "MICROPHONE",
          style = MaterialTheme.typography.labelSmall,
          color = UcpColors.TextMuted,
        )
        if (audioState.micInUse) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.padding(top = 3.dp),
          ) {
            Box(
              modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (isMuted) UcpColors.AmberPending else UcpColors.EmeraldConnected),
            )
            Text(
              text = "Mic in use · ${audioState.micActiveApps.joinToString(", ")}",
              style = MaterialTheme.typography.labelSmall,
              color = if (isMuted) UcpColors.AmberPending else UcpColors.EmeraldConnected,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }

      if (audioState.micAvailable) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (isMuted) UcpColors.RoseError.copy(alpha = 0.16f) else UcpColors.SlateBg)
            .border(
              1.dp,
              if (isMuted) UcpColors.RoseError.copy(alpha = 0.5f) else UcpColors.SlateBorder,
              RoundedCornerShape(10.dp),
            )
            .padding(horizontal = 9.dp, vertical = 4.dp),
        ) {
          Text(
            text = if (isMuted) "MUTED" else "$level%",
            style = MaterialTheme.typography.labelMedium.copy(
              fontFamily = UbuntuMonoFontFamily,
              fontWeight = FontWeight.Bold,
            ),
            color = if (isMuted) UcpColors.RoseError else UcpColors.TextPrimary,
          )
        }
      }
    }

    if (!audioState.micAvailable) {
      Text(
        text = "No microphone detected",
        style = MaterialTheme.typography.bodySmall,
        color = UcpColors.TextSecondary,
      )
    } else {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Box(
          modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (isMuted) UcpColors.RoseError.copy(alpha = 0.16f) else UcpColors.UbuntuOrange.copy(alpha = 0.16f))
            .border(
              1.dp,
              if (isMuted) UcpColors.RoseError.copy(alpha = 0.55f) else UcpColors.UbuntuOrange.copy(alpha = 0.5f),
              CircleShape,
            )
            .clickable {
              haptics.performHapticFeedback(HapticFeedbackType.LongPress)
              isDragging = false
              onToggleMicMute()
            },
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = if (isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
            contentDescription = if (isMuted) "Unmute microphone" else "Mute microphone",
            tint = if (isMuted) UcpColors.RoseError else UcpColors.UbuntuCoral,
            modifier = Modifier.size(21.dp),
          )
        }

        Slider(
          value = sliderPos,
          onValueChange = { next ->
            isDragging = true
            sliderPos = next
            onMicVolumeChange(next.roundToInt().coerceIn(0, 100))
          },
          onValueChangeFinished = {
            val finalLevel = sliderPos.roundToInt().coerceIn(0, 100)
            sliderPos = finalLevel.toFloat()
            onMicVolumeFinished(finalLevel)
            isDragging = false
          },
          valueRange = 0f..100f,
          colors = SliderDefaults.colors(
            thumbColor = if (isMuted) UcpColors.TextMuted else UcpColors.UbuntuCoral,
            activeTrackColor = if (isMuted) UcpColors.TextMuted else UcpColors.UbuntuOrange,
            inactiveTrackColor = UcpColors.SlateBg,
          ),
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
                  .background(if (src.isDefault) UcpColors.UbuntuOrange.copy(alpha = 0.12f) else UcpColors.SlateBg)
                  .border(
                    1.dp,
                    if (src.isDefault) UcpColors.UbuntuOrange.copy(alpha = 0.55f) else UcpColors.SlateBorder,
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
                  tint = if (src.isDefault) UcpColors.UbuntuCoral else UcpColors.TextMuted,
                  modifier = Modifier.size(17.dp),
                )
                Text(
                  text = src.description,
                  style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = if (src.isDefault) FontWeight.SemiBold else FontWeight.Normal,
                  ),
                  color = UcpColors.TextPrimary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                if (isSwitching) {
                  CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    color = UcpColors.UbuntuCoral,
                    strokeWidth = 2.dp,
                  )
                } else if (src.isDefault) {
                  Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Active microphone",
                    tint = UcpColors.UbuntuCoral,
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
  onAppVolumeChange: (AudioAppStream, Int) -> Unit,
  onAppVolumeFinished: (AudioAppStream, Int) -> Unit,
  onToggleAppMute: (AudioAppStream) -> Unit,
  onMoveAppToSink: (AudioAppStream, AudioSink) -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(20.dp))
      .background(UcpColors.SlateSurface)
      .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(20.dp))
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
        color = UcpColors.TextMuted,
      )
      Text(
        text = "${streams.size} active",
        style = MaterialTheme.typography.labelSmall,
        fontFamily = UbuntuMonoFontFamily,
        color = UcpColors.TextMuted,
      )
    }

    if (streams.isEmpty()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(14.dp))
          .background(UcpColors.SlateBg)
          .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.GraphicEq,
          contentDescription = null,
          tint = UcpColors.TextMuted,
          modifier = Modifier.size(20.dp),
        )
        Text(
          text = "No apps playing audio right now",
          style = MaterialTheme.typography.bodySmall,
          color = UcpColors.TextSecondary,
        )
      }
    } else {
      streams.forEach { stream ->
        key(stream.id) {
          AppStreamCard(
            stream = stream,
            sinks = sinks,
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
  onVolumeChange: (Int) -> Unit,
  onVolumeFinished: (Int) -> Unit,
  onToggleMute: () -> Unit,
  onMoveToSink: (AudioSink) -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  var isDragging by remember(stream.id) { mutableStateOf(false) }
  val initialVal = if (stream.muted) 0f else stream.volume.coerceIn(0, 100).toFloat()
  var sliderPos by remember(stream.id) { mutableFloatStateOf(initialVal) }
  var sinkMenuExpanded by remember(stream.id) { mutableStateOf(false) }

  LaunchedEffect(stream.id, stream.volume, stream.muted) {
    if (!isDragging) {
      sliderPos = if (stream.muted) 0f else stream.volume.coerceIn(0, 100).toFloat()
    }
  }

  LaunchedEffect(sinks.size) {
    if (sinks.size <= 1) sinkMenuExpanded = false
  }

  val effective = sliderPos.roundToInt().coerceIn(0, 100)
  val isMuted = effective == 0 || (!isDragging && stream.muted)
  val currentSink = sinks.firstOrNull { it.name == stream.sinkName || it.index == stream.sinkIndex }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(UcpColors.SlateBg)
      .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(14.dp))
      .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = stream.appName,
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = UcpColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (stream.streamName.isNotBlank()) {
          Text(
            text = stream.streamName,
            style = MaterialTheme.typography.labelSmall,
            color = UcpColors.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      Text(
        text = if (isMuted) "MUTED" else "$effective%",
        style = MaterialTheme.typography.labelMedium.copy(
          fontFamily = UbuntuMonoFontFamily,
          fontWeight = FontWeight.Bold,
        ),
        color = if (isMuted) UcpColors.RoseError else UcpColors.UbuntuCoral,
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Box(
        modifier = Modifier
          .size(36.dp)
          .clip(CircleShape)
          .background(if (isMuted) UcpColors.RoseError.copy(alpha = 0.16f) else UcpColors.SlateSurface)
          .border(
            1.dp,
            if (isMuted) UcpColors.RoseError.copy(alpha = 0.5f) else UcpColors.SlateBorder,
            CircleShape,
          )
          .clickable {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            isDragging = false
            onToggleMute()
          },
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = if (isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
          contentDescription = if (isMuted) "Unmute ${stream.appName}" else "Mute ${stream.appName}",
          tint = if (isMuted) UcpColors.RoseError else UcpColors.UbuntuCoral,
          modifier = Modifier.size(18.dp),
        )
      }

      Slider(
        value = sliderPos,
        onValueChange = { next ->
          isDragging = true
          sliderPos = next
          onVolumeChange(next.roundToInt().coerceIn(0, 100))
        },
        onValueChangeFinished = {
          val finalLevel = sliderPos.roundToInt().coerceIn(0, 100)
          sliderPos = finalLevel.toFloat()
          onVolumeFinished(finalLevel)
          isDragging = false
        },
        valueRange = 0f..100f,
        colors = SliderDefaults.colors(
          thumbColor = if (isMuted) UcpColors.TextMuted else UcpColors.UbuntuCoral,
          activeTrackColor = if (isMuted) UcpColors.TextMuted else UcpColors.UbuntuOrange,
          inactiveTrackColor = UcpColors.SlateSurface,
        ),
        modifier = Modifier.weight(1f),
      )
    }

    if (sinks.size > 1) {
      Box {
        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(UcpColors.SlateSurface)
            .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(9.dp))
            .clickable { sinkMenuExpanded = true }
            .padding(horizontal = 9.dp, vertical = 5.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          Icon(
            imageVector = audioOutputIconFor(currentSink?.deviceType ?: "speaker"),
            contentDescription = null,
            tint = UcpColors.TextSecondary,
            modifier = Modifier.size(13.dp),
          )
          Text(
            text = currentSink?.description ?: "Select output",
            style = MaterialTheme.typography.labelSmall,
            color = UcpColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = "Route app output",
            tint = UcpColors.TextMuted,
            modifier = Modifier.size(14.dp),
          )
        }

        DropdownMenu(
          expanded = sinkMenuExpanded,
          onDismissRequest = { sinkMenuExpanded = false },
        ) {
          sinks.forEach { sink ->
            DropdownMenuItem(
              text = {
                Text(
                  text = sink.description,
                  fontWeight = if (sink.name == currentSink?.name) FontWeight.Bold else FontWeight.Normal,
                )
              },
              leadingIcon = {
                Icon(
                  imageVector = audioOutputIconFor(sink.deviceType),
                  contentDescription = null,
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
}

@Composable
private fun AudioStatusBanner(message: String) {
  Row(
    modifier = Modifier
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
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
