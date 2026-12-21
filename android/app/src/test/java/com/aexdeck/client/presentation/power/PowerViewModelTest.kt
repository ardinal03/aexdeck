package com.aexdeck.client.presentation.power

import com.aexdeck.client.domain.model.BatteryDevice
import com.aexdeck.client.domain.model.BatteryState
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DiscoveredHost
import com.aexdeck.client.domain.model.FanMode
import com.aexdeck.client.domain.model.FanState
import com.aexdeck.client.domain.model.HostExtensionInfo
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.model.PowerActionsCapabilities
import com.aexdeck.client.domain.model.PowerProfile
import com.aexdeck.client.domain.model.PowerState
import com.aexdeck.client.domain.model.SystemPowerAction
import com.aexdeck.client.domain.repository.BatteryRepository
import com.aexdeck.client.domain.repository.ConnectionRepository
import com.aexdeck.client.domain.repository.MacroRepository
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
import com.aexdeck.client.presentation.dashboard.DashboardViewModel
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PowerViewModelTest {

  private val testDispatcher = StandardTestDispatcher()

  private lateinit var connectionFlow: MutableStateFlow<ConnectionState>
  private lateinit var extensionsFlow: MutableStateFlow<HostExtensionsState>
  private lateinit var powerFlow: MutableStateFlow<PowerState>
  private lateinit var batteryFlow: MutableStateFlow<BatteryState>

  private lateinit var connectionRepo: ConnectionRepository
  private lateinit var powerRepo: PowerRepository
  private lateinit var batteryRepo: BatteryRepository
  private lateinit var macroRepo: MacroRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    val host = DiscoveredHost(hostId = "h1", address = "192.168.1.5", tcpPort = 18443, source = "mdns")
    connectionFlow = MutableStateFlow(ConnectionState.Connected(host, "h1"))
    extensionsFlow = MutableStateFlow(HostExtensionsState())
    powerFlow = MutableStateFlow(
      PowerState(
        available = true,
        profileAvailable = true,
        activeProfile = PowerProfile.BALANCED,
        availableProfiles = listOf(PowerProfile.POWER_SAVER, PowerProfile.BALANCED, PowerProfile.PERFORMANCE),
        actions = PowerActionsCapabilities(canSuspend = true, canRestart = true, canShutdown = true),
        fan = FanState(supported = true, controllable = true, setupRequired = false, mode = FanMode.AUTO, driver = "hp"),
        synced = true,
      ),
    )
    batteryFlow = MutableStateFlow(
      BatteryState(
        available = true,
        devices = listOf(BatteryDevice(id = "upower:BAT0", name = "Laptop", percentage = 85)),
        synced = true,
      ),
    )

    connectionRepo = mockk(relaxed = true)
    powerRepo = mockk(relaxed = true)
    batteryRepo = mockk(relaxed = true)
    macroRepo = mockk(relaxed = true)

    every { connectionRepo.connectionState } returns connectionFlow
    every { connectionRepo.extensionsState } returns extensionsFlow
    every { powerRepo.powerState } returns powerFlow
    every { batteryRepo.batteryState } returns batteryFlow

    coEvery { powerRepo.getPower() } returns MacroResult(success = true)
    coEvery { powerRepo.refreshPower() } returns MacroResult(success = true)
    coEvery { powerRepo.setPowerProfile(any()) } returns MacroResult(success = true)
    coEvery { powerRepo.setFanMode(any()) } returns MacroResult(success = true)
    coEvery { powerRepo.executePowerAction(any()) } returns MacroResult(success = true, output = "Suspending Ubuntu...")
    coEvery { batteryRepo.getBattery() } returns MacroResult(success = true)
    coEvery { batteryRepo.refreshBattery() } returns MacroResult(success = true)
    coEvery { macroRepo.sendMacro(any(), any(), any()) } returns MacroResult(success = true)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): PowerViewModel = PowerViewModel(
    connectionRepository = connectionRepo,
    powerRepository = powerRepo,
    batteryRepository = batteryRepo,
    getPowerStateUseCase = GetPowerStateUseCase(powerRepo),
    refreshPowerStateUseCase = RefreshPowerStateUseCase(powerRepo),
    setPowerProfileUseCase = SetPowerProfileUseCase(powerRepo),
    setFanModeUseCase = SetFanModeUseCase(powerRepo),
    executePowerActionUseCase = ExecutePowerActionUseCase(powerRepo),
    getBatteryStateUseCase = GetBatteryStateUseCase(batteryRepo),
    refreshBatteryStateUseCase = RefreshBatteryStateUseCase(batteryRepo),
    sendMacroUseCase = SendMacroUseCase(macroRepo),
  )

  @Test
  fun profileAndFanSwitchesDispatchUseCases() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.selectPowerProfile(PowerProfile.PERFORMANCE)
    runCurrent()
    coVerify(exactly = 1) { powerRepo.setPowerProfile(PowerProfile.PERFORMANCE) }
    assertEquals(BannerSeverity.SUCCESS, vm.uiState.value.banner?.severity)

    vm.setFanMode(FanMode.MAX)
    runCurrent()
    coVerify(exactly = 1) { powerRepo.setFanMode(FanMode.MAX) }
  }

  @Test
  fun destructivePowerActionRequiresConfirmationBeforeDispatch() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.requestPowerAction(SystemPowerAction.SUSPEND)
    assertEquals(SystemPowerAction.SUSPEND, vm.uiState.value.pendingConfirmAction)
    coVerify(exactly = 0) { powerRepo.executePowerAction(any()) }

    vm.dismissPowerActionDialog()
    assertNull(vm.uiState.value.pendingConfirmAction)

    vm.requestPowerAction(SystemPowerAction.SUSPEND)
    vm.confirmPowerAction()
    runCurrent()

    coVerify(exactly = 1) { powerRepo.executePowerAction(SystemPowerAction.SUSPEND) }
    assertNull(vm.uiState.value.pendingConfirmAction)
    assertEquals("Suspending Ubuntu...", vm.uiState.value.banner?.message)
  }

  @Test
  fun telemetryPollingRunsOnlyWhileScreenForegroundActive() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    // Zero polling before PowerScreen activates telemetry polling.
    advanceTimeBy(PowerViewModel.TELEMETRY_POLL_INTERVAL_MS * 3)
    coVerify(exactly = 0) { powerRepo.refreshPower() }

    vm.setTelemetryPollingActive(true)
    runCurrent()
    coVerify(exactly = 1) { powerRepo.refreshPower() }

    advanceTimeBy(PowerViewModel.TELEMETRY_POLL_INTERVAL_MS)
    runCurrent()
    coVerify(exactly = 2) { powerRepo.refreshPower() }

    // Navigating away stops polling immediately.
    vm.setTelemetryPollingActive(false)
    advanceTimeBy(PowerViewModel.TELEMETRY_POLL_INTERVAL_MS * 3)
    coVerify(exactly = 2) { powerRepo.refreshPower() }
  }

  @Test
  fun focusedBatteryDeviceClearsWhenDisconnected() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.setInitialFocusDevice("upower:BAT0")
    assertEquals("upower:BAT0", vm.uiState.value.focusedBatteryDeviceId)

    batteryFlow.value = BatteryState(available = true, devices = emptyList(), synced = true)
    advanceUntilIdle()
    assertNull(vm.uiState.value.focusedBatteryDeviceId)
  }

  @Test
  fun coldOpenOfflineSkipsFetchAndGuardsUnsupportedProfileAndUncontrollableFan() = runTest(testDispatcher) {
    connectionFlow.value = ConnectionState.Disconnected
    powerFlow.value = PowerState(
      available = true,
      profileAvailable = false,
      activeProfile = PowerProfile.BALANCED,
      availableProfiles = listOf(PowerProfile.POWER_SAVER, PowerProfile.BALANCED),
      fan = FanState(supported = true, controllable = false, setupRequired = false, mode = FanMode.AUTO),
      synced = false,
    )

    val vm = createViewModel()
    advanceUntilIdle()

    // Disconnected cold-open must NOT fetch or poison synced=true.
    coVerify(exactly = 0) { powerRepo.getPower() }
    assertEquals(false, vm.uiState.value.powerState.synced)

    // profileAvailable == false -> selectPowerProfile ignored.
    vm.selectPowerProfile(PowerProfile.POWER_SAVER)
    // controllable == false (with setupRequired == false) -> setFanMode ignored.
    vm.setFanMode(FanMode.MAX)
    advanceUntilIdle()
    coVerify(exactly = 0) { powerRepo.setPowerProfile(any()) }
    coVerify(exactly = 0) { powerRepo.setFanMode(any()) }

    // setupRequired == true -> shows INFO banner even though controllable == false.
    powerFlow.value = powerFlow.value.copy(
      fan = FanState(supported = true, controllable = false, setupRequired = true, mode = FanMode.AUTO),
    )
    advanceUntilIdle()
    vm.setFanMode(FanMode.MAX)
    runCurrent()
    assertEquals(BannerSeverity.INFO, vm.uiState.value.banner?.severity)
    coVerify(exactly = 0) { powerRepo.setFanMode(any()) }
  }

  @Test
  fun disconnectCancelsInFlightProfileJobAndSkipsOfflineBanner() = runTest(testDispatcher) {
    coEvery { powerRepo.setPowerProfile(PowerProfile.PERFORMANCE) } coAnswers {
      delay(200)
      MacroResult(success = false, error = "socket closed")
    }

    val vm = createViewModel()
    advanceUntilIdle()

    vm.selectPowerProfile(PowerProfile.PERFORMANCE)
    runCurrent()
    assertEquals(true, vm.uiState.value.isSettingProfile)

    connectionFlow.value = ConnectionState.Disconnected
    advanceUntilIdle()

    assertEquals(false, vm.uiState.value.isSettingProfile)
    assertNull(vm.uiState.value.banner)
  }

  @Test
  fun refreshAllReportsBatteryOnlyErrorAndInitialBatteryFailureMarksUnavailable() = runTest(testDispatcher) {
    batteryFlow.value = BatteryState(available = true, devices = emptyList(), synced = false)
    coEvery { batteryRepo.getBattery() } returns MacroResult(success = false, error = "upower offline")
    coEvery { batteryRepo.refreshBattery() } returns MacroResult(success = false, error = "battery rpc failed")

    val vm = createViewModel()
    advanceUntilIdle()

    // Initial battery fetch failure while connected must exit "Syncing..." into unavailable state.
    assertEquals(false, vm.uiState.value.batteryState.available)
    assertEquals(true, vm.uiState.value.batteryState.synced)

    // refreshAll() with powerRes.success == true and batteryRes.success == false must show ERROR banner.
    vm.refreshAll()
    runCurrent()
    assertEquals(BannerSeverity.ERROR, vm.uiState.value.banner?.severity)
    assertEquals("battery rpc failed", vm.uiState.value.banner?.message)
  }

  @Test
  fun extensionGatingSkipsDisabledPowerOrBatterySyncPollingAndRefresh() = runTest(testDispatcher) {
    powerFlow.value = PowerState(available = false, synced = false)
    batteryFlow.value = BatteryState(available = false, synced = false)
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "power", name = "Power", version = "2.2.0", status = "disabled"),
        HostExtensionInfo(id = "battery", name = "Battery", version = "2.2.0", status = "running"),
      ),
    )

    val vm = createViewModel()
    advanceUntilIdle()

    // Battery-only mode: syncs battery only, skips power sync and power telemetry polling.
    assertEquals(false, vm.uiState.value.powerEnabled)
    assertEquals(true, vm.uiState.value.batteryEnabled)
    assertEquals("Batteries", vm.uiState.value.topBarTitle)
    coVerify(exactly = 0) { powerRepo.getPower() }
    coVerify(exactly = 1) { batteryRepo.getBattery() }

    vm.setTelemetryPollingActive(true)
    advanceTimeBy(PowerViewModel.TELEMETRY_POLL_INTERVAL_MS * 2)
    coVerify(exactly = 0) { powerRepo.refreshPower() }

    vm.refreshAll()
    advanceUntilIdle()
    coVerify(exactly = 0) { powerRepo.refreshPower() }
    coVerify(exactly = 1) { batteryRepo.refreshBattery() }

    // Switch to power-only mode: enables power sync & polling, skips battery refresh.
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "power", name = "Power", version = "2.2.0", status = "running"),
        HostExtensionInfo(id = "battery", name = "Battery", version = "2.2.0", status = "disabled"),
      ),
    )
    runCurrent()
    assertEquals(true, vm.uiState.value.powerEnabled)
    assertEquals(false, vm.uiState.value.batteryEnabled)
    assertEquals("Power & Thermal", vm.uiState.value.topBarTitle)
    coVerify(exactly = 1) { powerRepo.getPower() }

    vm.refreshAll()
    runCurrent()
    coVerify(exactly = 1) { powerRepo.refreshPower() }
    coVerify(exactly = 1) { batteryRepo.refreshBattery() }
    vm.setTelemetryPollingActive(false)
  }

  @Test
  fun disablingPowerMidRefreshWhileBatteryRemainsEnabledSuppressesPowerErrorBanner() = runTest(testDispatcher) {
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "power", name = "Power", version = "2.2.0", status = "running"),
        HostExtensionInfo(id = "battery", name = "Battery", version = "2.2.0", status = "running"),
      ),
    )
    coEvery { powerRepo.refreshPower() } coAnswers {
      delay(150)
      MacroResult(success = false, error = "power extension disabled")
    }
    coEvery { batteryRepo.refreshBattery() } coAnswers {
      delay(150)
      MacroResult(success = true)
    }

    val vm = createViewModel()
    advanceUntilIdle()

    vm.refreshAll()
    advanceTimeBy(50)

    // Disable power while refreshAll() is in-flight; battery remains enabled.
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "power", name = "Power", version = "2.2.0", status = "disabled"),
        HostExtensionInfo(id = "battery", name = "Battery", version = "2.2.0", status = "running"),
      ),
    )
    advanceUntilIdle()

    assertEquals(false, vm.uiState.value.powerEnabled)
    assertEquals(true, vm.uiState.value.batteryEnabled)
    assertEquals(null, vm.uiState.value.banner)
  }

  @Test
  fun disabledPowerAndBatteryIgnoreLateRepositoryStateEmissions() = runTest(testDispatcher) {
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "power", name = "Power", version = "2.2.0", status = "disabled"),
        HostExtensionInfo(id = "battery", name = "Battery", version = "2.2.0", status = "running"),
      ),
    )

    val vm = createViewModel()
    advanceUntilIdle()

    assertEquals(false, vm.uiState.value.powerState.synced)
    assertEquals(true, vm.uiState.value.batteryState.synced)

    // Late power emission while power is disabled must be ignored.
    powerFlow.value = PowerState(
      available = true,
      profileAvailable = true,
      activeProfile = PowerProfile.PERFORMANCE,
      synced = true,
    )
    advanceUntilIdle()
    assertEquals(false, vm.uiState.value.powerState.synced)
    assertNull(vm.uiState.value.powerState.activeProfile)

    // Disable battery too; late battery emission must be ignored.
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "power", name = "Power", version = "2.2.0", status = "disabled"),
        HostExtensionInfo(id = "battery", name = "Battery", version = "2.2.0", status = "disabled"),
      ),
    )
    advanceUntilIdle()
    assertEquals(false, vm.uiState.value.batteryState.synced)

    batteryFlow.value = BatteryState(
      available = true,
      devices = listOf(BatteryDevice(id = "upower:BAT0", name = "Laptop", percentage = 99)),
      synced = true,
    )
    advanceUntilIdle()
    assertEquals(false, vm.uiState.value.batteryState.synced)
    assertEquals(0, vm.uiState.value.batteryState.devices.size)
  }

  @Test
  fun lockScreenRequiresConfirmationBeforeExecutingMacro() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.requestLockScreen()
    assertEquals(true, vm.uiState.value.pendingLockConfirm)
    coVerify(exactly = 0) { macroRepo.sendMacro(any(), any(), any()) }

    vm.dismissLockScreenDialog()
    assertEquals(false, vm.uiState.value.pendingLockConfirm)
    coVerify(exactly = 0) { macroRepo.sendMacro(any(), any(), any()) }

    vm.requestLockScreen()
    assertEquals(true, vm.uiState.value.pendingLockConfirm)
    vm.confirmLockScreen()
    advanceUntilIdle()

    coVerify(exactly = 1) {
      macroRepo.sendMacro(
        macroId = DashboardViewModel.LOCK_SCREEN_TILE_ID,
        action = DashboardViewModel.LOCK_SCREEN_ACTION,
        params = null,
      )
    }
    assertEquals(false, vm.uiState.value.pendingLockConfirm)
    assertEquals(false, vm.uiState.value.isLockExecuting)
  }
}
