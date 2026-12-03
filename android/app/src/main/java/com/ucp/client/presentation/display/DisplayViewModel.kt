package com.ucp.client.presentation.display

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DisplayState
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.DisplayRepository
import com.ucp.client.domain.repository.PreferencesRepository
import com.ucp.client.domain.usecase.RefreshDisplayStateUseCase
import com.ucp.client.domain.usecase.SetAllDisplaysBrightnessUseCase
import com.ucp.client.domain.usecase.SetDisplayBrightnessUseCase
import com.ucp.client.domain.usecase.SetLinkDisplaysUseCase
import com.ucp.client.domain.usecase.SetNightLightUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BrightnessPreset(
  val label: String,
  val percent: Int,
)

val DEFAULT_BRIGHTNESS_PRESETS: List<BrightnessPreset> = listOf(
  BrightnessPreset(label = "Night", percent = 15),
  BrightnessPreset(label = "Dim", percent = 40),
  BrightnessPreset(label = "Normal", percent = 75),
  BrightnessPreset(label = "Max", percent = 100),
)

data class DisplayUiState(
  val displayState: DisplayState = DisplayState(),
  val linkDisplays: Boolean = true,
  val isRefreshing: Boolean = false,
  val statusMessage: String = "",
)

@HiltViewModel
class DisplayViewModel @Inject constructor(
  private val connectionRepository: ConnectionRepository,
  private val displayRepository: DisplayRepository,
  private val preferencesRepository: PreferencesRepository,
  private val refreshDisplayStateUseCase: RefreshDisplayStateUseCase,
  private val setDisplayBrightnessUseCase: SetDisplayBrightnessUseCase,
  private val setAllDisplaysBrightnessUseCase: SetAllDisplaysBrightnessUseCase,
  private val setNightLightUseCase: SetNightLightUseCase,
  private val setLinkDisplaysUseCase: SetLinkDisplaysUseCase,
) : ViewModel() {

  private val _uiState = MutableStateFlow(
    DisplayUiState(
      displayState = displayRepository.displayState.value,
    ),
  )
  val uiState: StateFlow<DisplayUiState> = _uiState.asStateFlow()

  private val brightnessJobs = mutableMapOf<String, Job>()
  private val pendingBrightness = mutableMapOf<String, Int>()
  private val lastSentBrightness = mutableMapOf<String, Int>()
  private val activeBrightnessLocks = mutableSetOf<String>()
  private val settleJobs = mutableMapOf<String, Job>()

  private var nightLightTempJob: Job? = null
  private var pendingNightLightTemp: Int? = null
  private var lastSentNightLightTemp: Int? = null
  private var isNightLightTempLocked: Boolean = false
  private var nightLightTempSettleJob: Job? = null

  init {
    viewModelScope.launch {
      preferencesRepository.preferences.collect { prefs ->
        _uiState.update { it.copy(linkDisplays = prefs.linkDisplays) }
      }
    }

    viewModelScope.launch {
      displayRepository.displayState.collect { remote ->
        _uiState.update { current ->
          current.copy(displayState = mergeRemoteDisplayState(current.displayState, remote))
        }
      }
    }

    viewModelScope.launch {
      connectionRepository.connectionState.collect { state ->
        if (state !is ConnectionState.Connected) {
          cancelAllPendingInteractions()
        }
      }
    }

    refresh()
  }

  fun refresh() {
    if (_uiState.value.isRefreshing) return
    viewModelScope.launch {
      _uiState.update { it.copy(isRefreshing = true, statusMessage = "") }
      val res = refreshDisplayStateUseCase()
      _uiState.update { current ->
        current.copy(
          isRefreshing = false,
          statusMessage = if (res.success) "" else res.error.ifBlank { "Failed to refresh displays" },
        )
      }
    }
  }

  fun toggleLinkDisplays(enabled: Boolean) {
    _uiState.update { it.copy(linkDisplays = enabled) }
    viewModelScope.launch {
      setLinkDisplaysUseCase(enabled)
    }
  }

  fun applyPreset(percent: Int) {
    val clamped = percent.coerceIn(0, 100)
    cancelBrightnessJobs()
    optimisticallySetAllBrightness(clamped)
    activeBrightnessLocks.add(TARGET_ALL)
    lastSentBrightness[TARGET_ALL] = clamped

    brightnessJobs[TARGET_ALL] = viewModelScope.launch {
      val res = setAllDisplaysBrightnessUseCase(clamped)
      if (!res.success) {
        _uiState.update { it.copy(statusMessage = res.error.ifBlank { "Failed to apply preset" }) }
      } else {
        _uiState.update { it.copy(statusMessage = "") }
      }
      scheduleBrightnessSettle(TARGET_ALL)
    }
  }

  fun onMasterBrightnessChange(level: Int) {
    val clamped = level.coerceIn(0, 100)
    activeBrightnessLocks.add(TARGET_ALL)
    settleJobs.remove(TARGET_ALL)?.cancel()
    optimisticallySetAllBrightness(clamped)
    pendingBrightness[TARGET_ALL] = clamped
    val allFast = isAllFastDisplays()
    val throttleMs = if (allFast) BUILTIN_THROTTLE_MS else EXTERNAL_THROTTLE_MS
    scheduleBrightnessDispatch(key = TARGET_ALL, isBuiltin = allFast, throttleMs = throttleMs)
  }

  fun onMasterBrightnessFinished() {
    flushBrightnessTarget(key = TARGET_ALL, isBuiltin = isAllFastDisplays())
  }

  fun onDisplayBrightnessChange(displayId: String, isBuiltin: Boolean, level: Int) {
    val clamped = level.coerceIn(0, 100)
    activeBrightnessLocks.add(displayId)
    settleJobs.remove(displayId)?.cancel()
    optimisticallySetSingleBrightness(displayId, clamped)
    pendingBrightness[displayId] = clamped
    val fast = isFastDisplay(displayId, isBuiltin)
    val throttleMs = if (fast) BUILTIN_THROTTLE_MS else EXTERNAL_THROTTLE_MS
    scheduleBrightnessDispatch(key = displayId, isBuiltin = fast, throttleMs = throttleMs)
  }

  fun onDisplayBrightnessFinished(displayId: String, isBuiltin: Boolean) {
    flushBrightnessTarget(key = displayId, isBuiltin = isFastDisplay(displayId, isBuiltin))
  }

  private fun isFastDisplay(displayId: String, isBuiltin: Boolean): Boolean {
    if (isBuiltin) return true
    val backend = _uiState.value.displayState.displays.firstOrNull { it.id == displayId }?.backend
    return backend == BACKEND_MUTTER_GAMMA
  }

  private fun isAllFastDisplays(): Boolean {
    val controllable = _uiState.value.displayState.controllableDisplays
    if (controllable.isEmpty()) return false
    return controllable.all { it.isBuiltin || it.backend == BACKEND_MUTTER_GAMMA }
  }

  fun toggleNightLight(enabled: Boolean) {
    _uiState.update { current ->
      current.copy(
        displayState = current.displayState.copy(
          nightLight = current.displayState.nightLight.copy(
            enabled = enabled,
            active = enabled,
          ),
        ),
        statusMessage = "",
      )
    }
    viewModelScope.launch {
      val res = setNightLightUseCase(enabled = enabled)
      if (!res.success) {
        _uiState.update {
          it.copy(
            displayState = displayRepository.displayState.value,
            statusMessage = res.error.ifBlank { "Failed to toggle Night Light" },
          )
        }
      }
    }
  }

  fun onNightLightTemperatureChange(temperature: Int) {
    val nl = _uiState.value.displayState.nightLight
    val clamped = temperature.coerceIn(nl.minTemperature, nl.maxTemperature)
    isNightLightTempLocked = true
    nightLightTempSettleJob?.cancel()
    pendingNightLightTemp = clamped

    _uiState.update { current ->
      current.copy(
        displayState = current.displayState.copy(
          nightLight = current.displayState.nightLight.copy(temperature = clamped),
        ),
      )
    }

    if (nightLightTempJob?.isActive != true) {
      nightLightTempJob = viewModelScope.launch {
        while (true) {
          delay(NIGHT_LIGHT_THROTTLE_MS)
          val target = pendingNightLightTemp ?: break
          pendingNightLightTemp = null
          if (target != lastSentNightLightTemp) {
            lastSentNightLightTemp = target
            val res = setNightLightUseCase(temperature = target)
            if (!res.success) {
              _uiState.update { it.copy(statusMessage = res.error.ifBlank { "Failed to set Night Light temperature" }) }
            }
          }
          if (pendingNightLightTemp == null) break
        }
      }
    }
  }

  fun onNightLightTemperatureFinished() {
    val finalTemp = pendingNightLightTemp ?: _uiState.value.displayState.nightLight.temperature
    pendingNightLightTemp = null
    nightLightTempJob?.cancel()
    nightLightTempJob = viewModelScope.launch {
      if (finalTemp != lastSentNightLightTemp) {
        lastSentNightLightTemp = finalTemp
        val res = setNightLightUseCase(temperature = finalTemp)
        if (!res.success) {
          _uiState.update { it.copy(statusMessage = res.error.ifBlank { "Failed to set Night Light temperature" }) }
        }
      }
      nightLightTempSettleJob?.cancel()
      nightLightTempSettleJob = launch {
        delay(SETTLE_WINDOW_MS)
        isNightLightTempLocked = false
        _uiState.update { current ->
          current.copy(displayState = mergeRemoteDisplayState(current.displayState, displayRepository.displayState.value))
        }
      }
    }
  }

  private fun scheduleBrightnessDispatch(key: String, isBuiltin: Boolean, throttleMs: Long) {
    if (brightnessJobs[key]?.isActive == true) return
    brightnessJobs[key] = viewModelScope.launch {
      while (true) {
        val next = pendingBrightness.remove(key) ?: break
        if (next != lastSentBrightness[key]) {
          lastSentBrightness[key] = next
          dispatchBrightness(key = key, level = next)
        }
        delay(throttleMs)
        if (!pendingBrightness.containsKey(key)) break
      }
    }
  }

  private fun flushBrightnessTarget(key: String, isBuiltin: Boolean) {
    val currentLevel = pendingBrightness.remove(key) ?: when (key) {
      TARGET_ALL -> _uiState.value.displayState.masterBrightness
      else -> _uiState.value.displayState.displays.firstOrNull { it.id == key }?.brightness
    }
    brightnessJobs[key]?.cancel()
    brightnessJobs[key] = viewModelScope.launch {
      if (currentLevel != null && currentLevel != lastSentBrightness[key]) {
        lastSentBrightness[key] = currentLevel
        dispatchBrightness(key = key, level = currentLevel)
      }
      scheduleBrightnessSettle(key, settleMs = if (isBuiltin) BUILTIN_SETTLE_MS else EXTERNAL_SETTLE_MS)
    }
  }

  private suspend fun dispatchBrightness(key: String, level: Int) {
    val res = if (key == TARGET_ALL) {
      setAllDisplaysBrightnessUseCase(level)
    } else {
      setDisplayBrightnessUseCase(displayId = key, brightness = level)
    }
    if (!res.success) {
      _uiState.update { it.copy(statusMessage = res.error.ifBlank { "Brightness update failed" }) }
    } else {
      _uiState.update { it.copy(statusMessage = "") }
    }
  }

  private fun scheduleBrightnessSettle(key: String, settleMs: Long = EXTERNAL_SETTLE_MS) {
    settleJobs[key]?.cancel()
    settleJobs[key] = viewModelScope.launch {
      delay(settleMs)
      activeBrightnessLocks.remove(key)
      _uiState.update { current ->
        current.copy(displayState = mergeRemoteDisplayState(current.displayState, displayRepository.displayState.value))
      }
    }
  }

  private fun optimisticallySetAllBrightness(level: Int) {
    _uiState.update { current ->
      val updatedDisplays = current.displayState.displays.map { d ->
        if (d.available) d.copy(brightness = level) else d
      }
      current.copy(displayState = current.displayState.copy(displays = updatedDisplays))
    }
  }

  private fun optimisticallySetSingleBrightness(displayId: String, level: Int) {
    _uiState.update { current ->
      val updatedDisplays = current.displayState.displays.map { d ->
        if (d.id == displayId) d.copy(brightness = level) else d
      }
      current.copy(displayState = current.displayState.copy(displays = updatedDisplays))
    }
  }

  private fun mergeRemoteDisplayState(local: DisplayState, remote: DisplayState): DisplayState {
    if (activeBrightnessLocks.isEmpty() && !isNightLightTempLocked) {
      return remote
    }
    val localById = local.displays.associateBy { it.id }
    val mergedDisplays = remote.displays.map { remoteDisp ->
      val locked = activeBrightnessLocks.contains(TARGET_ALL) || activeBrightnessLocks.contains(remoteDisp.id)
      val localDisp = localById[remoteDisp.id]
      if (locked && localDisp != null && remoteDisp.available) {
        remoteDisp.copy(brightness = localDisp.brightness)
      } else {
        remoteDisp
      }
    }
    val mergedNightLight = if (isNightLightTempLocked) {
      remote.nightLight.copy(temperature = local.nightLight.temperature)
    } else {
      remote.nightLight
    }
    return remote.copy(displays = mergedDisplays, nightLight = mergedNightLight)
  }

  private fun cancelBrightnessJobs() {
    brightnessJobs.values.forEach { it.cancel() }
    brightnessJobs.clear()
    settleJobs.values.forEach { it.cancel() }
    settleJobs.clear()
    pendingBrightness.clear()
    activeBrightnessLocks.clear()
  }

  private fun cancelAllPendingInteractions() {
    cancelBrightnessJobs()
    nightLightTempJob?.cancel()
    nightLightTempJob = null
    nightLightTempSettleJob?.cancel()
    nightLightTempSettleJob = null
    pendingNightLightTemp = null
    isNightLightTempLocked = false
  }

  override fun onCleared() {
    cancelAllPendingInteractions()
    super.onCleared()
  }

  private companion object {
    const val TARGET_ALL = "all"
    const val BACKEND_MUTTER_GAMMA = "mutter_gamma"
    const val BUILTIN_THROTTLE_MS = 40L
    const val EXTERNAL_THROTTLE_MS = 180L
    const val NIGHT_LIGHT_THROTTLE_MS = 100L
    const val BUILTIN_SETTLE_MS = 220L
    const val EXTERNAL_SETTLE_MS = 450L
    const val SETTLE_WINDOW_MS = 320L
  }
}
