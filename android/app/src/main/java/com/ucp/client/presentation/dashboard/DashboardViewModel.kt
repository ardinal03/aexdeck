package com.ucp.client.presentation.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.MacroTile
import com.ucp.client.domain.model.VolumeState
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.MacroRepository
import com.ucp.client.domain.usecase.DisconnectHostUseCase
import com.ucp.client.domain.usecase.PingHostUseCase
import com.ucp.client.domain.usecase.RefreshVolumeUseCase
import com.ucp.client.domain.usecase.SendMacroUseCase
import com.ucp.client.domain.usecase.SetVolumeUseCase
import com.ucp.client.domain.usecase.ToggleMuteUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

data class DashboardUiState(
  val connectionState: ConnectionState = ConnectionState.Disconnected,
  val isLocalNetworkAvailable: Boolean = true,
  val volumeState: VolumeState = VolumeState(),
  val isDraggingVolume: Boolean = false,
  val macroTiles: ImmutableList<MacroTile> = persistentListOf(),
  val lastPingMs: Long? = null,
  val executingTileId: String? = null,
  val lastMessage: String = "Connected",
)

@HiltViewModel
class DashboardViewModel @Inject constructor(
  private val connectionRepository: ConnectionRepository,
  private val macroRepository: MacroRepository,
  private val pingHostUseCase: PingHostUseCase,
  private val disconnectHostUseCase: DisconnectHostUseCase,
  private val sendMacroUseCase: SendMacroUseCase,
  private val refreshVolumeUseCase: RefreshVolumeUseCase,
  private val setVolumeUseCase: SetVolumeUseCase,
  private val toggleMuteUseCase: ToggleMuteUseCase,
) : ViewModel() {

  private val _uiState = MutableStateFlow(
    DashboardUiState(
      connectionState = connectionRepository.connectionState.value,
      isLocalNetworkAvailable = connectionRepository.isLocalNetworkAvailable.value,
      volumeState = macroRepository.volumeState.value,
    ),
  )
  val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

  private var volumeDispatchJob: Job? = null
  private var volumeSettleJob: Job? = null
  private var muteToggleJob: Job? = null
  private var paceGateJob: Job? = null
  private var wakeDispatchWait: CompletableDeferred<Unit>? = null

  private var desiredVolume: Int? = null
  private var lastConfirmedVolume: Int? = macroRepository.volumeState.value
    .takeIf { it.synced }
    ?.displayVolume
  private var isSliderPressed: Boolean = false
  private var isVolumeInteractionLocked: Boolean = false
  private var interactionGeneration: Long = 0L

  init {
    viewModelScope.launch {
      macroRepository.ensureDefaultTiles()
      macroRepository.observeMacroTiles().collect { tiles ->
        _uiState.update { it.copy(macroTiles = tiles.toImmutableList()) }
      }
    }

    viewModelScope.launch {
      connectionRepository.connectionState.collect { state ->
        if (state !is ConnectionState.Connected) {
          resetVolumeInteractionState()
        }
        _uiState.update { current ->
          current.copy(
            connectionState = state,
            lastPingMs = if (state is ConnectionState.Connected) current.lastPingMs else null,
            isDraggingVolume = if (state is ConnectionState.Connected) current.isDraggingVolume else false,
          )
        }
        if (state is ConnectionState.Connected) {
          refreshVolume()
        }
      }
    }

    viewModelScope.launch {
      connectionRepository.isLocalNetworkAvailable.collect { available ->
        _uiState.update { it.copy(isLocalNetworkAvailable = available) }
      }
    }

    viewModelScope.launch {
      macroRepository.volumeState.collect { remoteVolume ->
        // Prevent external Ubuntu audio events or delayed echoes from fighting active slider drags
        // or the post-release settle window.
        if (isVolumeInteractionLocked) return@collect
        lastConfirmedVolume = remoteVolume.displayVolume
        _uiState.update { current ->
          current.copy(volumeState = remoteVolume)
        }
      }
    }
  }

  fun ping() {
    viewModelScope.launch {
      val result = pingHostUseCase()
      _uiState.update { current ->
        result.fold(
          onSuccess = { rttMs ->
            current.copy(
              lastPingMs = rttMs,
              lastMessage = "Pong received (${rttMs} ms)",
            )
          },
          onFailure = { err ->
            current.copy(lastMessage = "Ping failed: ${err.message}")
          },
        )
      }
    }
  }

  fun disconnect() {
    viewModelScope.launch {
      resetVolumeInteractionState()
      _uiState.update { it.copy(isDraggingVolume = false) }
      disconnectHostUseCase()
    }
  }

  fun executeTile(tile: MacroTile) {
    if (!tile.enabled || tile.action.isBlank()) {
      _uiState.update { it.copy(lastMessage = "${tile.title} is coming soon") }
      return
    }
    if (_uiState.value.executingTileId != null) return

    viewModelScope.launch {
      _uiState.update { it.copy(executingTileId = tile.id) }
      val res = sendMacroUseCase(macroId = tile.id, action = tile.action)
      _uiState.update {
        it.copy(
          executingTileId = null,
          lastMessage = if (res.success) {
            "${tile.title} executed"
          } else {
            "${tile.title} failed: ${res.error}"
          },
        )
      }
    }
  }

  fun reorderTiles(fromIndex: Int, toIndex: Int) {
    val current = _uiState.value.macroTiles.toMutableList()
    if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) return
    val moved = current.removeAt(fromIndex)
    current.add(toIndex, moved)
    val reindexed = current.mapIndexed { idx, tile -> tile.copy(position = idx) }
    _uiState.update { it.copy(macroTiles = reindexed.toImmutableList()) }

    viewModelScope.launch {
      macroRepository.reorderMacroTiles(reindexed.map { it.id })
    }
  }

  fun refreshVolume() {
    viewModelScope.launch {
      val res = refreshVolumeUseCase()
      if (!res.success && _uiState.value.connectionState is ConnectionState.Connected) {
        _uiState.update {
          it.copy(volumeState = it.volumeState.copy(available = false, synced = true))
        }
      }
    }
  }

  fun onVolumeSliderChange(rawLevel: Int) {
    val level = rawLevel.coerceIn(0, 100)

    // Cancel any pending post-release settle timer immediately so an earlier drag can never
    // unlock or overwrite the new drag with a stale remote snapshot.
    volumeSettleJob?.cancel()
    volumeSettleJob = null

    interactionGeneration++
    isSliderPressed = true
    isVolumeInteractionLocked = true
    desiredVolume = level

    _uiState.update { current ->
      val currentVol = current.volumeState
      val confirmedNonZero = lastConfirmedVolume?.takeIf { it > 0 }
      val nextLastNonZero = when {
        level > 0 -> level
        confirmedNonZero != null -> confirmedNonZero
        currentVol.volume > 0 -> currentVol.volume
        else -> currentVol.lastNonZeroVolume
      }
      current.copy(
        isDraggingVolume = true,
        volumeState = currentVol.copy(
          volume = level,
          muted = level == 0,
          lastNonZeroVolume = nextLastNonZero,
          synced = true,
        ),
      )
    }

    ensureVolumeDispatchLoopRunning()
  }

  fun onVolumeSliderChangeFinished() {
    if (!isSliderPressed && !isVolumeInteractionLocked) return
    val settledLevel = _uiState.value.volumeState.displayVolume
    isSliderPressed = false
    desiredVolume = settledLevel

    // Wake up any coalesce wait immediately so the final settled value dispatches right away
    // without cancelling an in-flight RPC on the TLS stream.
    wakeDispatchWait?.complete(Unit)

    if (volumeDispatchJob?.isActive == true) {
      return
    }

    if (settledLevel != lastConfirmedVolume) {
      ensureVolumeDispatchLoopRunning()
    } else {
      desiredVolume = null
      scheduleVolumeSettle(interactionGeneration)
    }
  }

  fun toggleVolumeMute() {
    val current = _uiState.value.volumeState
    if (!current.available) {
      refreshVolume()
      return
    }

    volumeSettleJob?.cancel()
    volumeSettleJob = null
    val generation = ++interactionGeneration
    isSliderPressed = false
    desiredVolume = null
    wakeDispatchWait?.complete(Unit)
    isVolumeInteractionLocked = true

    val currentlyMuted = current.muted || current.volume == 0
    val optimisticNext = if (currentlyMuted) {
      val restore = current.lastNonZeroVolume.takeIf { it > 0 } ?: DEFAULT_FALLBACK_VOLUME
      current.copy(volume = restore, muted = false, lastNonZeroVolume = restore, synced = true)
    } else {
      val saved = current.volume.takeIf { it > 0 } ?: current.lastNonZeroVolume
      current.copy(muted = true, lastNonZeroVolume = saved, synced = true)
    }
    _uiState.update { it.copy(isDraggingVolume = false, volumeState = optimisticNext) }

    val inFlightVolumeDispatch = volumeDispatchJob
    muteToggleJob?.cancel()
    muteToggleJob = viewModelScope.launch {
      inFlightVolumeDispatch?.join()
      if (generation != interactionGeneration) return@launch
      val res = toggleMuteUseCase()
      if (generation != interactionGeneration) return@launch
      if (!res.success) {
        isVolumeInteractionLocked = false
        _uiState.update { it.copy(lastMessage = "Volume toggle failed: ${res.error}") }
        refreshVolume()
      } else {
        val remote = macroRepository.volumeState.value
        if (res.output.isNotBlank() && remote.synced) {
          lastConfirmedVolume = remote.displayVolume
          _uiState.update { it.copy(volumeState = remote) }
        } else {
          lastConfirmedVolume = optimisticNext.displayVolume
        }
        scheduleVolumeSettle(generation)
      }
      muteToggleJob = null
    }
  }

  private fun ensureVolumeDispatchLoopRunning() {
    if (volumeDispatchJob?.isActive == true) return
    volumeDispatchJob = viewModelScope.launch {
      var lastDispatchFailed = false
      while (true) {
        // If a previous dispatch happened within the minimum pace interval and the user is still
        // dragging, wait only for the remaining pace window (waking immediately on release).
        val activeGate = paceGateJob
        if (activeGate != null && activeGate.isActive && isSliderPressed) {
          val wakeSignal = CompletableDeferred<Unit>()
          wakeDispatchWait = wakeSignal
          try {
            select<Unit> {
              activeGate.onJoin { }
              wakeSignal.onAwait { }
            }
          } finally {
            if (wakeDispatchWait === wakeSignal) {
              wakeDispatchWait = null
            }
          }
        }

        val target = desiredVolume ?: break
        desiredVolume = null

        if (target == lastConfirmedVolume) {
          lastDispatchFailed = false
          continue
        }

        // Dispatch immediately on the leading edge (0ms artificial wait), while running the
        // minimum interval gate concurrently with the RPC. Fast RTTs stay smoothly paced without
        // flooding pactl, and slower RTTs (>= 25ms) send the next coalesced target with 0ms wait.
        paceGateJob?.cancel()
        paceGateJob = viewModelScope.launch { delay(VOLUME_MIN_DISPATCH_INTERVAL_MS) }

        val res = setVolumeUseCase(target)
        if (res.success) {
          lastConfirmedVolume = target
          lastDispatchFailed = false
          val remote = macroRepository.volumeState.value
          if (res.output.isNotBlank() && remote.synced && remote.displayVolume == target) {
            _uiState.update { current ->
              if (current.volumeState.displayVolume == target) {
                current.copy(
                  volumeState = current.volumeState.copy(
                    lastNonZeroVolume = remote.lastNonZeroVolume,
                    sinkName = remote.sinkName.ifBlank { current.volumeState.sinkName },
                  ),
                )
              } else {
                current
              }
            }
          }
        } else {
          lastDispatchFailed = true
        }
      }

      if (!isSliderPressed && muteToggleJob?.isActive != true) {
        if (lastDispatchFailed) {
          isVolumeInteractionLocked = false
          _uiState.update { it.copy(isDraggingVolume = false) }
          refreshVolume()
        } else {
          scheduleVolumeSettle(interactionGeneration)
        }
      }
    }
  }

  private fun scheduleVolumeSettle(expectedGeneration: Long) {
    volumeSettleJob?.cancel()
    volumeSettleJob = viewModelScope.launch {
      delay(VOLUME_SETTLE_GRACE_MS)
      if (expectedGeneration != interactionGeneration || isSliderPressed) return@launch
      isVolumeInteractionLocked = false
      _uiState.update { current ->
        val remote = macroRepository.volumeState.value
        val reconciled = if (
          remote.synced &&
          (!remote.available || remote.displayVolume == current.volumeState.displayVolume)
        ) {
          remote
        } else {
          current.volumeState
        }
        current.copy(
          isDraggingVolume = false,
          volumeState = reconciled,
        )
      }
      volumeSettleJob = null
    }
  }

  private fun resetVolumeInteractionState() {
    volumeDispatchJob?.cancel()
    volumeDispatchJob = null
    volumeSettleJob?.cancel()
    volumeSettleJob = null
    muteToggleJob?.cancel()
    muteToggleJob = null
    paceGateJob?.cancel()
    paceGateJob = null
    wakeDispatchWait?.cancel()
    wakeDispatchWait = null
    desiredVolume = null
    lastConfirmedVolume = null
    isSliderPressed = false
    isVolumeInteractionLocked = false
    interactionGeneration++
  }

  private companion object {
    const val VOLUME_MIN_DISPATCH_INTERVAL_MS = 25L
    const val VOLUME_SETTLE_GRACE_MS = 220L
    const val DEFAULT_FALLBACK_VOLUME = 50
  }
}
