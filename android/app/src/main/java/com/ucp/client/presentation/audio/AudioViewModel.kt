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
import com.ucp.client.presentation.common.BannerSeverity
import com.ucp.client.presentation.common.InAppBanner
import com.ucp.client.presentation.common.InAppBannerController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

data class AudioUiState(
  val audioState: AudioState = AudioState(),
  val isRefreshing: Boolean = false,
  val switchingSinkName: String? = null,
  val switchingSourceName: String? = null,
  val statusMessage: String = "",
  val banner: InAppBanner? = null,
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

  private val bannerController = InAppBannerController(viewModelScope) { banner ->
    _uiState.update { current ->
      current.copy(
        banner = banner,
        statusMessage = banner?.message.orEmpty(),
      )
    }
  }

  fun dismissBanner() {
    bannerController.dismiss()
  }

  private var micVolumeJob: Job? = null
  private var micWakeSignal: CompletableDeferred<Unit>? = null
  private var pendingMicVolume: Int? = null
  private var lastSentMicVolume: Int? = null
  private var isDraggingMic: Boolean = false
  private var isMicLocked: Boolean = false
  private var micInteractionGen: Long = 0L
  private var micSettleJob: Job? = null

  private val appVolumeJobs = HashMap<Int, Job>()
  private val appWakeSignals = HashMap<Int, CompletableDeferred<Unit>>()
  private val pendingAppVolumes = HashMap<Int, Int>()
  private val pendingAppNames = HashMap<Int, String>()
  private val lastSentAppVolumes = HashMap<Int, Int>()
  private val isDraggingAppStream = HashSet<Int>()
  private val activeAppLocks = HashSet<Int>()
  private val appInteractionGen = HashMap<Int, Long>()
  private val appSettleJobs = HashMap<Int, Job>()

  init {
    viewModelScope.launch {
      audioRepository.audioState.collect { remote ->
        pruneDisappearedStreams(remote)
        clearUnlockedLastSentCaches()
        _uiState.update { current ->
          current.copy(audioState = mergeRemoteAudioState(current.audioState, remote))
        }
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
          bannerController.show(
            message = res.error.ifBlank { "Unable to refresh audio state" },
            severity = BannerSeverity.ERROR,
          )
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
        if (res.success) {
          bannerController.show(
            message = "Output switched to ${sink.description}",
            severity = BannerSeverity.SUCCESS,
          )
        } else {
          bannerController.show(
            message = res.error.ifBlank { "Failed to switch output" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        _uiState.update { it.copy(switchingSinkName = null) }
      }
    }
  }

  fun selectInputSource(source: AudioSource) {
    if (source.isDefault || _uiState.value.switchingSourceName != null) return
    cancelMicInteraction(clearLastSent = true)
    viewModelScope.launch {
      _uiState.update { it.copy(switchingSourceName = source.name) }
      try {
        val res = setDefaultSourceUseCase(sourceName = source.name, moveStreams = true)
        if (res.success) {
          bannerController.show(
            message = "Microphone switched to ${source.description}",
            severity = BannerSeverity.SUCCESS,
          )
        } else {
          bannerController.show(
            message = res.error.ifBlank { "Failed to switch microphone" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        _uiState.update { it.copy(switchingSourceName = null) }
      }
    }
  }

  fun toggleMicMute() {
    cancelMicInteraction(clearLastSent = true)
    viewModelScope.launch {
      val res = toggleMicMuteUseCase()
      if (!res.success) {
        bannerController.show(
          message = res.error.ifBlank { "Failed to toggle mic mute" },
          severity = BannerSeverity.ERROR,
        )
      }
    }
  }

  fun onMicVolumeChange(percent: Int) {
    val clamped = percent.coerceIn(0, 100)
    micInteractionGen += 1L
    isDraggingMic = true
    isMicLocked = true
    micSettleJob?.cancel()
    micSettleJob = null
    pendingMicVolume = clamped
    optimisticallySetMicVolume(clamped)
    ensureMicDispatchLoop()
  }

  fun onMicVolumeChangeFinished(percent: Int) {
    val clamped = percent.coerceIn(0, 100)
    micInteractionGen += 1L
    isDraggingMic = false
    isMicLocked = true
    micSettleJob?.cancel()
    micSettleJob = null
    optimisticallySetMicVolume(clamped)

    if (clamped != lastSentMicVolume) {
      pendingMicVolume = clamped
    } else {
      pendingMicVolume = null
    }
    micWakeSignal?.complete(Unit)

    if (micVolumeJob?.isActive == true) {
      // Active loop wakes immediately, drains pendingMicVolume, and settles in finally.
    } else if (pendingMicVolume != null) {
      ensureMicDispatchLoop()
    } else if (isMicLocked) {
      scheduleMicSettle(generation = micInteractionGen)
    }
  }

  fun onAppVolumeChange(stream: AudioAppStream, percent: Int) {
    val id = stream.id
    val clamped = percent.coerceIn(0, 100)
    appInteractionGen[id] = (appInteractionGen[id] ?: 0L) + 1L
    isDraggingAppStream.add(id)
    activeAppLocks.add(id)
    appSettleJobs.remove(id)?.cancel()
    pendingAppVolumes[id] = clamped
    pendingAppNames[id] = stream.appName
    optimisticallySetAppVolume(id, clamped)
    ensureAppDispatchLoop(id)
  }

  fun onAppVolumeChangeFinished(stream: AudioAppStream, percent: Int) {
    val id = stream.id
    val clamped = percent.coerceIn(0, 100)
    appInteractionGen[id] = (appInteractionGen[id] ?: 0L) + 1L
    isDraggingAppStream.remove(id)
    activeAppLocks.add(id)
    appSettleJobs.remove(id)?.cancel()
    pendingAppNames[id] = stream.appName
    optimisticallySetAppVolume(id, clamped)

    if (clamped != lastSentAppVolumes[id]) {
      pendingAppVolumes[id] = clamped
    } else {
      pendingAppVolumes.remove(id)
    }
    appWakeSignals.remove(id)?.complete(Unit)

    if (appVolumeJobs[id]?.isActive == true) {
      // Active loop wakes immediately, drains pendingAppVolumes[id], and settles in finally.
    } else if (pendingAppVolumes.containsKey(id)) {
      ensureAppDispatchLoop(id)
    } else if (activeAppLocks.contains(id)) {
      scheduleAppSettle(streamId = id, generation = appInteractionGen[id] ?: 0L)
    }
  }

  fun toggleAppMute(stream: AudioAppStream) {
    cancelAppInteraction(stream.id, clearLastSent = true)
    viewModelScope.launch {
      val res = setAppMuteUseCase(streamId = stream.id, muted = !stream.muted)
      if (!res.success) {
        bannerController.show(
          message = res.error.ifBlank { "Failed to toggle ${stream.appName} mute" },
          severity = BannerSeverity.ERROR,
        )
      }
    }
  }

  fun moveAppToSink(stream: AudioAppStream, sink: AudioSink) {
    if (stream.sinkName == sink.name) return
    viewModelScope.launch {
      val res = moveAppSinkUseCase(streamId = stream.id, sinkName = sink.name)
      if (res.success) {
        bannerController.show(
          message = "Routed ${stream.appName} to ${sink.description}",
          severity = BannerSeverity.SUCCESS,
        )
      } else {
        bannerController.show(
          message = res.error.ifBlank { "Failed to route ${stream.appName}" },
          severity = BannerSeverity.ERROR,
        )
      }
    }
  }

  private fun ensureMicDispatchLoop() {
    if (micVolumeJob?.isActive == true) return
    micVolumeJob = viewModelScope.launch {
      var lastFailed = false
      try {
        while (true) {
          val target = pendingMicVolume ?: break
          pendingMicVolume = null
          if (target != lastSentMicVolume) {
            val res = setMicVolumeUseCase(target)
            if (res.success) {
              lastSentMicVolume = target
              lastFailed = false
              if (_uiState.value.banner?.severity == BannerSeverity.ERROR) {
                bannerController.dismiss()
              }
            } else {
              lastSentMicVolume = null
              lastFailed = true
              bannerController.show(
                message = res.error.ifBlank { "Failed to update mic gain" },
                severity = BannerSeverity.ERROR,
              )
            }
          }
          if (isDraggingMic) {
            awaitMicThrottleOrRelease(SLIDER_THROTTLE_MS)
          }
          if (pendingMicVolume == null) break
        }
      } finally {
        if (micVolumeJob === coroutineContext[Job]) {
          micVolumeJob = null
        }
        if (isActive) {
          if (pendingMicVolume != null) {
            ensureMicDispatchLoop()
          } else if (!isDraggingMic && isMicLocked) {
            if (lastFailed) {
              isMicLocked = false
              micSettleJob?.cancel()
              micSettleJob = null
              _uiState.update { current ->
                current.copy(
                  audioState = mergeRemoteAudioState(current.audioState, audioRepository.audioState.value),
                )
              }
            } else {
              scheduleMicSettle(generation = micInteractionGen)
            }
          }
        }
      }
    }
  }

  private suspend fun awaitMicThrottleOrRelease(throttleMs: Long) {
    if (throttleMs <= 0L || !isDraggingMic) return
    val wake = CompletableDeferred<Unit>()
    micWakeSignal = wake
    try {
      withTimeoutOrNull(throttleMs) {
        wake.await()
      }
    } finally {
      if (micWakeSignal === wake) {
        micWakeSignal = null
      }
    }
  }

  private fun scheduleMicSettle(generation: Long) {
    micSettleJob?.cancel()
    micSettleJob = viewModelScope.launch {
      delay(SETTLE_WINDOW_MS)
      if (isDraggingMic || micInteractionGen != generation) return@launch
      isMicLocked = false
      micSettleJob = null
      _uiState.update { current ->
        current.copy(audioState = mergeRemoteAudioState(current.audioState, audioRepository.audioState.value))
      }
    }
  }

  private fun ensureAppDispatchLoop(streamId: Int) {
    if (appVolumeJobs[streamId]?.isActive == true) return
    appVolumeJobs[streamId] = viewModelScope.launch {
      var lastFailed = false
      try {
        while (true) {
          val target = pendingAppVolumes.remove(streamId) ?: break
          if (target != lastSentAppVolumes[streamId]) {
            val res = setAppVolumeUseCase(streamId = streamId, volume = target)
            if (res.success) {
              lastSentAppVolumes[streamId] = target
              lastFailed = false
              if (_uiState.value.banner?.severity == BannerSeverity.ERROR) {
                bannerController.dismiss()
              }
            } else {
              lastSentAppVolumes.remove(streamId)
              lastFailed = true
              val appName = pendingAppNames[streamId].orEmpty().ifBlank { "app" }
              bannerController.show(
                message = res.error.ifBlank { "Failed to update $appName volume" },
                severity = BannerSeverity.ERROR,
              )
            }
          }
          if (isDraggingAppStream.contains(streamId)) {
            awaitAppThrottleOrRelease(streamId, SLIDER_THROTTLE_MS)
          }
          if (!pendingAppVolumes.containsKey(streamId)) break
        }
      } finally {
        if (appVolumeJobs[streamId] === coroutineContext[Job]) {
          appVolumeJobs.remove(streamId)
        }
        if (isActive) {
          if (pendingAppVolumes.containsKey(streamId)) {
            ensureAppDispatchLoop(streamId)
          } else if (!isDraggingAppStream.contains(streamId) && activeAppLocks.contains(streamId)) {
            if (lastFailed) {
              activeAppLocks.remove(streamId)
              appSettleJobs.remove(streamId)?.cancel()
              _uiState.update { current ->
                current.copy(
                  audioState = mergeRemoteAudioState(current.audioState, audioRepository.audioState.value),
                )
              }
            } else {
              val gen = appInteractionGen[streamId] ?: 0L
              scheduleAppSettle(streamId = streamId, generation = gen)
            }
          }
        }
      }
    }
  }

  private suspend fun awaitAppThrottleOrRelease(streamId: Int, throttleMs: Long) {
    if (throttleMs <= 0L || !isDraggingAppStream.contains(streamId)) return
    val wake = CompletableDeferred<Unit>()
    appWakeSignals[streamId] = wake
    try {
      withTimeoutOrNull(throttleMs) {
        wake.await()
      }
    } finally {
      if (appWakeSignals[streamId] === wake) {
        appWakeSignals.remove(streamId)
      }
    }
  }

  private fun scheduleAppSettle(streamId: Int, generation: Long) {
    appSettleJobs[streamId]?.cancel()
    appSettleJobs[streamId] = viewModelScope.launch {
      delay(SETTLE_WINDOW_MS)
      if (isDraggingAppStream.contains(streamId) || appInteractionGen[streamId] != generation) {
        return@launch
      }
      activeAppLocks.remove(streamId)
      appSettleJobs.remove(streamId)
      _uiState.update { current ->
        current.copy(audioState = mergeRemoteAudioState(current.audioState, audioRepository.audioState.value))
      }
    }
  }

  private fun optimisticallySetMicVolume(level: Int) {
    _uiState.update { current ->
      current.copy(
        audioState = current.audioState.copy(
          micVolume = level,
          micMuted = level == 0,
        ),
      )
    }
  }

  private fun optimisticallySetAppVolume(streamId: Int, level: Int) {
    _uiState.update { current ->
      val updatedStreams = current.audioState.appStreams.map { s ->
        if (s.id == streamId) s.copy(volume = level, muted = level == 0) else s
      }
      current.copy(audioState = current.audioState.copy(appStreams = updatedStreams))
    }
  }

  private fun mergeRemoteAudioState(local: AudioState, remote: AudioState): AudioState {
    if (!isMicLocked && activeAppLocks.isEmpty()) {
      return remote
    }
    val localById = local.appStreams.associateBy { it.id }
    val mergedStreams = if (activeAppLocks.isEmpty()) {
      remote.appStreams
    } else {
      remote.appStreams.map { remoteStream ->
        val localStream = localById[remoteStream.id]
        if (remoteStream.id in activeAppLocks && localStream != null) {
          remoteStream.copy(volume = localStream.volume, muted = localStream.muted)
        } else {
          remoteStream
        }
      }
    }
    return remote.copy(
      micVolume = if (isMicLocked) local.micVolume else remote.micVolume,
      micMuted = if (isMicLocked) local.micMuted else remote.micMuted,
      appStreams = mergedStreams,
    )
  }

  private fun pruneDisappearedStreams(remote: AudioState) {
    val activeIds = remote.appStreams.mapTo(HashSet()) { it.id }
    val disappearedIds = HashSet<Int>().apply {
      addAll(lastSentAppVolumes.keys)
      addAll(activeAppLocks)
      addAll(isDraggingAppStream)
      addAll(pendingAppVolumes.keys)
      addAll(pendingAppNames.keys)
      addAll(appVolumeJobs.keys)
      addAll(appSettleJobs.keys)
      addAll(appInteractionGen.keys)
      removeAll(activeIds)
    }
    for (id in disappearedIds) {
      cancelAppInteraction(id, clearLastSent = true)
      appInteractionGen.remove(id)
    }
  }

  private fun clearUnlockedLastSentCaches() {
    if (!isMicLocked) {
      lastSentMicVolume = null
    }
    lastSentAppVolumes.keys.removeAll { id -> id !in activeAppLocks }
  }

  private fun cancelMicInteraction(clearLastSent: Boolean) {
    micInteractionGen += 1L
    micVolumeJob?.cancel()
    micVolumeJob = null
    micWakeSignal?.cancel()
    micWakeSignal = null
    micSettleJob?.cancel()
    micSettleJob = null
    pendingMicVolume = null
    isDraggingMic = false
    isMicLocked = false
    if (clearLastSent) {
      lastSentMicVolume = null
    }
  }

  private fun cancelAppInteraction(streamId: Int, clearLastSent: Boolean) {
    appInteractionGen[streamId] = (appInteractionGen[streamId] ?: 0L) + 1L
    appVolumeJobs.remove(streamId)?.cancel()
    appWakeSignals.remove(streamId)?.cancel()
    appSettleJobs.remove(streamId)?.cancel()
    pendingAppVolumes.remove(streamId)
    pendingAppNames.remove(streamId)
    isDraggingAppStream.remove(streamId)
    activeAppLocks.remove(streamId)
    if (clearLastSent) {
      lastSentAppVolumes.remove(streamId)
    }
  }

  override fun onCleared() {
    cancelMicInteraction(clearLastSent = true)
    val allStreamIds = (appVolumeJobs.keys + appSettleJobs.keys + activeAppLocks + lastSentAppVolumes.keys).toList()
    for (id in allStreamIds) {
      cancelAppInteraction(id, clearLastSent = true)
    }
    appInteractionGen.clear()
    super.onCleared()
  }

  private companion object {
    const val SLIDER_THROTTLE_MS = 60L
    const val SETTLE_WINDOW_MS = 260L
  }
}
