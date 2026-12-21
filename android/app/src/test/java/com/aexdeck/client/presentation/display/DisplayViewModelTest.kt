package com.aexdeck.client.presentation.display

import com.aexdeck.client.domain.model.AppPreferences
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DiscoveredHost
import com.aexdeck.client.domain.model.DisplayInfo
import com.aexdeck.client.domain.model.DisplayState
import com.aexdeck.client.domain.model.HostExtensionInfo
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.model.NightLightState
import com.aexdeck.client.domain.repository.ConnectionRepository
import com.aexdeck.client.domain.repository.DisplayRepository
import com.aexdeck.client.domain.repository.PreferencesRepository
import com.aexdeck.client.domain.usecase.RefreshDisplayStateUseCase
import com.aexdeck.client.domain.usecase.SetAllDisplaysBrightnessUseCase
import com.aexdeck.client.domain.usecase.SetDisplayBrightnessUseCase
import com.aexdeck.client.domain.usecase.SetLinkDisplaysUseCase
import com.aexdeck.client.domain.usecase.SetNightLightUseCase
import com.aexdeck.client.presentation.common.BannerSeverity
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DisplayViewModelTest {

  private val testDispatcher = StandardTestDispatcher()

  private lateinit var connectionFlow: MutableStateFlow<ConnectionState>
  private lateinit var extensionsFlow: MutableStateFlow<HostExtensionsState>
  private lateinit var displayFlow: MutableStateFlow<DisplayState>
  private lateinit var prefsFlow: MutableStateFlow<AppPreferences>

  private lateinit var connectionRepo: ConnectionRepository
  private lateinit var displayRepo: DisplayRepository
  private lateinit var prefsRepo: PreferencesRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    val host = DiscoveredHost(hostId = "h1", address = "192.168.1.5", tcpPort = 18443, source = "mdns")
    connectionFlow = MutableStateFlow(ConnectionState.Connected(host, "h1"))
    extensionsFlow = MutableStateFlow(HostExtensionsState())
    displayFlow = MutableStateFlow(
      DisplayState(
        available = true,
        displays = listOf(
          DisplayInfo(
            id = "builtin:eDP-1",
            name = "Built-in display",
            connector = "eDP-1",
            isBuiltin = true,
            brightness = 50,
            available = true,
            backend = "mutter",
          ),
          DisplayInfo(
            id = "ext:DP-1",
            name = "MSI MD241P",
            connector = "DP-1",
            isBuiltin = false,
            brightness = 70,
            available = true,
            backend = "ddcutil",
          ),
        ),
        nightLight = NightLightState(
          supported = true,
          enabled = false,
          active = false,
          temperature = 2700,
        ),
        synced = true,
      ),
    )
    prefsFlow = MutableStateFlow(AppPreferences(devMode = true, linkDisplays = true))

    connectionRepo = mockk(relaxed = true)
    displayRepo = mockk(relaxed = true)
    prefsRepo = mockk(relaxed = true)

    every { connectionRepo.connectionState } returns connectionFlow
    every { connectionRepo.extensionsState } returns extensionsFlow
    every { displayRepo.displayState } returns displayFlow
    every { prefsRepo.preferences } returns prefsFlow
    coEvery { displayRepo.refreshDisplay() } returns MacroResult(success = true)
    coEvery { displayRepo.setDisplayBrightness(any(), any()) } answers {
      val id = firstArg<String>()
      val level = secondArg<Int>()
      displayFlow.value = displayFlow.value.copy(
        displays = displayFlow.value.displays.map { d -> if (d.id == id) d.copy(brightness = level) else d },
      )
      MacroResult(success = true)
    }
    coEvery { displayRepo.setAllBrightness(any()) } answers {
      val level = firstArg<Int>()
      displayFlow.value = displayFlow.value.copy(
        displays = displayFlow.value.displays.map { d -> if (d.available) d.copy(brightness = level) else d },
      )
      MacroResult(success = true)
    }
    coEvery { displayRepo.setNightLight(any(), any()) } answers {
      val enabled = firstArg<Boolean?>()
      val temp = secondArg<Int?>()
      val cur = displayFlow.value.nightLight
      displayFlow.value = displayFlow.value.copy(
        nightLight = cur.copy(
          enabled = enabled ?: cur.enabled,
          active = enabled ?: cur.active,
          temperature = temp ?: cur.temperature,
        ),
      )
      MacroResult(success = true)
    }
    coEvery { prefsRepo.setLinkDisplays(any()) } answers {
      val enabled = firstArg<Boolean>()
      prefsFlow.value = prefsFlow.value.copy(linkDisplays = enabled)
    }
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): DisplayViewModel = DisplayViewModel(
    connectionRepository = connectionRepo,
    displayRepository = displayRepo,
    preferencesRepository = prefsRepo,
    refreshDisplayStateUseCase = RefreshDisplayStateUseCase(displayRepo),
    setDisplayBrightnessUseCase = SetDisplayBrightnessUseCase(displayRepo),
    setAllDisplaysBrightnessUseCase = SetAllDisplaysBrightnessUseCase(displayRepo),
    setNightLightUseCase = SetNightLightUseCase(displayRepo),
    setLinkDisplaysUseCase = SetLinkDisplaysUseCase(prefsRepo),
  )

  @Test
  fun initRefreshesAndPersistsLinkToggle() = runTest {
    val vm = createViewModel()
    advanceUntilIdle()

    coVerify(exactly = 1) { displayRepo.refreshDisplay() }
    assertTrue(vm.uiState.value.linkDisplays)

    vm.toggleLinkDisplays(false)
    advanceUntilIdle()

    assertFalse(vm.uiState.value.linkDisplays)
    coVerify(exactly = 1) { prefsRepo.setLinkDisplays(false) }
  }

  @Test
  fun applyPresetUpdatesAllControllableDisplaysUniformly() = runTest {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.applyPreset(15)
    advanceUntilIdle()

    coVerify(exactly = 1) { displayRepo.setAllBrightness(15) }
    assertEquals(15, vm.uiState.value.displayState.displays[0].brightness)
    assertEquals(15, vm.uiState.value.displayState.displays[1].brightness)
  }

  @Test
  fun externalDragCoalescesAndGuaranteesFinalReleaseValue() = runTest {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.onDisplayBrightnessChange("ext:DP-1", isBuiltin = false, level = 20)
    advanceTimeBy(40)
    vm.onDisplayBrightnessChange("ext:DP-1", isBuiltin = false, level = 35)
    advanceTimeBy(40)
    vm.onDisplayBrightnessChange("ext:DP-1", isBuiltin = false, level = 55)
    vm.onDisplayBrightnessFinished("ext:DP-1", isBuiltin = false)
    advanceUntilIdle()

    // Intermediate 35 should be coalesced away; final 55 must be sent.
    coVerify(exactly = 0) { displayRepo.setDisplayBrightness("ext:DP-1", 35) }
    coVerify(atLeast = 1) { displayRepo.setDisplayBrightness("ext:DP-1", 55) }
    assertEquals(55, vm.uiState.value.displayState.displays[1].brightness)
  }

  @Test
  fun nightLightToggleAndTemperatureUpdateWork() = runTest {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.toggleNightLight(true)
    advanceUntilIdle()

    coVerify(exactly = 1) { displayRepo.setNightLight(enabled = true, temperature = null) }
    assertTrue(vm.uiState.value.displayState.nightLight.enabled)

    vm.onNightLightTemperatureChange(3200)
    vm.onNightLightTemperatureChange(3400)
    vm.onNightLightTemperatureFinished()
    advanceUntilIdle()

    coVerify(exactly = 1) { displayRepo.setNightLight(enabled = null, temperature = 3400) }
    assertEquals(3400, vm.uiState.value.displayState.nightLight.temperature)
  }

  @Test
  fun dashboardSubtitleSummarizesDisplayCountLevelAndNightLight() {
    val twoDisplays = displayFlow.value
    assertEquals("2 displays · 60%", twoDisplays.dashboardSubtitle())

    val withNight = twoDisplays.copy(
      nightLight = twoDisplays.nightLight.copy(enabled = true, active = true),
    )
    assertEquals("2 displays · 60% · Night", withNight.dashboardSubtitle())

    val singleLaptop = DisplayState(
      available = true,
      displays = listOf(
        DisplayInfo(id = "builtin:eDP-1", name = "Built-in display", isBuiltin = true, brightness = 75, available = true),
      ),
      synced = true,
    )
    assertEquals("Laptop · 75%", singleLaptop.dashboardSubtitle())
  }

  @Test
  fun backendLabelsFormatSoftwareAndHardwareCleanly() {
    assertEquals("Hardware", backendLabelFor("mutter"))
    assertEquals("DDC/CI", backendLabelFor("ddcutil"))
    assertEquals("Software dimming", backendLabelFor("mutter_gamma"))
  }

  @Test
  fun nightLightTempDragDuringSettleWindowIsNotBlockedAndDoesNotUnlockEarly() = runTest {
    val vm = createViewModel()
    advanceUntilIdle()

    // Drag #1 and release -> enters 320ms settle window.
    vm.onNightLightTemperatureChange(3200)
    vm.onNightLightTemperatureFinished()
    advanceTimeBy(100)
    coVerify(exactly = 1) { displayRepo.setNightLight(enabled = null, temperature = 3200) }

    // Start Drag #2 while Drag #1's settle timer is active.
    vm.onNightLightTemperatureChange(4400)
    // Advance past Drag #1's 320ms settle window while still holding Drag #2.
    advanceTimeBy(300)

    // Remote echo must NOT snap slider back while still dragging, and 4400 must be dispatched.
    displayFlow.value = displayFlow.value.copy(
      nightLight = displayFlow.value.nightLight.copy(temperature = 2700),
    )
    advanceTimeBy(50)
    assertEquals(4400, vm.uiState.value.displayState.nightLight.temperature)
    coVerify(atLeast = 1) { displayRepo.setNightLight(enabled = null, temperature = 4400) }

    vm.onNightLightTemperatureFinished()
    advanceUntilIdle()

    // After settle unlocks, external remote temperature updates apply normally.
    displayFlow.value = displayFlow.value.copy(
      nightLight = displayFlow.value.nightLight.copy(temperature = 2900),
    )
    advanceUntilIdle()
    assertEquals(2900, vm.uiState.value.displayState.nightLight.temperature)
  }

  @Test
  fun applyPresetFollowedByDragDrainsPendingDragWithoutEarlyUnlock() = runTest {
    val dispatched = mutableListOf<Int>()
    coEvery { displayRepo.setAllBrightness(any()) } coAnswers {
      val level = firstArg<Int>()
      dispatched += level
      delay(200)
      displayFlow.value = displayFlow.value.copy(
        displays = displayFlow.value.displays.map { d -> if (d.available) d.copy(brightness = level) else d },
      )
      MacroResult(success = true)
    }

    val vm = createViewModel()
    advanceUntilIdle()

    // Tap preset -> starts 200ms in-flight RPC.
    vm.applyPreset(15)
    advanceTimeBy(50)
    assertEquals(listOf(15), dispatched)

    // User immediately starts dragging master slider while preset RPC (15) is in-flight.
    vm.onMasterBrightnessChange(80)
    // Advance past preset completion (200ms) while still holding drag; stale remote echo 15
    // must NOT unlock or snap the slider back while dragging.
    advanceTimeBy(200)
    displayFlow.value = displayFlow.value.copy(
      displays = displayFlow.value.displays.map { d -> if (d.available) d.copy(brightness = 15) else d },
    )
    advanceTimeBy(50)
    assertEquals(80, vm.uiState.value.displayState.masterBrightness)

    // Advance so the coalescing loop drains 80 and completes its 200ms RPC.
    advanceTimeBy(500)
    assertEquals(listOf(15, 80), dispatched)
    assertEquals(80, vm.uiState.value.displayState.masterBrightness)

    vm.onMasterBrightnessFinished()
    advanceUntilIdle()
    assertEquals(80, vm.uiState.value.displayState.masterBrightness)
  }

  @Test
  fun failedRpcUnlockedRemoteUpdateAndCrossInvalidationClearLastSentCache() = runTest {
    var failNextBrightness = true
    coEvery { displayRepo.setDisplayBrightness("ext:DP-1", 40) } coAnswers {
      if (failNextBrightness) {
        failNextBrightness = false
        MacroResult(success = false, error = "ddcutil busy")
      } else {
        displayFlow.value = displayFlow.value.copy(
          displays = displayFlow.value.displays.map { d -> if (d.id == "ext:DP-1") d.copy(brightness = 40) else d },
        )
        MacroResult(success = true)
      }
    }

    val vm = createViewModel()
    advanceUntilIdle()

    // 1. Failed RPC must NOT cache lastSentBrightness -> retrying same value must dispatch again.
    vm.onDisplayBrightnessChange("ext:DP-1", isBuiltin = false, level = 40)
    vm.onDisplayBrightnessFinished("ext:DP-1", isBuiltin = false)
    advanceUntilIdle()
    coVerify(exactly = 1) { displayRepo.setDisplayBrightness("ext:DP-1", 40) }

    vm.onDisplayBrightnessChange("ext:DP-1", isBuiltin = false, level = 40)
    vm.onDisplayBrightnessFinished("ext:DP-1", isBuiltin = false)
    advanceUntilIdle()
    coVerify(exactly = 2) { displayRepo.setDisplayBrightness("ext:DP-1", 40) }

    // 2. Unlocked remote displayState update clears lastSentBrightness -> setting 40 again dispatches.
    displayFlow.value = displayFlow.value.copy(
      displays = displayFlow.value.displays.map { d -> if (d.id == "ext:DP-1") d.copy(brightness = 90) else d },
    )
    advanceUntilIdle()

    vm.onDisplayBrightnessChange("ext:DP-1", isBuiltin = false, level = 40)
    vm.onDisplayBrightnessFinished("ext:DP-1", isBuiltin = false)
    advanceUntilIdle()
    coVerify(exactly = 3) { displayRepo.setDisplayBrightness("ext:DP-1", 40) }

    // 3. Cross-invalidation: preset (TARGET_ALL) invalidates single-display cache, and vice versa.
    vm.applyPreset(60)
    advanceUntilIdle()
    coVerify(exactly = 1) { displayRepo.setAllBrightness(60) }

    vm.onDisplayBrightnessChange("builtin:eDP-1", isBuiltin = true, level = 85)
    vm.onDisplayBrightnessFinished("builtin:eDP-1", isBuiltin = true)
    advanceUntilIdle()
    coVerify(exactly = 1) { displayRepo.setDisplayBrightness("builtin:eDP-1", 85) }

    // Because single-display update cleared TARGET_ALL, applying preset 60 again must dispatch.
    vm.applyPreset(60)
    advanceUntilIdle()
    coVerify(exactly = 2) { displayRepo.setAllBrightness(60) }
  }

  @Test
  fun failedNightLightTempRpcClearsLastSentCacheForRetry() = runTest {
    var failNext = true
    coEvery { displayRepo.setNightLight(enabled = null, temperature = 3600) } coAnswers {
      if (failNext) {
        failNext = false
        MacroResult(success = false, error = "temporary error")
      } else {
        MacroResult(success = true)
      }
    }

    val vm = createViewModel()
    advanceUntilIdle()

    vm.onNightLightTemperatureChange(3600)
    vm.onNightLightTemperatureFinished()
    advanceUntilIdle()
    coVerify(exactly = 1) { displayRepo.setNightLight(enabled = null, temperature = 3600) }

    // Retry same temperature after failure must dispatch again.
    vm.onNightLightTemperatureChange(3600)
    vm.onNightLightTemperatureFinished()
    advanceUntilIdle()
    coVerify(exactly = 2) { displayRepo.setNightLight(enabled = null, temperature = 3600) }
  }

  @Test
  fun errorBannerAutoDismissesAfter5000msAndClearsOnManualDismiss() = runTest {
    coEvery { displayRepo.setNightLight(enabled = true, temperature = null) } returns
      MacroResult(success = false, error = "gsettings unavailable")

    val vm = createViewModel()
    advanceUntilIdle()

    vm.toggleNightLight(true)
    runCurrent()
    assertEquals("gsettings unavailable", vm.uiState.value.statusMessage)
    assertEquals(BannerSeverity.ERROR, vm.uiState.value.banner?.severity)

    advanceTimeBy(3_000L)
    runCurrent()
    assertEquals("gsettings unavailable", vm.uiState.value.banner?.message)

    advanceTimeBy(2_000L)
    runCurrent()
    assertNull(vm.uiState.value.banner)
    assertEquals("", vm.uiState.value.statusMessage)

    // Manual dismiss clears immediately.
    vm.toggleNightLight(true)
    runCurrent()
    assertEquals("gsettings unavailable", vm.uiState.value.banner?.message)
    vm.dismissBanner()
    assertNull(vm.uiState.value.banner)
    assertEquals("", vm.uiState.value.statusMessage)
  }

  @Test
  fun settleWindowExpiryPreservesLocalTargetIfRemoteSnapshotIsStillStale() = runTest {
    val vm = createViewModel()
    advanceUntilIdle()

    // External display brightness is 65; drag to 30 and release without remote echo yet.
    vm.onDisplayBrightnessChange("ext:DP-1", isBuiltin = false, level = 30)
    vm.onDisplayBrightnessFinished("ext:DP-1", isBuiltin = false)
    advanceUntilIdle()

    // Even after the 450ms settle window expires while remote still reports 65, UI must NOT jump back.
    assertEquals(30, vm.uiState.value.displayState.displays.first { it.id == "ext:DP-1" }.brightness)

    // Subsequent remote update after settle applies normally.
    displayFlow.value = displayFlow.value.copy(
      displays = displayFlow.value.displays.map { d -> if (d.id == "ext:DP-1") d.copy(brightness = 42) else d },
    )
    advanceUntilIdle()
    assertEquals(42, vm.uiState.value.displayState.displays.first { it.id == "ext:DP-1" }.brightness)
  }

  @Test
  fun nightLightToggleDeduplicatesAndFailurePreservesBrightnessDragLock() = runTest(testDispatcher) {
    coEvery { displayRepo.setNightLight(enabled = true, temperature = null) } coAnswers {
      delay(100)
      MacroResult(success = false, error = "night light failed")
    }

    val vm = createViewModel()
    advanceUntilIdle()

    // Lock built-in brightness at 85 while dragging.
    vm.onDisplayBrightnessChange("builtin:eDP-1", isBuiltin = true, level = 85)
    assertEquals(85, vm.uiState.value.displayState.displays.first { it.id == "builtin:eDP-1" }.brightness)

    // Double-tap Night Light toggle -> only one RPC sent; failure rolls back Night Light but keeps brightness lock.
    vm.toggleNightLight(true)
    vm.toggleNightLight(true)
    assertTrue(vm.uiState.value.isTogglingNightLight)

    advanceTimeBy(150)
    runCurrent()

    assertFalse(vm.uiState.value.isTogglingNightLight)
    assertFalse(vm.uiState.value.displayState.nightLight.enabled)
    assertEquals(85, vm.uiState.value.displayState.displays.first { it.id == "builtin:eDP-1" }.brightness)
    coVerify(exactly = 1) { displayRepo.setNightLight(enabled = true, temperature = null) }
  }

  @Test
  fun applyPresetAndOfflineReconnectRefreshWorkCleanly() = runTest(testDispatcher) {
    // Start disconnected: init must NOT trigger refreshDisplay.
    connectionFlow.value = ConnectionState.Disconnected
    val vm = createViewModel()
    advanceUntilIdle()
    coVerify(exactly = 0) { displayRepo.refreshDisplay() }

    // Transition to Connected: auto-refreshes once.
    val host = DiscoveredHost(hostId = "h1", address = "192.168.1.5", tcpPort = 18443, source = "mdns")
    connectionFlow.value = ConnectionState.Connected(host, "h1")
    advanceUntilIdle()
    coVerify(exactly = 1) { displayRepo.refreshDisplay() }

    // Repeating same preset 40 must dispatch again (lastSentBrightness[TARGET_ALL] cleared).
    vm.applyPreset(40)
    advanceUntilIdle()
    vm.applyPreset(40)
    advanceUntilIdle()
    coVerify(exactly = 2) { displayRepo.setAllBrightness(40) }

    // No controllable displays -> applyPreset is a no-op.
    displayFlow.value = displayFlow.value.copy(displays = emptyList())
    advanceUntilIdle()
    vm.applyPreset(75)
    advanceUntilIdle()
    coVerify(exactly = 0) { displayRepo.setAllBrightness(75) }
  }

  @Test
  fun disabledDisplayExtensionSuppressesRpcsCancelsInFlightJobsAndClearsBanners() = runTest(testDispatcher) {
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "display", name = "Display", version = "2.2.0", status = "disabled"),
      ),
    )

    val vm = createViewModel()
    advanceUntilIdle()

    // Initial refresh and all user RPCs are suppressed while disabled.
    coVerify(exactly = 0) { displayRepo.refreshDisplay() }
    vm.applyPreset(50)
    vm.onDisplayBrightnessChange("builtin:eDP-1", isBuiltin = true, level = 80)
    vm.onDisplayBrightnessFinished("builtin:eDP-1", isBuiltin = true)
    vm.toggleNightLight(true)
    vm.onNightLightTemperatureChange(3500)
    vm.onNightLightTemperatureFinished()
    advanceUntilIdle()

    coVerify(exactly = 0) { displayRepo.setAllBrightness(any()) }
    coVerify(exactly = 0) { displayRepo.setDisplayBrightness(any(), any()) }
    coVerify(exactly = 0) { displayRepo.setNightLight(any(), any()) }

    // Re-enable display -> triggers refresh; then disable mid-flight -> cancels jobs & clears banner.
    var nightLightCompleted = false
    coEvery { displayRepo.refreshDisplay() } returns MacroResult(success = false, error = "temp error")
    coEvery { displayRepo.setNightLight(enabled = true, temperature = null) } coAnswers {
      delay(300)
      nightLightCompleted = true
      MacroResult(success = true)
    }

    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "display", name = "Display", version = "2.2.0", status = "running"),
      ),
    )
    runCurrent()
    coVerify(exactly = 1) { displayRepo.refreshDisplay() }
    assertEquals("temp error", vm.uiState.value.statusMessage)

    vm.toggleNightLight(true)
    advanceTimeBy(50)
    assertTrue(vm.uiState.value.isTogglingNightLight)

    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "display", name = "Display", version = "2.2.0", status = "disabled"),
      ),
    )
    advanceUntilIdle()

    assertFalse(nightLightCompleted)
    assertFalse(vm.uiState.value.isTogglingNightLight)
    assertFalse(vm.uiState.value.isRefreshing)
    assertNull(vm.uiState.value.banner)
    assertEquals("", vm.uiState.value.statusMessage)
    assertFalse(vm.uiState.value.displayState.synced)
  }
}
