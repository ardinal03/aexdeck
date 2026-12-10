package com.aexdeck.client.presentation.audio

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aexdeck.client.domain.model.AudioAppStream
import com.aexdeck.client.domain.model.AudioSink
import com.aexdeck.client.domain.model.AudioSource
import com.aexdeck.client.domain.model.AudioState
import com.aexdeck.client.domain.model.VolumeState
import com.aexdeck.client.domain.repository.AudioRepository
import com.aexdeck.client.domain.repository.MacroRepository
import com.aexdeck.client.domain.usecase.GetAudioStateUseCase
import com.aexdeck.client.domain.usecase.MoveAppSinkUseCase
import com.aexdeck.client.domain.usecase.RefreshAudioStateUseCase
import com.aexdeck.client.domain.usecase.SetAppMuteUseCase
import com.aexdeck.client.domain.usecase.SetAppVolumeUseCase
import com.aexdeck.client.domain.usecase.SetDefaultSinkUseCase
import com.aexdeck.client.domain.usecase.SetDefaultSourceUseCase
import com.aexdeck.client.domain.usecase.SetMicVolumeUseCase
import com.aexdeck.client.domain.usecase.ToggleMicMuteUseCase
import com.aexdeck.client.presentation.common.BannerSeverity
import com.aexdeck.client.presentation.common.InAppBanner
import com.aexdeck.client.presentation.common.InAppBannerController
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
  val volumeState: VolumeState = VolumeState(),
  val isRefreshing: Boolean = false,
  val switchingSinkName: String? = null,
  val switchingSourceName: String? = null,
  val movingStreamIds: Set<Int> = emptySet(),
  val statusMessage: String = "",
  val banner: InAppBanner? = null,
) {
  private val defaultSink: AudioSink?
    get() = audioState.sinks.firstOrNull { it.isDefault }
      ?: audioState.sinks.firstOrNull { it.name == audioState.defaultSinkName }

  val hasControllableOutput: Boolean
    get() = audioState.sinks.isNotEmpty() || (volumeState.synced && volumeState.available)

  val activeOutputLabel: String
    get() = audioState.activeSinkDescription.ifBlank { volumeState.sinkName }

  val effectiveOutputVolume: Int
    get() = when {
      volumeState.synced && volumeState.available -> volumeState.displayVolume
      defaultSink != null -> {
        val sink = defaultSink!!
        if (sink.muted) 0 else sink.volume.coerceIn(0, 100)
      }
      else -> volumeState.displayVolume
    }

  val isOutputMuted: Boolean
    get() = when {
      volumeState.synced && volumeState.available -> volumeState.muted || volumeState.displayVolume == 0
      defaultSink != null -> {
        val sink = defaultSink!!
        sink.muted || sink.volume <= 0
      }
      else -> volumeState.muted || volumeState.displayVolume == 0
    }
}

