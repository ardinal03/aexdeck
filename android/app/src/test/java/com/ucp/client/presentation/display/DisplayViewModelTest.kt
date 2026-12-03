package com.ucp.client.presentation.display

import com.ucp.client.domain.model.AppPreferences
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.model.DisplayInfo
import com.ucp.client.domain.model.DisplayState
import com.ucp.client.domain.model.MacroResult
import com.ucp.client.domain.model.NightLightState
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.DisplayRepository
import com.ucp.client.domain.repository.PreferencesRepository
import com.ucp.client.domain.usecase.RefreshDisplayStateUseCase
import com.ucp.client.domain.usecase.SetAllDisplaysBrightnessUseCase
import com.ucp.client.domain.usecase.SetDisplayBrightnessUseCase
import com.ucp.client.domain.usecase.SetLinkDisplaysUseCase
import com.ucp.client.domain.usecase.SetNightLightUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DisplayViewModelTest {

  private val testDispatcher = StandardTestDispatcher()

  private lateinit var connectionFlow: MutableStateFlow<ConnectionState>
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
}
