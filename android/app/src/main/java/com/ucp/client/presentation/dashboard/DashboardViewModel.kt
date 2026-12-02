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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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

  private var volumeSendJob: Job? = null
  private var pendingDragVolume: Int? = null
  private var lastDispatchedVolume: Int? = null
  private var lastDispatchTimeMs: Long = 0L

  init {
    viewModelScope.launch {
      macroRepository.ensureDefaultTiles()
      macroRepository.observeMacroTiles().collect { tiles ->
        _uiState.update { it.copy(macroTiles = tiles.toImmutableList()) }
      }
    }

    viewModelScope.launch {
      connectionRepository.connectionState.collect { state ->
        _uiState.update { current ->
          current.copy(
            connectionState = state,
            lastPingMs = if (state is ConnectionState.Connected) current.lastPingMs else null,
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
        _uiState.update { current ->
          // Prevent external Ubuntu audio events from fighting active slider drags.
          if (current.isDraggingVolume) {
            current
          } else {
            lastDispatchedVolume = remoteVolume.displayVolume
            current.copy(volumeState = remoteVolume)
          }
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
      volumeSendJob?.cancel()
      pendingDragVolume = null
      lastDispatchedVolume = null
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
    val currentVol = _uiState.value.volumeState
    val nextLastNonZero = when {
      level > 0 -> level
      currentVol.volume > 0 -> currentVol.volume
      else -> currentVol.lastNonZeroVolume
    }

    _uiState.update {
      it.copy(
        isDraggingVolume = true,
        volumeState = it.volumeState.copy(
          volume = level,
          muted = level == 0,
          lastNonZeroVolume = nextLastNonZero,
          synced = true,
        ),
      )
    }

    if (level == lastDispatchedVolume) return
    pendingDragVolume = level

    val now = System.currentTimeMillis()
    if (volumeSendJob?.isActive != true) {
      val waitMs = (VOLUME_THROTTLE_MS - (now - lastDispatchTimeMs)).coerceAtLeast(0L)
      volumeSendJob = viewModelScope.launch {
        if (waitMs > 0L) delay(waitMs)
        flushPendingDragVolume()
      }
    }
  }

  fun onVolumeSliderChangeFinished() {
    val settledLevel = _uiState.value.volumeState.displayVolume
    volumeSendJob?.cancel()
    pendingDragVolume = null
    viewModelScope.launch {
      if (settledLevel != lastDispatchedVolume) {
        lastDispatchedVolume = settledLevel
        lastDispatchTimeMs = System.currentTimeMillis()
        setVolumeUseCase(settledLevel)
      }
      delay(VOLUME_SETTLE_GRACE_MS)
      _uiState.update { current ->
        val remote = macroRepository.volumeState.value
        current.copy(
          isDraggingVolume = false,
          volumeState = if (remote.synced) remote else current.volumeState,
        )
      }
    }
  }

  fun toggleVolumeMute() {
    val current = _uiState.value.volumeState
    if (!current.available) {
      refreshVolume()
      return
    }
    val currentlyMuted = current.muted || current.volume == 0
    val optimisticNext = if (currentlyMuted) {
      val restore = current.lastNonZeroVolume.takeIf { it > 0 } ?: DEFAULT_FALLBACK_VOLUME
      current.copy(volume = restore, muted = false, lastNonZeroVolume = restore, synced = true)
    } else {
      val saved = current.volume.takeIf { it > 0 } ?: current.lastNonZeroVolume
      current.copy(muted = true, lastNonZeroVolume = saved, synced = true)
    }
    _uiState.update { it.copy(volumeState = optimisticNext) }

    viewModelScope.launch {
      val res = toggleMuteUseCase()
      if (!res.success) {
        _uiState.update { it.copy(lastMessage = "Volume toggle failed: ${res.error}") }
        refreshVolume()
      }
    }
  }

  private suspend fun flushPendingDragVolume() {
    while (true) {
      val target = pendingDragVolume ?: break
      pendingDragVolume = null
      if (target == lastDispatchedVolume) continue
      lastDispatchedVolume = target
      lastDispatchTimeMs = System.currentTimeMillis()
      setVolumeUseCase(target)
      if (pendingDragVolume != null) {
        delay(VOLUME_THROTTLE_MS)
      }
    }
  }

  private companion object {
    const val VOLUME_THROTTLE_MS = 50L
    const val VOLUME_SETTLE_GRACE_MS = 180L
    const val DEFAULT_FALLBACK_VOLUME = 50
  }
}