@HiltViewModel
class AudioViewModel @Inject constructor(
  private val audioRepository: AudioRepository,
  private val macroRepository: MacroRepository,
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
    AudioUiState(
      audioState = audioRepository.audioState.value,
      volumeState = macroRepository.volumeState.value,
    ),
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

  private var outputVolumeJob: Job? = null
  private var outputMuteJob: Job? = null
  private var outputWakeSignal: CompletableDeferred<Unit>? = null
  private var pendingOutputVolume: Int? = null
  private var lastSentOutputVolume: Int? = null
  private var isDraggingOutput: Boolean = false
  private var isOutputLocked: Boolean = false
  private var outputInteractionGen: Long = 0L
  private var outputSettleJob: Job? = null

  private var micVolumeJob: Job? = null
  private var micMuteJob: Job? = null
  private var micWakeSignal: CompletableDeferred<Unit>? = null
  private var pendingMicVolume: Int? = null
  private var lastSentMicVolume: Int? = null
  private var isDraggingMic: Boolean = false
  private var isMicLocked: Boolean = false
  private var micInteractionGen: Long = 0L
  private var micSettleJob: Job? = null

  private val appVolumeJobs = HashMap<Int, Job>()
  private val appMuteJobs = HashMap<Int, Job>()
  private val appMoveJobs = HashMap<Int, Job>()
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
      macroRepository.volumeState.collect { remote ->
        if (!isOutputLocked) {
          lastSentOutputVolume = null
        }
        _uiState.update { current ->
          current.copy(volumeState = mergeRemoteVolumeState(current.volumeState, remote))
        }
      }
    }

    viewModelScope.launch {
      val needsColdSync = !audioRepository.audioState.value.synced || !macroRepository.volumeState.value.synced
      if (needsColdSync) {
        _uiState.update { it.copy(isRefreshing = true) }
      }
      try {
        val audioRes = getAudioStateUseCase()
        val volRes = if (!macroRepository.volumeState.value.synced) {
          macroRepository.refreshVolume()
        } else {
          null
        }
        if (!audioRes.success) {
          bannerController.show(
            message = audioRes.error.ifBlank { "Unable to load audio state" },
            severity = BannerSeverity.ERROR,
          )
        } else if (volRes != null && !volRes.success) {
          bannerController.show(
            message = volRes.error.ifBlank { "Unable to sync volume state" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (needsColdSync) {
          _uiState.update { it.copy(isRefreshing = false) }
        }
      }
    }
  }

  fun refresh() {
    if (_uiState.value.isRefreshing) return
    viewModelScope.launch {
      _uiState.update { it.copy(isRefreshing = true) }
      try {
        val res = refreshAudioStateUseCase()
        val volRes = macroRepository.refreshVolume()
        if (!res.success) {
          bannerController.show(
            message = res.error.ifBlank { "Unable to refresh audio state" },
            severity = BannerSeverity.ERROR,
          )
        } else if (!volRes.success) {
          bannerController.show(
            message = volRes.error.ifBlank { "Unable to refresh volume state" },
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
    cancelOutputInteraction(clearLastSent = true)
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

  fun toggleOutputMute() {
    if (outputMuteJob?.isActive == true) return
    cancelOutputInteraction(clearLastSent = true)
    outputMuteJob = viewModelScope.launch {
      try {
        val res = macroRepository.toggleMute()
        if (!res.success) {
          bannerController.show(
            message = res.error.ifBlank { "Failed to toggle output mute" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (outputMuteJob === coroutineContext[Job]) {
          outputMuteJob = null
        }
      }
    }
  }

  fun onOutputVolumeChange(percent: Int) {
    val clamped = percent.coerceIn(0, 100)
    outputInteractionGen += 1L
    isDraggingOutput = true
    isOutputLocked = true
    outputSettleJob?.cancel()
    outputSettleJob = null
    pendingOutputVolume = clamped
    optimisticallySetOutputVolume(clamped)
    ensureOutputDispatchLoop()
  }

  fun onOutputVolumeChangeFinished(percent: Int) {
    val clamped = percent.coerceIn(0, 100)
    outputInteractionGen += 1L
    isDraggingOutput = false
    isOutputLocked = true
    outputSettleJob?.cancel()
    outputSettleJob = null
    optimisticallySetOutputVolume(clamped)

    if (clamped != lastSentOutputVolume) {
      pendingOutputVolume = clamped
    } else {
      pendingOutputVolume = null
    }
    outputWakeSignal?.complete(Unit)

    if (outputVolumeJob?.isActive == true) {
      // Active loop wakes immediately, drains pendingOutputVolume, and settles in finally.
    } else if (pendingOutputVolume != null) {
      ensureOutputDispatchLoop()
    } else if (isOutputLocked) {
      scheduleOutputSettle(generation = outputInteractionGen)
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
    if (micMuteJob?.isActive == true) return
    cancelMicInteraction(clearLastSent = true)
    micMuteJob = viewModelScope.launch {
      try {
        val res = toggleMicMuteUseCase()
        if (!res.success) {
          bannerController.show(
            message = res.error.ifBlank { "Failed to toggle mic mute" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (micMuteJob === coroutineContext[Job]) {
          micMuteJob = null
        }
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
    if (appMuteJobs[stream.id]?.isActive == true) return
    cancelAppInteraction(stream.id, clearLastSent = true)
    val effectivelyMuted = stream.muted || stream.volume <= 0
    appMuteJobs[stream.id] = viewModelScope.launch {
      try {
        val res = setAppMuteUseCase(streamId = stream.id, muted = !effectivelyMuted)
        if (!res.success) {
          bannerController.show(
            message = res.error.ifBlank { "Failed to toggle ${stream.appName} mute" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (appMuteJobs[stream.id] === coroutineContext[Job]) {
          appMuteJobs.remove(stream.id)
        }
      }
    }
  }

  fun moveAppToSink(stream: AudioAppStream, sink: AudioSink) {
    if (stream.sinkName == sink.name || appMoveJobs[stream.id]?.isActive == true) return
    _uiState.update { it.copy(movingStreamIds = it.movingStreamIds + stream.id) }
    appMoveJobs[stream.id] = viewModelScope.launch {
      try {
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
      } finally {
        if (appMoveJobs[stream.id] === coroutineContext[Job]) {
          appMoveJobs.remove(stream.id)
        }
        _uiState.update { it.copy(movingStreamIds = it.movingStreamIds - stream.id) }
      }
    }
  }

  private fun ensureOutputDispatchLoop() {
    if (outputVolumeJob?.isActive == true) return
    outputVolumeJob = viewModelScope.launch {
      var lastFailed = false
      try {
        while (true) {
          val target = pendingOutputVolume ?: break
          pendingOutputVolume = null
          if (target != lastSentOutputVolume) {
            val res = macroRepository.setVolume(target)
            if (res.success) {
              lastSentOutputVolume = target
              lastFailed = false
              if (_uiState.value.banner?.severity == BannerSeverity.ERROR) {
                bannerController.dismiss()
              }
            } else {
              lastSentOutputVolume = null
              lastFailed = true
              bannerController.show(
                message = res.error.ifBlank { "Failed to update output volume" },
                severity = BannerSeverity.ERROR,
              )
            }
          }
          if (isDraggingOutput) {
            awaitOutputThrottleOrRelease(SLIDER_THROTTLE_MS)
          }
          if (pendingOutputVolume == null) break
        }
      } finally {
        if (outputVolumeJob === coroutineContext[Job]) {
          outputVolumeJob = null
        }
        if (isActive) {
          if (pendingOutputVolume != null) {
            ensureOutputDispatchLoop()
          } else if (!isDraggingOutput && isOutputLocked) {
            if (lastFailed) {
              isOutputLocked = false
              outputSettleJob?.cancel()
              outputSettleJob = null
              _uiState.update { current ->
                current.copy(
                  volumeState = mergeRemoteVolumeState(current.volumeState, macroRepository.volumeState.value),
                  audioState = mergeRemoteAudioState(current.audioState, audioRepository.audioState.value),
                )
              }
            } else {
              scheduleOutputSettle(generation = outputInteractionGen)
            }
          }
        }
      }
    }
  }

  private suspend fun awaitOutputThrottleOrRelease(throttleMs: Long) {
    if (throttleMs <= 0L || !isDraggingOutput) return
    val wake = CompletableDeferred<Unit>()
    outputWakeSignal = wake
    try {
      withTimeoutOrNull(throttleMs) {
        wake.await()
      }
    } finally {
      if (outputWakeSignal === wake) {
        outputWakeSignal = null
      }
    }
  }

  private fun scheduleOutputSettle(generation: Long) {
    outputSettleJob?.cancel()
    outputSettleJob = viewModelScope.launch {
      delay(SETTLE_WINDOW_MS)
      if (isDraggingOutput || outputInteractionGen != generation) return@launch
      isOutputLocked = false
      outputSettleJob = null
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
    }
  }

  private fun optimisticallySetOutputVolume(level: Int) {
    _uiState.update { current ->
      val updatedSinks = current.audioState.sinks.map { s ->
        if (s.isDefault || s.name == current.audioState.defaultSinkName) {
          s.copy(volume = level, muted = level == 0)
        } else {
          s
        }
      }
      current.copy(
        volumeState = current.volumeState.copy(
          volume = level,
          muted = level == 0,
          lastNonZeroVolume = if (level > 0) level else current.volumeState.lastNonZeroVolume,
        ),
        audioState = current.audioState.copy(sinks = updatedSinks),
      )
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

  private fun mergeRemoteVolumeState(local: VolumeState, remote: VolumeState): VolumeState {
    if (!isOutputLocked) {
      return remote
    }
    return remote.copy(
      volume = local.volume,
      muted = local.muted,
      lastNonZeroVolume = local.lastNonZeroVolume,
    )
  }

  private fun mergeRemoteAudioState(local: AudioState, remote: AudioState): AudioState {
    if (!isOutputLocked && !isMicLocked && activeAppLocks.isEmpty()) {
      return remote
    }
    val localDefaultSink = local.sinks.firstOrNull { it.isDefault }
      ?: local.sinks.firstOrNull { it.name == local.defaultSinkName }
    val mergedSinks = if (!isOutputLocked || localDefaultSink == null) {
      remote.sinks
    } else {
      remote.sinks.map { remoteSink ->
        if (remoteSink.name == localDefaultSink.name && remoteSink.isDefault) {
          remoteSink.copy(volume = localDefaultSink.volume, muted = localDefaultSink.muted)
        } else {
          remoteSink
        }
      }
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
      sinks = mergedSinks,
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
      addAll(appMuteJobs.keys)
      addAll(appMoveJobs.keys)
      addAll(appSettleJobs.keys)
      addAll(appInteractionGen.keys)
      removeAll(activeIds)
    }
    for (id in disappearedIds) {
      cancelAppInteraction(id, clearLastSent = true)
      appMoveJobs.remove(id)?.cancel()
      appInteractionGen.remove(id)
    }
    if (disappearedIds.isNotEmpty()) {
      _uiState.update { it.copy(movingStreamIds = it.movingStreamIds - disappearedIds) }
    }
  }

  private fun clearUnlockedLastSentCaches() {
    if (!isOutputLocked) {
      lastSentOutputVolume = null
    }
    if (!isMicLocked) {
      lastSentMicVolume = null
    }
    lastSentAppVolumes.keys.removeAll { id -> id !in activeAppLocks }
  }

  private fun cancelOutputInteraction(clearLastSent: Boolean) {
    outputInteractionGen += 1L
    outputVolumeJob?.cancel()
    outputVolumeJob = null
    outputMuteJob?.cancel()
    outputMuteJob = null
    outputWakeSignal?.cancel()
    outputWakeSignal = null
    outputSettleJob?.cancel()
    outputSettleJob = null
    pendingOutputVolume = null
    isDraggingOutput = false
    isOutputLocked = false
    if (clearLastSent) {
      lastSentOutputVolume = null
    }
  }

  private fun cancelMicInteraction(clearLastSent: Boolean) {
    micInteractionGen += 1L
    micVolumeJob?.cancel()
    micVolumeJob = null
    micMuteJob?.cancel()
    micMuteJob = null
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
    appMuteJobs.remove(streamId)?.cancel()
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
    cancelOutputInteraction(clearLastSent = true)
    cancelMicInteraction(clearLastSent = true)
    val allStreamIds = (
      appVolumeJobs.keys +
        appMuteJobs.keys +
        appMoveJobs.keys +
        appSettleJobs.keys +
        activeAppLocks +
        lastSentAppVolumes.keys
      ).toList()
    for (id in allStreamIds) {
      cancelAppInteraction(id, clearLastSent = true)
      appMoveJobs.remove(id)?.cancel()
    }
    appInteractionGen.clear()
    super.onCleared()
  }

  private companion object {
    const val SLIDER_THROTTLE_MS = 60L
    const val SETTLE_WINDOW_MS = 260L
  }
}
