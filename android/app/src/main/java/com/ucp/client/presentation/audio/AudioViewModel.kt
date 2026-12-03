package com.ucp.client.presentation.audio

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ucp.client.domain.model.AudioAppStream
import com.ucp.client.domain.model.AudioSink
import com.ucp.client.domain.model.AudioSource
import com.ucp.client.domain.model.AudioState
import com.ucp.client.domain.repository.AudioRepository
import com.ucp.client.domain.usecase.GetAudioStateUseCase
import com.ucp.client.domain.usecase.MoveAppSinkUseCase
import com.ucp.client.domain.usecase.RefreshAudioStateUseCase
import com.ucp.client.domain.usecase.SetAppMuteUseCase
import com.ucp.client.domain.usecase.SetAppVolumeUseCase
import com.ucp.client.domain.usecase.SetDefaultSinkUseCase
import com.ucp.client.domain.usecase.SetDefaultSourceUseCase
import com.ucp.client.domain.usecase.SetMicVolumeUseCase
import com.ucp.client.domain.usecase.ToggleMicMuteUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AudioUiState(
  val audioState: AudioState = AudioState(),
  val isRefreshing: Boolean = false,
  val switchingSinkName: String? = null,
  val switchingSourceName: String? = null,
  val statusMessage: String = "",
)

@HiltViewModel
class AudioViewModel @Inject constructor(
  private val audioRepository: AudioRepository,
  private val getAudioStateUseCase: GetAudioStateUseCase,
  private val refreshAudioStateUseCase: RefreshAudioStateUseCase,
  private val setDefaultSinkUseCase: SetDefaultSinkUseCase,
  private val setDefaultSourceUseCase: SetDefaultSourceUseCase,
  private val setMicVolumeUseCase: SetMicVolumeUseCase,
  private val toggleMicMuteUseCase: ToggleMicMuteUseCase,
  private val setAppVolumeUseCase: SetAppVolumeUseCase,
  private val setAppMuteUseCase: SetAppMuteUseCase,
  private val moveAppSinkUseCase: MoveAppSinkUseCase,
) : ViewModel() {

  private val _uiState = MutableStateFlow(
    AudioUiState(audioState = audioRepository.audioState.value),
  )
  val uiState: StateFlow<AudioUiState> = _uiState.asStateFlow()

  private var micVolumeJob: Job? = null
  private var lastSentMicVolume: Int? = null
  private val appVolumeJobs = HashMap<Int, Job>()
  private val lastSentAppVolumes = HashMap<Int, Int>()

  init {
    viewModelScope.launch {
      audioRepository.audioState.collect { remote ->
        _uiState.update { it.copy(audioState = remote) }
      }
    }

    viewModelScope.launch {
      getAudioStateUseCase()
    }
  }

  fun refresh() {
    if (_uiState.value.isRefreshing) return
    viewModelScope.launch {
      _uiState.update { it.copy(isRefreshing = true) }
      try {
        val res = refreshAudioStateUseCase()
        if (!res.success) {
          _uiState.update { it.copy(statusMessage = res.error.ifBlank { "Unable to refresh audio state" }) }
        }
      } finally {
        _uiState.update { it.copy(isRefreshing = false) }
      }
    }
  }

  fun selectOutputSink(sink: AudioSink) {
    if (sink.isDefault || _uiState.value.switchingSinkName != null) return
    viewModelScope.launch {
      _uiState.update { it.copy(switchingSinkName = sink.name) }
      try {
        val res = setDefaultSinkUseCase(sinkName = sink.name, moveStreams = true)
        _uiState.update {
          it.copy(
            statusMessage = if (res.success) {
              "Output switched to ${sink.description}"
            } else {
              res.error.ifBlank { "Failed to switch output" }
            },
          )
        }
      } finally {
        _uiState.update { it.copy(switchingSinkName = null) }
      }
    }
  }

  fun selectInputSource(source: AudioSource) {
    if (source.isDefault || _uiState.value.switchingSourceName != null) return
    viewModelScope.launch {
      _uiState.update { it.copy(switchingSourceName = source.name) }
      try {
        val res = setDefaultSourceUseCase(sourceName = source.name, moveStreams = true)
        _uiState.update {
          it.copy(
            statusMessage = if (res.success) {
              "Microphone switched to ${source.description}"
            } else {
              res.error.ifBlank { "Failed to switch microphone" }
            },
          )
        }
      } finally {
        _uiState.update { it.copy(switchingSourceName = null) }
      }
    }
  }

  fun toggleMicMute() {
    viewModelScope.launch {
      val res = toggleMicMuteUseCase()
      if (!res.success) {
        _uiState.update { it.copy(statusMessage = res.error.ifBlank { "Failed to toggle mic mute" }) }
      }
    }
  }

  fun onMicVolumeChange(percent: Int) {
    val clamped = percent.coerceIn(0, 100)
    if (lastSentMicVolume == clamped) return
    micVolumeJob?.cancel()
    micVolumeJob = viewModelScope.launch {
      delay(SLIDER_THROTTLE_MS)
      lastSentMicVolume = clamped
      setMicVolumeUseCase(clamped)
    }
  }

  fun onMicVolumeChangeFinished(percent: Int) {
    val clamped = percent.coerceIn(0, 100)
    micVolumeJob?.cancel()
    micVolumeJob = viewModelScope.launch {
      lastSentMicVolume = clamped
      val res = setMicVolumeUseCase(clamped)
      if (!res.success) {
        _uiState.update { it.copy(statusMessage = res.error.ifBlank { "Failed to update mic gain" }) }
      }
    }
  }

  fun onAppVolumeChange(stream: AudioAppStream, percent: Int) {
    val clamped = percent.coerceIn(0, 100)
    if (lastSentAppVolumes[stream.id] == clamped) return
    appVolumeJobs[stream.id]?.cancel()
    appVolumeJobs[stream.id] = viewModelScope.launch {
      delay(SLIDER_THROTTLE_MS)
      lastSentAppVolumes[stream.id] = clamped
      setAppVolumeUseCase(streamId = stream.id, volume = clamped)
    }
  }

  fun onAppVolumeChangeFinished(stream: AudioAppStream, percent: Int) {
    val clamped = percent.coerceIn(0, 100)
    appVolumeJobs[stream.id]?.cancel()
    appVolumeJobs[stream.id] = viewModelScope.launch {
      lastSentAppVolumes[stream.id] = clamped
      val res = setAppVolumeUseCase(streamId = stream.id, volume = clamped)
      if (!res.success) {
        _uiState.update { it.copy(statusMessage = res.error.ifBlank { "Failed to update ${stream.appName} volume" }) }
      }
    }
  }

  fun toggleAppMute(stream: AudioAppStream) {
    viewModelScope.launch {
      val res = setAppMuteUseCase(streamId = stream.id, muted = !stream.muted)
      if (!res.success) {
        _uiState.update { it.copy(statusMessage = res.error.ifBlank { "Failed to toggle ${stream.appName} mute" }) }
      }
    }
  }

  fun moveAppToSink(stream: AudioAppStream, sink: AudioSink) {
    if (stream.sinkName == sink.name) return
    viewModelScope.launch {
      val res = moveAppSinkUseCase(streamId = stream.id, sinkName = sink.name)
      _uiState.update {
        it.copy(
          statusMessage = if (res.success) {
            "Routed ${stream.appName} to ${sink.description}"
          } else {
            res.error.ifBlank { "Failed to route ${stream.appName}" }
          },
        )
      }
    }
  }

  private companion object {
    const val SLIDER_THROTTLE_MS = 60L
  }
}
