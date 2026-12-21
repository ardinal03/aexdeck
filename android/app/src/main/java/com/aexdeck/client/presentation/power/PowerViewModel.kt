package com.aexdeck.client.presentation.power

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aexdeck.client.domain.model.BatteryState
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.FanMode
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.model.PowerProfile
import com.aexdeck.client.domain.model.PowerState
import com.aexdeck.client.domain.model.SystemPowerAction
import com.aexdeck.client.domain.repository.BatteryRepository
import com.aexdeck.client.domain.repository.ConnectionRepository
import com.aexdeck.client.domain.repository.PowerRepository
import com.aexdeck.client.domain.usecase.ExecutePowerActionUseCase
import com.aexdeck.client.domain.usecase.GetBatteryStateUseCase
import com.aexdeck.client.domain.usecase.GetPowerStateUseCase
import com.aexdeck.client.domain.usecase.RefreshBatteryStateUseCase
import com.aexdeck.client.domain.usecase.RefreshPowerStateUseCase
import com.aexdeck.client.domain.usecase.SendMacroUseCase
import com.aexdeck.client.domain.usecase.SetFanModeUseCase
import com.aexdeck.client.domain.usecase.SetPowerProfileUseCase
import com.aexdeck.client.presentation.common.BannerSeverity
import com.aexdeck.client.presentation.common.InAppBanner
import com.aexdeck.client.presentation.common.InAppBannerController
import com.aexdeck.client.presentation.dashboard.DashboardViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PowerUiState(
  val powerState: PowerState = PowerState(),
  val batteryState: BatteryState = BatteryState(),
  val extensionsState: HostExtensionsState = HostExtensionsState(),
  val focusedBatteryDeviceId: String? = null,
  val isRefreshing: Boolean = false,
  val isSettingProfile: Boolean = false,
  val isTogglingFan: Boolean = false,
  val isLockExecuting: Boolean = false,
  val pendingLockConfirm: Boolean = false,
  val executingPowerAction: SystemPowerAction? = null,
  val pendingConfirmAction: SystemPowerAction? = null,
  val banner: InAppBanner? = null,
) {
  val powerEnabled: Boolean
    get() = extensionsState.isExtensionEnabled(HostExtensionsState.EXTENSION_POWER)

  val batteryEnabled: Boolean
    get() = extensionsState.isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)

  val topBarTitle: String
    get() = if (!powerEnabled && batteryEnabled) "Batteries" else "Power & Thermal"

  val topBarSubtitle: String
    get() {
      if (!powerEnabled && batteryEnabled) return "Batteries & peripherals"
      val parts = mutableListOf<String>()
      powerState.activeProfile?.let { parts += it.label }
      if (powerState.fan.supported) {
        parts += when (powerState.fan.mode) {
          FanMode.MAX -> "Fan Max"
          FanMode.AUTO -> "Fan Auto"
          FanMode.MANUAL -> "Fan Manual"
          FanMode.UNKNOWN -> "Fan"
        }
      }
      return if (parts.isEmpty()) {
        if (batteryEnabled) "Power, thermal & batteries" else "Power & thermal"
      } else {
        parts.joinToString(" · ")
      }
    }
}

