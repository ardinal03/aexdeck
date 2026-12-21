package com.aexdeck.client.presentation.display

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DisplayState
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.repository.ConnectionRepository
import com.aexdeck.client.domain.repository.DisplayRepository
import com.aexdeck.client.domain.repository.PreferencesRepository
import com.aexdeck.client.domain.usecase.RefreshDisplayStateUseCase
import com.aexdeck.client.domain.usecase.SetAllDisplaysBrightnessUseCase
import com.aexdeck.client.domain.usecase.SetDisplayBrightnessUseCase
import com.aexdeck.client.domain.usecase.SetLinkDisplaysUseCase
import com.aexdeck.client.domain.usecase.SetNightLightUseCase
import com.aexdeck.client.presentation.common.BannerSeverity
import com.aexdeck.client.presentation.common.InAppBanner
import com.aexdeck.client.presentation.common.InAppBannerController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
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
  val isTogglingNightLight: Boolean = false,
  val statusMessage: String = "",
  val banner: InAppBanner? = null,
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
      displayState = if (connectionRepository.extensionsState.value.isExtensionEnabled(HostExtensionsState.EXTENSION_DISPLAY)) {
        displayRepository.displayState.value
      } else {
        DisplayState()
      },
    ),
  )
  val uiState: StateFlow<DisplayUiState> = _uiState.asStateFlow()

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

  private val brightnessJobs = mutableMapOf<String, Job>()
  private val brightnessWakeSignals = mutableMapOf<String, CompletableDeferred<Unit>>()
  private val pendingBrightness = mutableMapOf<String, Int>()
  private val lastSentBrightness = mutableMapOf<String, Int>()
  private val activeBrightnessLocks = mutableSetOf<String>()
  private val isDraggingBrightness = mutableSetOf<String>()
  private val brightnessInteractionGen = mutableMapOf<String, Long>()
  private val brightnessThrottleMs = mutableMapOf<String, Long>()
  private val brightnessSettleMs = mutableMapOf<String, Long>()
  private val settleJobs = mutableMapOf<String, Job>()

  private var refreshJob: Job? = null
  private var nightLightToggleJob: Job? = null
  private var nightLightTempJob: Job? = null
  private var nightLightTempWakeSignal: CompletableDeferred<Unit>? = null
  private var pendingNightLightTemp: Int? = null
  private var lastSentNightLightTemp: Int? = null
  private var lastNightLightTempFailed: Boolean = false
  private var isNightLightTempLocked: Boolean = false
  private var isDraggingNightLightTemp: Boolean = false
  private var nightLightTempGen: Long = 0L
  private var nightLightTempSettleJob: Job? = null
  private val lastBrightnessFailed = mutableMapOf<String, Boolean>()

  init {
    viewModelScope.launch {
      preferencesRepository.preferences.collect { prefs ->
        _uiState.update { it.copy(linkDisplays = prefs.linkDisplays) }
      }
    }

    viewModelScope.launch {
      displayRepository.displayState.collect { remote ->
        if (!connectionRepository.extensionsState.value.isExtensionEnabled(HostExtensionsState.EXTENSION_DISPLAY)) {
          return@collect
        }
        clearUnlockedLastSentCaches()
        _uiState.update { current ->
          current.copy(displayState = mergeRemoteDisplayState(current.displayState, remote))
        }
      }
    }

    viewModelScope.launch {
      var wasEnabled = connectionRepository.extensionsState.value.isExtensionEnabled(HostExtensionsState.EXTENSION_DISPLAY)
      connectionRepository.extensionsState.collect { extState ->
        val isEnabled = extState.isExtensionEnabled(HostExtensionsState.EXTENSION_DISPLAY)
        if (extState.synced && !isEnabled) {
          cancelAllPendingInteractions()
          refreshJob?.cancel()
          refreshJob = null
          bannerController.dismiss()
          _uiState.update {
            it.copy(
              displayState = DisplayState(),
              isRefreshing = false,
              isTogglingNightLight = false,
            )
          }
        } else if (!wasEnabled && isEnabled && connectionRepository.connectionState.value is ConnectionState.Connected) {
          refresh()
        }
        wasEnabled = isEnabled
      }
    }

    viewModelScope.launch {
      var wasConnected = false
      connectionRepository.connectionState.collect { state ->
        if (state is ConnectionState.Connected) {
          if (!wasConnected) {
            wasConnected = true
            if (isDisplayControlEnabled()) {
              refresh()
            }
          }
        } else {
          wasConnected = false
          cancelAllPendingInteractions()
          refreshJob?.cancel()
          refreshJob = null
          bannerController.dismiss()
          _uiState.update { it.copy(isRefreshing = false) }
        }
      }
    }
  }

  private fun isDisplayControlEnabled(): Boolean =
    connectionRepository.connectionState.value is ConnectionState.Connected &&
      connectionRepository.extensionsState.value.isExtensionEnabled(HostExtensionsState.EXTENSION_DISPLAY)

  fun refresh() {
    if (!isDisplayControlEnabled()) return
    if (_uiState.value.isRefreshing || refreshJob?.isActive == true) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      _uiState.update { it.copy(isRefreshing = true) }
      bannerController.dismiss()
      try {
        val res = refreshDisplayStateUseCase()
        if (!res.success && isDisplayControlEnabled()) {
          bannerController.show(
            message = res.error.ifBlank { "Failed to refresh displays" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (refreshJob === coroutineContext[Job]) {
          refreshJob = null
          _uiState.update { current -> current.copy(isRefreshing = false) }
        }
      }
    }
    refreshJob = job
    job.start()
  }

  fun toggleLinkDisplays(enabled: Boolean) {
    cancelBrightnessJobs()
    lastSentBrightness.clear()
    _uiState.update { it.copy(linkDisplays = enabled) }
    viewModelScope.launch {
      setLinkDisplaysUseCase(enabled)
    }
  }

  fun applyPreset(percent: Int) {
    if (!isDisplayControlEnabled()) return
    if (_uiState.value.displayState.controllableDisplays.isEmpty()) return
    val clamped = percent.coerceIn(0, 100)
    cancelBrightnessJobs()
    lastSentBrightness.remove(TARGET_ALL)
    brightnessInteractionGen[TARGET_ALL] = (brightnessInteractionGen[TARGET_ALL] ?: 0L) + 1L
    optimisticallySetAllBrightness(clamped)
    activeBrightnessLocks.add(TARGET_ALL)
    pendingBrightness[TARGET_ALL] = clamped
    val allFast = isAllFastDisplays()
    brightnessThrottleMs[TARGET_ALL] = if (allFast) BUILTIN_THROTTLE_MS else EXTERNAL_THROTTLE_MS
    brightnessSettleMs[TARGET_ALL] = if (allFast) BUILTIN_SETTLE_MS else EXTERNAL_SETTLE_MS
    ensureBrightnessDispatchLoop(TARGET_ALL)
  }

  fun onMasterBrightnessChange(level: Int) {
    if (!isDisplayControlEnabled()) return
    val clamped = level.coerceIn(0, 100)
    val allFast = isAllFastDisplays()
    startOrUpdateBrightnessDrag(
      key = TARGET_ALL,
      level = clamped,
      throttleMs = if (allFast) BUILTIN_THROTTLE_MS else EXTERNAL_THROTTLE_MS,
      settleMs = if (allFast) BUILTIN_SETTLE_MS else EXTERNAL_SETTLE_MS,
    )
    optimisticallySetAllBrightness(clamped)
  }

  fun onMasterBrightnessFinished() {
    if (!isDisplayControlEnabled()) return
    flushBrightnessTarget(key = TARGET_ALL, isBuiltin = isAllFastDisplays())
  }

  fun onDisplayBrightnessChange(displayId: String, isBuiltin: Boolean, level: Int) {
    if (!isDisplayControlEnabled()) return
    val clamped = level.coerceIn(0, 100)
    val fast = isFastDisplay(displayId, isBuiltin)
    startOrUpdateBrightnessDrag(
      key = displayId,
      level = clamped,
      throttleMs = if (fast) BUILTIN_THROTTLE_MS else EXTERNAL_THROTTLE_MS,
      settleMs = if (fast) BUILTIN_SETTLE_MS else EXTERNAL_SETTLE_MS,
    )
    optimisticallySetSingleBrightness(displayId, clamped)
  }

  fun onDisplayBrightnessFinished(displayId: String, isBuiltin: Boolean) {
    if (!isDisplayControlEnabled()) return
    flushBrightnessTarget(key = displayId, isBuiltin = isFastDisplay(displayId, isBuiltin))
  }

  private fun startOrUpdateBrightnessDrag(
    key: String,
    level: Int,
    throttleMs: Long,
    settleMs: Long,
  ) {
    brightnessInteractionGen[key] = (brightnessInteractionGen[key] ?: 0L) + 1L
    isDraggingBrightness.add(key)
    activeBrightnessLocks.add(key)
    settleJobs.remove(key)?.cancel()
    pendingBrightness[key] = level
    brightnessThrottleMs[key] = throttleMs
    brightnessSettleMs[key] = settleMs
    ensureBrightnessDispatchLoop(key)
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
    if (!isDisplayControlEnabled()) return
    if (nightLightToggleJob?.isActive == true) return
    bannerController.dismiss()
    _uiState.update { current ->
      current.copy(
        isTogglingNightLight = true,
        displayState = current.displayState.copy(
          nightLight = current.displayState.nightLight.copy(
            enabled = enabled,
            active = enabled,
          ),
        ),
      )
    }
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      try {
        val res = setNightLightUseCase(enabled = enabled)
        if (!res.success && isDisplayControlEnabled()) {
          _uiState.update { current ->
            val remote = displayRepository.displayState.value
            val merged = mergeRemoteDisplayState(current.displayState, remote)
            current.copy(
              displayState = current.displayState.copy(nightLight = merged.nightLight),
            )
          }
          bannerController.show(
            message = res.error.ifBlank { "Failed to toggle Night Light" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (nightLightToggleJob === coroutineContext[Job]) {
          nightLightToggleJob = null
          _uiState.update { it.copy(isTogglingNightLight = false) }
        }
      }
    }
    nightLightToggleJob = job
    job.start()
  }

  fun onNightLightTemperatureChange(temperature: Int) {
    if (!isDisplayControlEnabled()) return
    val nl = _uiState.value.displayState.nightLight
    val clamped = temperature.coerceIn(nl.minTemperature, nl.maxTemperature)
    nightLightTempGen += 1L
    isDraggingNightLightTemp = true
    isNightLightTempLocked = true
    nightLightTempSettleJob?.cancel()
    nightLightTempSettleJob = null
    pendingNightLightTemp = clamped

    _uiState.update { current ->
      current.copy(
        displayState = current.displayState.copy(
          nightLight = current.displayState.nightLight.copy(temperature = clamped),
        ),
      )
    }

    ensureNightLightTempDispatchLoop()
  }

  fun onNightLightTemperatureFinished() {
    if (!isDisplayControlEnabled()) return
    isDraggingNightLightTemp = false
    val finalTemp = pendingNightLightTemp ?: _uiState.value.displayState.nightLight.temperature
    if (finalTemp != lastSentNightLightTemp) {
      pendingNightLightTemp = finalTemp
    }
    nightLightTempWakeSignal?.complete(Unit)
    if (nightLightTempJob?.isActive == true) {
      // Active loop will wake from throttle delay, drain pendingNightLightTemp, and schedule settle.
    } else if (pendingNightLightTemp != null) {
      ensureNightLightTempDispatchLoop()
    } else if (isNightLightTempLocked) {
      scheduleNightLightTempSettle(generation = nightLightTempGen)
    }
  }

  private fun ensureNightLightTempDispatchLoop() {
    if (!isDisplayControlEnabled()) return
    if (nightLightTempJob?.isActive == true) return
    nightLightTempJob = viewModelScope.launch {
      try {
        while (true) {
          if (isDraggingNightLightTemp) {
            awaitNightLightThrottleOrRelease(NIGHT_LIGHT_THROTTLE_MS)
          }
          if (!isDisplayControlEnabled()) break
          val target = pendingNightLightTemp ?: break
          pendingNightLightTemp = null
          if (target != lastSentNightLightTemp) {
            val res = setNightLightUseCase(temperature = target)
            if (!isDisplayControlEnabled()) break
            if (res.success) {
              lastSentNightLightTemp = target
              lastNightLightTempFailed = false
              bannerController.dismiss()
            } else {
              lastSentNightLightTemp = null
              lastNightLightTempFailed = true
              bannerController.show(
                message = res.error.ifBlank { "Failed to set Night Light temperature" },
                severity = BannerSeverity.ERROR,
              )
            }
          }
          if (pendingNightLightTemp == null) break
        }
      } finally {
        if (nightLightTempJob === coroutineContext[Job]) {
          nightLightTempJob = null
        }
        if (isActive && isDisplayControlEnabled()) {
          if (!isDraggingNightLightTemp && pendingNightLightTemp == null && isNightLightTempLocked) {
            scheduleNightLightTempSettle(generation = nightLightTempGen)
          } else if (pendingNightLightTemp != null) {
            ensureNightLightTempDispatchLoop()
          }
        }
      }
    }
  }

  private suspend fun awaitNightLightThrottleOrRelease(throttleMs: Long) {
    if (throttleMs <= 0L || !isDraggingNightLightTemp) return
    val wake = CompletableDeferred<Unit>()
    nightLightTempWakeSignal = wake
    try {
      withTimeoutOrNull(throttleMs) {
        wake.await()
      }
    } finally {
      if (nightLightTempWakeSignal === wake) {
        nightLightTempWakeSignal = null
      }
    }
  }

  private fun scheduleNightLightTempSettle(generation: Long) {
    nightLightTempSettleJob?.cancel()
    nightLightTempSettleJob = viewModelScope.launch {
      delay(SETTLE_WINDOW_MS)
      if (isDraggingNightLightTemp || nightLightTempGen != generation) {
        return@launch
      }
      isNightLightTempLocked = false
      val shouldForceRemote = lastNightLightTempFailed
      lastNightLightTempFailed = false
      nightLightTempSettleJob = null
      if (shouldForceRemote) {
        _uiState.update { current ->
          val remote = displayRepository.displayState.value
          if (remote.synced) {
            current.copy(
              displayState = current.displayState.copy(
                nightLight = current.displayState.nightLight.copy(temperature = remote.nightLight.temperature),
              ),
            )
          } else {
            current
          }
        }
      }
    }
  }

  private fun ensureBrightnessDispatchLoop(key: String) {
    if (!isDisplayControlEnabled()) return
    if (brightnessJobs[key]?.isActive == true) return
    brightnessJobs[key] = viewModelScope.launch {
      try {
        while (true) {
          if (!isDisplayControlEnabled()) break
          val next = pendingBrightness.remove(key) ?: break
          if (next != lastSentBrightness[key]) {
            dispatchBrightness(key = key, level = next)
          }
          if (!isDisplayControlEnabled()) break
          if (isDraggingBrightness.contains(key)) {
            val throttleMs = brightnessThrottleMs[key] ?: EXTERNAL_THROTTLE_MS
            awaitBrightnessThrottleOrRelease(key, throttleMs)
          }
          if (!pendingBrightness.containsKey(key)) break
        }
      } finally {
        if (brightnessJobs[key] === coroutineContext[Job]) {
          brightnessJobs.remove(key)
        }
        if (isActive && isDisplayControlEnabled()) {
          if (!isDraggingBrightness.contains(key) && !pendingBrightness.containsKey(key) && activeBrightnessLocks.contains(key)) {
            val gen = brightnessInteractionGen[key] ?: 0L
            val settleMs = brightnessSettleMs[key] ?: EXTERNAL_SETTLE_MS
            scheduleBrightnessSettle(key = key, generation = gen, settleMs = settleMs)
          } else if (pendingBrightness.containsKey(key)) {
            ensureBrightnessDispatchLoop(key)
          }
        }
      }
    }
  }

  private suspend fun awaitBrightnessThrottleOrRelease(key: String, throttleMs: Long) {
    if (throttleMs <= 0L || !isDraggingBrightness.contains(key)) return
    val wake = CompletableDeferred<Unit>()
    brightnessWakeSignals[key] = wake
    try {
      withTimeoutOrNull(throttleMs) {
        wake.await()
      }
    } finally {
      if (brightnessWakeSignals[key] === wake) {
        brightnessWakeSignals.remove(key)
      }
    }
  }

  private fun flushBrightnessTarget(key: String, isBuiltin: Boolean) {
    isDraggingBrightness.remove(key)
    val settleMs = if (isBuiltin) BUILTIN_SETTLE_MS else EXTERNAL_SETTLE_MS
    brightnessSettleMs[key] = settleMs
    val currentLevel = pendingBrightness[key] ?: when (key) {
      TARGET_ALL -> _uiState.value.displayState.masterBrightness
      else -> _uiState.value.displayState.displays.firstOrNull { it.id == key }?.brightness
    }
    if (currentLevel != null && currentLevel != lastSentBrightness[key]) {
      pendingBrightness[key] = currentLevel
    }
    brightnessWakeSignals.remove(key)?.complete(Unit)
    if (brightnessJobs[key]?.isActive == true) {
      // Active loop will wake from throttle delay, drain pendingBrightness[key], and schedule settle.
    } else if (pendingBrightness.containsKey(key)) {
      ensureBrightnessDispatchLoop(key)
    } else if (activeBrightnessLocks.contains(key)) {
      val gen = brightnessInteractionGen[key] ?: 0L
      scheduleBrightnessSettle(key = key, generation = gen, settleMs = settleMs)
    }
  }

  private suspend fun dispatchBrightness(key: String, level: Int) {
    if (!isDisplayControlEnabled()) return
    val res = if (key == TARGET_ALL) {
      setAllDisplaysBrightnessUseCase(level)
    } else {
      setDisplayBrightnessUseCase(displayId = key, brightness = level)
    }
    if (!isDisplayControlEnabled()) return
    if (res.success) {
      lastSentBrightness[key] = level
      lastBrightnessFailed[key] = false
      if (key == TARGET_ALL) {
        lastSentBrightness.keys.retainAll(setOf(TARGET_ALL))
      } else {
        lastSentBrightness.remove(TARGET_ALL)
      }
      bannerController.dismiss()
    } else {
      lastSentBrightness.remove(key)
      lastBrightnessFailed[key] = true
      bannerController.show(
        message = res.error.ifBlank { "Brightness update failed" },
        severity = BannerSeverity.ERROR,
      )
    }
  }

  private fun scheduleBrightnessSettle(
    key: String,
    generation: Long,
    settleMs: Long = EXTERNAL_SETTLE_MS,
  ) {
    settleJobs[key]?.cancel()
    settleJobs[key] = viewModelScope.launch {
      delay(settleMs)
      if (isDraggingBrightness.contains(key) || brightnessInteractionGen[key] != generation) {
        return@launch
      }
      activeBrightnessLocks.remove(key)
      val shouldForceRemote = lastBrightnessFailed.remove(key) == true
      settleJobs.remove(key)
      if (shouldForceRemote) {
        _uiState.update { current ->
          val remote = displayRepository.displayState.value
          if (!remote.synced) return@update current
          val remoteById = remote.displays.associateBy { it.id }
          val reconciledDisplays = current.displayState.displays.map { localDisp ->
            val affectedByKey = key == TARGET_ALL || localDisp.id == key
            val remoteDisp = remoteById[localDisp.id]
            if (affectedByKey && remoteDisp != null && remoteDisp.available) {
              localDisp.copy(brightness = remoteDisp.brightness)
            } else {
              localDisp
            }
          }
          current.copy(displayState = current.displayState.copy(displays = reconciledDisplays))
        }
      }
    }
  }

  private fun clearUnlockedLastSentCaches() {
    if (!activeBrightnessLocks.contains(TARGET_ALL)) {
      lastSentBrightness.keys.removeAll { key -> !activeBrightnessLocks.contains(key) }
    }
    if (!isNightLightTempLocked) {
      lastSentNightLightTemp = null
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
    brightnessWakeSignals.values.forEach { it.cancel() }
    brightnessWakeSignals.clear()
    settleJobs.values.forEach { it.cancel() }
    settleJobs.clear()
    pendingBrightness.clear()
    isDraggingBrightness.clear()
    activeBrightnessLocks.clear()
    brightnessThrottleMs.clear()
    brightnessSettleMs.clear()
    lastBrightnessFailed.clear()
  }

  private fun cancelAllPendingInteractions() {
    cancelBrightnessJobs()
    lastSentBrightness.clear()
    nightLightToggleJob?.cancel()
    nightLightToggleJob = null
    if (_uiState.value.isTogglingNightLight) {
      _uiState.update { it.copy(isTogglingNightLight = false) }
    }
    nightLightTempJob?.cancel()
    nightLightTempJob = null
    nightLightTempWakeSignal?.cancel()
    nightLightTempWakeSignal = null
    nightLightTempSettleJob?.cancel()
    nightLightTempSettleJob = null
    pendingNightLightTemp = null
    isDraggingNightLightTemp = false
    isNightLightTempLocked = false
    lastSentNightLightTemp = null
    lastNightLightTempFailed = false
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
