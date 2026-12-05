package com.ucp.client.presentation.power

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ucp.client.domain.model.BatteryState
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.FanMode
import com.ucp.client.domain.model.PowerProfile
import com.ucp.client.domain.model.PowerState
import com.ucp.client.domain.model.SystemPowerAction
import com.ucp.client.domain.repository.BatteryRepository
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.PowerRepository
import com.ucp.client.domain.usecase.ExecutePowerActionUseCase
import com.ucp.client.domain.usecase.GetBatteryStateUseCase
import com.ucp.client.domain.usecase.GetPowerStateUseCase
import com.ucp.client.domain.usecase.RefreshBatteryStateUseCase
import com.ucp.client.domain.usecase.RefreshPowerStateUseCase
import com.ucp.client.domain.usecase.SendMacroUseCase
import com.ucp.client.domain.usecase.SetFanModeUseCase
import com.ucp.client.domain.usecase.SetPowerProfileUseCase
import com.ucp.client.presentation.common.BannerSeverity
import com.ucp.client.presentation.common.InAppBanner
import com.ucp.client.presentation.common.InAppBannerController
import com.ucp.client.presentation.dashboard.DashboardViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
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
  val focusedBatteryDeviceId: String? = null,
  val isRefreshing: Boolean = false,
  val isSettingProfile: Boolean = false,
  val isTogglingFan: Boolean = false,
  val isLockExecuting: Boolean = false,
  val executingPowerAction: SystemPowerAction? = null,
  val pendingConfirmAction: SystemPowerAction? = null,
  val banner: InAppBanner? = null,
) {
  val topBarSubtitle: String
    get() {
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
      return if (parts.isEmpty()) "Power, thermal & batteries" else parts.joinToString(" · ")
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
    PowerUiState(
      powerState = powerRepository.powerState.value,
      batteryState = batteryRepository.batteryState.value,
    ),
  )
  val uiState: StateFlow<PowerUiState> = _uiState.asStateFlow()

  private val bannerController = InAppBannerController(viewModelScope) { banner ->
    _uiState.update { it.copy(banner = banner) }
  }

  private var pollingJob: Job? = null
  private var pollingRequested: Boolean = false

  init {
    viewModelScope.launch {
      powerRepository.powerState.collect { remote ->
        _uiState.update { it.copy(powerState = remote) }
      }
    }

    viewModelScope.launch {
      batteryRepository.batteryState.collect { remote ->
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
      connectionRepository.connectionState.collect { conn ->
        if (conn is ConnectionState.Connected) {
          if (pollingRequested) {
            startPollingLoop()
          }
        } else {
          stopPollingLoop()
          _uiState.update {
            it.copy(
              pendingConfirmAction = null,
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

    viewModelScope.launch {
      if (!powerRepository.powerState.value.synced) {
        val res = getPowerStateUseCase()
        if (!res.success && !powerRepository.powerState.value.synced) {
          _uiState.update { it.copy(powerState = it.powerState.copy(available = false, synced = true)) }
        }
      }
      if (!batteryRepository.batteryState.value.synced) {
        getBatteryStateUseCase()
      }
    }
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
    if (pollingJob?.isActive == true) return
    pollingJob = viewModelScope.launch {
      while (isActive && pollingRequested && connectionRepository.connectionState.value is ConnectionState.Connected) {
        val state = _uiState.value
        if (!state.isRefreshing && !state.isSettingProfile && !state.isTogglingFan && state.executingPowerAction == null) {
          refreshPowerStateUseCase()
        }
        delay(TELEMETRY_POLL_INTERVAL_MS)
      }
    }
  }

  private fun stopPollingLoop() {
    pollingJob?.cancel()
    pollingJob = null
  }

  fun refreshAll() {
    if (_uiState.value.isRefreshing) return
    viewModelScope.launch {
      _uiState.update { it.copy(isRefreshing = true) }
      try {
        val powerRes = refreshPowerStateUseCase()
        val batteryRes = refreshBatteryStateUseCase()
        if (!powerRes.success && !batteryRes.success) {
          bannerController.show(
            message = powerRes.error.ifBlank { batteryRes.error.ifBlank { "Refresh failed" } },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        _uiState.update { it.copy(isRefreshing = false) }
      }
    }
  }

  fun selectPowerProfile(profile: PowerProfile) {
    val current = _uiState.value
    if (current.isSettingProfile || current.powerState.activeProfile == profile) return
    viewModelScope.launch {
      _uiState.update { it.copy(isSettingProfile = true) }
      try {
        val res = setPowerProfileUseCase(profile)
        if (res.success) {
          bannerController.show("Power profile: ${profile.label}", BannerSeverity.SUCCESS)
        } else {
          bannerController.show(
            message = res.error.ifBlank { "Failed to set ${profile.label}" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        _uiState.update { it.copy(isSettingProfile = false) }
      }
    }
  }

  fun setFanMode(mode: FanMode) {
    val current = _uiState.value
    if (mode != FanMode.AUTO && mode != FanMode.MAX) return
    if (current.isTogglingFan || current.powerState.fan.mode == mode) return
    if (current.powerState.fan.setupRequired) {
      bannerController.show(
        message = "Run sudo ./scripts/setup-fan-control.sh on Ubuntu to enable fan control",
        severity = BannerSeverity.INFO,
      )
      return
    }
    viewModelScope.launch {
      _uiState.update { it.copy(isTogglingFan = true) }
      try {
        val res = setFanModeUseCase(mode)
        if (res.success) {
          bannerController.show("Fan mode: ${mode.label}", BannerSeverity.SUCCESS)
        } else {
          bannerController.show(
            message = res.error.ifBlank { "Failed to switch fan mode" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        _uiState.update { it.copy(isTogglingFan = false) }
      }
    }
  }

  fun lockScreen() {
    if (_uiState.value.isLockExecuting) return
    viewModelScope.launch {
      _uiState.update { it.copy(isLockExecuting = true) }
      try {
        val res = sendMacroUseCase(
          macroId = DashboardViewModel.LOCK_SCREEN_TILE_ID,
          action = DashboardViewModel.LOCK_SCREEN_ACTION,
        )
        if (res.success) {
          bannerController.show("Ubuntu screen locked", BannerSeverity.SUCCESS)
        } else {
          bannerController.show(
            message = res.error.ifBlank { "Lock screen failed" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        _uiState.update { it.copy(isLockExecuting = false) }
      }
    }
  }

  fun requestPowerAction(action: SystemPowerAction) {
    if (_uiState.value.executingPowerAction != null) return
    _uiState.update { it.copy(pendingConfirmAction = action) }
  }

  fun dismissPowerActionDialog() {
    if (_uiState.value.executingPowerAction != null) return
    _uiState.update { it.copy(pendingConfirmAction = null) }
  }

  fun confirmPowerAction() {
    val action = _uiState.value.pendingConfirmAction ?: return
    if (_uiState.value.executingPowerAction != null) return
    viewModelScope.launch {
      _uiState.update { it.copy(executingPowerAction = action) }
      try {
        val res = executePowerActionUseCase(action)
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
        _uiState.update { it.copy(executingPowerAction = null) }
      }
    }
  }

  fun dismissBanner() {
    bannerController.dismiss()
  }

  override fun onCleared() {
    stopPollingLoop()
    super.onCleared()
  }

  companion object {
    const val TELEMETRY_POLL_INTERVAL_MS = 2_500L
  }
}