@HiltViewModel
class PowerViewModel @Inject constructor(
  private val connectionRepository: ConnectionRepository,
  private val powerRepository: PowerRepository,
  private val batteryRepository: BatteryRepository,
  private val getPowerStateUseCase: GetPowerStateUseCase,
  private val refreshPowerStateUseCase: RefreshPowerStateUseCase,
  private val setPowerProfileUseCase: SetPowerProfileUseCase,
  private val setFanModeUseCase: SetFanModeUseCase,
  private val executePowerActionUseCase: ExecutePowerActionUseCase,
  private val getBatteryStateUseCase: GetBatteryStateUseCase,
  private val refreshBatteryStateUseCase: RefreshBatteryStateUseCase,
  private val sendMacroUseCase: SendMacroUseCase,
) : ViewModel() {

  private val _uiState = MutableStateFlow(
    run {
      val initialExt = connectionRepository.extensionsState.value
      PowerUiState(
        powerState = if (initialExt.isExtensionEnabled(HostExtensionsState.EXTENSION_POWER)) {
          powerRepository.powerState.value
        } else {
          PowerState()
        },
        batteryState = if (initialExt.isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)) {
          batteryRepository.batteryState.value
        } else {
          BatteryState()
        },
        extensionsState = initialExt,
      )
    },
  )
  val uiState: StateFlow<PowerUiState> = _uiState.asStateFlow()

  private val bannerController = InAppBannerController(viewModelScope) { banner ->
    _uiState.update { it.copy(banner = banner) }
  }

  private var pollingJob: Job? = null
  private var pollingRequested: Boolean = false
  private var skipNextImmediatePoll: Boolean = false
  private var isPollRefreshInFlight: Boolean = false
  private var initialSyncJob: Job? = null
  private var refreshJob: Job? = null
  private var profileJob: Job? = null
  private var fanJob: Job? = null
  private var lockJob: Job? = null
  private var powerActionJob: Job? = null

  init {
    viewModelScope.launch {
      powerRepository.powerState.collect { remote ->
        if (!isExtensionEnabled(HostExtensionsState.EXTENSION_POWER)) return@collect
        _uiState.update { it.copy(powerState = remote) }
      }
    }

    viewModelScope.launch {
      batteryRepository.batteryState.collect { remote ->
        if (!isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)) return@collect
        _uiState.update { current ->
          val nextFocused = current.focusedBatteryDeviceId?.takeIf { focusedId ->
            remote.devices.any { it.id == focusedId }
          }
          current.copy(
            batteryState = remote,
            focusedBatteryDeviceId = nextFocused,
          )
        }
      }
    }

    viewModelScope.launch {
      connectionRepository.extensionsState.collect { extState ->
        val prevPowerEnabled = _uiState.value.powerEnabled
        val prevBatteryEnabled = _uiState.value.batteryEnabled
        val nextPowerEnabled = extState.isExtensionEnabled(HostExtensionsState.EXTENSION_POWER)
        val nextBatteryEnabled = extState.isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)

        if (extState.synced && !nextPowerEnabled) {
          stopPollingLoop()
          profileJob?.cancel()
          profileJob = null
          fanJob?.cancel()
          fanJob = null
          powerActionJob?.cancel()
          powerActionJob = null
        }
        if (extState.synced && !nextPowerEnabled && !nextBatteryEnabled) {
          initialSyncJob?.cancel()
          initialSyncJob = null
          refreshJob?.cancel()
          refreshJob = null
        }

        _uiState.update { current ->
          current.copy(
            extensionsState = extState,
            powerState = if (extState.synced && !nextPowerEnabled) PowerState() else current.powerState,
            batteryState = if (extState.synced && !nextBatteryEnabled) BatteryState() else current.batteryState,
            focusedBatteryDeviceId = if (nextBatteryEnabled) current.focusedBatteryDeviceId else null,
            isRefreshing = if (extState.synced && !nextPowerEnabled && !nextBatteryEnabled) false else current.isRefreshing,
            isSettingProfile = if (nextPowerEnabled) current.isSettingProfile else false,
            isTogglingFan = if (nextPowerEnabled) current.isTogglingFan else false,
            executingPowerAction = if (nextPowerEnabled) current.executingPowerAction else null,
            pendingConfirmAction = if (nextPowerEnabled) current.pendingConfirmAction else null,
            pendingLockConfirm = if (nextPowerEnabled) current.pendingLockConfirm else false,
          )
        }

        if (connectionRepository.connectionState.value is ConnectionState.Connected) {
          val powerNewlyEnabled = !prevPowerEnabled && nextPowerEnabled
          val batteryNewlyEnabled = !prevBatteryEnabled && nextBatteryEnabled
          if (powerNewlyEnabled || batteryNewlyEnabled) {
            triggerInitialSyncIfNeeded(
              forcePower = powerNewlyEnabled,
              forceBattery = batteryNewlyEnabled,
            )
          }
          if (powerNewlyEnabled && pollingRequested) {
            startPollingLoop()
          }
        }
      }
    }

    viewModelScope.launch {
      connectionRepository.connectionState.collect { conn ->
        if (conn is ConnectionState.Connected) {
          triggerInitialSyncIfNeeded()
          if (pollingRequested) {
            startPollingLoop()
          }
        } else {
          stopPollingLoop()
          cancelAllActionJobs()
          skipNextImmediatePoll = false
          _uiState.update {
            it.copy(
              pendingConfirmAction = null,
              pendingLockConfirm = false,
              executingPowerAction = null,
              isRefreshing = false,
              isSettingProfile = false,
              isTogglingFan = false,
              isLockExecuting = false,
            )
          }
        }
      }
    }
  }

  private fun isExtensionEnabled(id: String): Boolean {
    val repoExt = connectionRepository.extensionsState.value
    if (repoExt.synced && !repoExt.isExtensionEnabled(id)) return false
    val uiExt = _uiState.value.extensionsState
    if (uiExt.synced && !uiExt.isExtensionEnabled(id)) return false
    return true
  }

  private fun triggerInitialSyncIfNeeded(
    forcePower: Boolean = false,
    forceBattery: Boolean = false,
  ) {
    val needPower = isExtensionEnabled(HostExtensionsState.EXTENSION_POWER) &&
      (forcePower || !powerRepository.powerState.value.synced)
    val needBattery = isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY) &&
      (forceBattery || !batteryRepository.batteryState.value.synced)
    if (!needPower && !needBattery) return
    if (initialSyncJob?.isActive == true) {
      if (!forcePower && !forceBattery) return
      initialSyncJob?.cancel()
      initialSyncJob = null
    }
    if (needPower) {
      skipNextImmediatePoll = true
    }
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      try {
        if (isExtensionEnabled(HostExtensionsState.EXTENSION_POWER) &&
          (forcePower || !powerRepository.powerState.value.synced)
        ) {
          val res = getPowerStateUseCase()
          if (!res.success &&
            isExtensionEnabled(HostExtensionsState.EXTENSION_POWER) &&
            !powerRepository.powerState.value.synced &&
            connectionRepository.connectionState.value is ConnectionState.Connected
          ) {
            _uiState.update { current ->
              if (!current.powerEnabled) {
                current
              } else {
                current.copy(powerState = current.powerState.copy(available = false, synced = true))
              }
            }
          }
        }
        if (isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY) &&
          (forceBattery || !batteryRepository.batteryState.value.synced)
        ) {
          val batRes = getBatteryStateUseCase()
          if (!batRes.success &&
            isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY) &&
            !batteryRepository.batteryState.value.synced &&
            connectionRepository.connectionState.value is ConnectionState.Connected
          ) {
            _uiState.update { current ->
              if (!current.batteryEnabled) {
                current
              } else {
                current.copy(batteryState = current.batteryState.copy(available = false, synced = true))
              }
            }
          }
        }
      } finally {
        if (initialSyncJob === coroutineContext[Job]) {
          initialSyncJob = null
        }
      }
    }
    initialSyncJob = job
    job.start()
  }

  private fun cancelAllActionJobs() {
    initialSyncJob?.cancel()
    initialSyncJob = null
    refreshJob?.cancel()
    refreshJob = null
    profileJob?.cancel()
    profileJob = null
    fanJob?.cancel()
    fanJob = null
    lockJob?.cancel()
    lockJob = null
    powerActionJob?.cancel()
    powerActionJob = null
  }

  fun setInitialFocusDevice(deviceId: String?) {
    if (deviceId.isNullOrBlank()) return
    _uiState.update { current ->
      val valid = current.batteryState.devices.isEmpty() ||
        current.batteryState.devices.any { it.id == deviceId }
      current.copy(focusedBatteryDeviceId = if (valid) deviceId else null)
    }
  }

  fun setTelemetryPollingActive(active: Boolean) {
    pollingRequested = active
    if (active && connectionRepository.connectionState.value is ConnectionState.Connected) {
      startPollingLoop()
    } else {
      stopPollingLoop()
    }
  }

  private fun startPollingLoop() {
    if (!isExtensionEnabled(HostExtensionsState.EXTENSION_POWER)) return
    if (pollingJob?.isActive == true) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      if (skipNextImmediatePoll) {
        skipNextImmediatePoll = false
        delay(TELEMETRY_POLL_INTERVAL_MS)
      }
      while (
        isActive &&
        pollingRequested &&
        isExtensionEnabled(HostExtensionsState.EXTENSION_POWER) &&
        connectionRepository.connectionState.value is ConnectionState.Connected
      ) {
        val state = _uiState.value
        if (!state.isRefreshing && !state.isSettingProfile && !state.isTogglingFan && state.executingPowerAction == null) {
          isPollRefreshInFlight = true
          try {
            refreshPowerStateUseCase()
          } finally {
            if (pollingJob === coroutineContext[Job]) {
              isPollRefreshInFlight = false
            }
          }
        }
        delay(TELEMETRY_POLL_INTERVAL_MS)
      }
    }
    pollingJob = job
    job.start()
  }

  private fun stopPollingLoop() {
    pollingJob?.cancel()
    pollingJob = null
    isPollRefreshInFlight = false
  }

  fun refreshAll() {
    if (_uiState.value.isRefreshing || refreshJob?.isActive == true || isPollRefreshInFlight) return
    val refreshPower = isExtensionEnabled(HostExtensionsState.EXTENSION_POWER)
    val refreshBattery = isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)
    if (!refreshPower && !refreshBattery) return
    if (refreshPower) {
      skipNextImmediatePoll = true
    }
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      _uiState.update { it.copy(isRefreshing = true) }
      try {
        val powerRes = if (refreshPower) refreshPowerStateUseCase() else null
        val batteryRes = if (refreshBattery && isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)) {
          refreshBatteryStateUseCase()
        } else {
          null
        }
        if (connectionRepository.connectionState.value is ConnectionState.Connected) {
          val powerFailed = powerRes != null && !powerRes.success &&
            _uiState.value.powerEnabled &&
            isExtensionEnabled(HostExtensionsState.EXTENSION_POWER)
          val batteryFailed = batteryRes != null && !batteryRes.success &&
            _uiState.value.batteryEnabled &&
            isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)
          when {
            powerFailed && batteryFailed -> bannerController.show(
              message = powerRes.error.ifBlank { batteryRes.error.ifBlank { "Refresh failed" } },
              severity = BannerSeverity.ERROR,
            )
            powerFailed -> bannerController.show(
              message = powerRes.error.ifBlank { "Power refresh failed" },
              severity = BannerSeverity.ERROR,
            )
            batteryFailed -> bannerController.show(
              message = batteryRes.error.ifBlank { "Battery refresh failed" },
              severity = BannerSeverity.ERROR,
            )
          }
        }
      } finally {
        if (refreshJob === coroutineContext[Job]) {
          refreshJob = null
          _uiState.update { it.copy(isRefreshing = false) }
        }
      }
    }
    refreshJob = job
    job.start()
  }

  fun selectPowerProfile(profile: PowerProfile) {
    val current = _uiState.value
    if (!current.powerEnabled) return
    if (current.isSettingProfile || profileJob?.isActive == true) return
    if (!current.powerState.profileAvailable) return
    val available = current.powerState.availableProfiles
    if (available.isNotEmpty() && profile !in available) return
    if (current.powerState.activeProfile == profile) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      _uiState.update { it.copy(isSettingProfile = true) }
      try {
        val res = setPowerProfileUseCase(profile)
        if (connectionRepository.connectionState.value !is ConnectionState.Connected) return@launch
        if (res.success) {
          bannerController.show("Power profile: ${profile.label}", BannerSeverity.SUCCESS)
        } else {
          bannerController.show(
            message = res.error.ifBlank { "Failed to set ${profile.label}" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (profileJob === coroutineContext[Job]) {
          profileJob = null
          _uiState.update { it.copy(isSettingProfile = false) }
        }
      }
    }
    profileJob = job
    job.start()
  }

  fun setFanMode(mode: FanMode) {
    val current = _uiState.value
    if (!current.powerEnabled) return
    if (mode != FanMode.AUTO && mode != FanMode.MAX) return
    if (current.isTogglingFan || fanJob?.isActive == true) return
    val fan = current.powerState.fan
    if (!fan.supported) return
    if (fan.setupRequired) {
      bannerController.show(
        message = "Run sudo ./scripts/setup-fan-control.sh on Ubuntu to enable fan control",
        severity = BannerSeverity.INFO,
      )
      return
    }
    if (!fan.controllable || fan.mode == mode) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      _uiState.update { it.copy(isTogglingFan = true) }
      try {
        val res = setFanModeUseCase(mode)
        if (connectionRepository.connectionState.value !is ConnectionState.Connected) return@launch
        if (res.success) {
          bannerController.show("Fan mode: ${mode.label}", BannerSeverity.SUCCESS)
        } else {
          bannerController.show(
            message = res.error.ifBlank { "Failed to switch fan mode" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (fanJob === coroutineContext[Job]) {
          fanJob = null
          _uiState.update { it.copy(isTogglingFan = false) }
        }
      }
    }
    fanJob = job
    job.start()
  }

  fun requestLockScreen() {
    if (_uiState.value.isLockExecuting || _uiState.value.executingPowerAction != null) return
    _uiState.update { it.copy(pendingLockConfirm = true) }
  }

  fun dismissLockScreenDialog() {
    if (_uiState.value.isLockExecuting) return
    _uiState.update { it.copy(pendingLockConfirm = false) }
  }

  fun confirmLockScreen() {
    if (!_uiState.value.pendingLockConfirm) return
    if (_uiState.value.isLockExecuting || lockJob?.isActive == true) return
    lockScreen()
  }

  fun lockScreen() {
    if (_uiState.value.isLockExecuting || lockJob?.isActive == true) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      _uiState.update { it.copy(isLockExecuting = true) }
      try {
        val res = sendMacroUseCase(
          macroId = DashboardViewModel.LOCK_SCREEN_TILE_ID,
          action = DashboardViewModel.LOCK_SCREEN_ACTION,
        )
        if (connectionRepository.connectionState.value !is ConnectionState.Connected) return@launch
        if (res.success) {
          _uiState.update { it.copy(pendingLockConfirm = false) }
          bannerController.show("Ubuntu screen locked", BannerSeverity.SUCCESS)
        } else {
          _uiState.update { it.copy(pendingLockConfirm = false) }
          bannerController.show(
            message = res.error.ifBlank { "Lock screen failed" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (lockJob === coroutineContext[Job]) {
          lockJob = null
          _uiState.update { it.copy(isLockExecuting = false, pendingLockConfirm = false) }
        }
      }
    }
    lockJob = job
    job.start()
  }

  fun requestPowerAction(action: SystemPowerAction) {
    if (!_uiState.value.powerEnabled) return
    if (_uiState.value.executingPowerAction != null) return
    _uiState.update { it.copy(pendingConfirmAction = action) }
  }

  fun dismissPowerActionDialog() {
    if (_uiState.value.executingPowerAction != null) return
    _uiState.update { it.copy(pendingConfirmAction = null) }
  }

  fun confirmPowerAction() {
    if (!_uiState.value.powerEnabled) return
    val action = _uiState.value.pendingConfirmAction ?: return
    if (_uiState.value.executingPowerAction != null || powerActionJob?.isActive == true) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      _uiState.update { it.copy(executingPowerAction = action) }
      try {
        val res = executePowerActionUseCase(action)
        if (connectionRepository.connectionState.value !is ConnectionState.Connected) return@launch
        if (res.success) {
          _uiState.update { it.copy(pendingConfirmAction = null) }
          bannerController.show(
            message = res.output.ifBlank { "${action.label} sent to Ubuntu" },
            severity = BannerSeverity.SUCCESS,
          )
        } else {
          _uiState.update { it.copy(pendingConfirmAction = null) }
          bannerController.show(
            message = res.error.ifBlank { "${action.label} failed" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (powerActionJob === coroutineContext[Job]) {
          powerActionJob = null
          _uiState.update { it.copy(executingPowerAction = null) }
        }
      }
    }
    powerActionJob = job
    job.start()
  }

  fun dismissBanner() {
    bannerController.dismiss()
  }

  override fun onCleared() {
    stopPollingLoop()
    cancelAllActionJobs()
    super.onCleared()
  }

  companion object {
    const val TELEMETRY_POLL_INTERVAL_MS = 2_500L
  }
}
