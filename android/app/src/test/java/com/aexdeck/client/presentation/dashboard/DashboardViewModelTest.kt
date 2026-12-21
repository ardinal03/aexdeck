package com.aexdeck.client.presentation.dashboard

import com.aexdeck.client.domain.model.AppCategory
import com.aexdeck.client.domain.model.AppPreferences
import com.aexdeck.client.domain.model.AppsCatalogState
import com.aexdeck.client.domain.model.AudioState
import com.aexdeck.client.domain.model.BatteryDevice
import com.aexdeck.client.domain.model.BatteryPowerState
import com.aexdeck.client.domain.model.BatteryState
import com.aexdeck.client.domain.model.BatteryWarningLevel
import com.aexdeck.client.domain.model.BlueZBatteryHint
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DesktopApp
import com.aexdeck.client.domain.model.DesktopNotification
import com.aexdeck.client.domain.model.DesktopWindow
import com.aexdeck.client.domain.model.DiscoveredHost
import com.aexdeck.client.domain.model.DisplayState
import com.aexdeck.client.domain.model.FanMode
import com.aexdeck.client.domain.model.FanState
import com.aexdeck.client.domain.model.HostExtensionInfo
import com.aexdeck.client.domain.model.HostExtensionParamField
import com.aexdeck.client.domain.model.HostExtensionTileAction
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.model.MacroTile
import com.aexdeck.client.domain.model.MediaArtwork
import com.aexdeck.client.domain.model.MediaPlaybackStatus
import com.aexdeck.client.domain.model.MediaPlayerSummary
import com.aexdeck.client.domain.model.MediaState
import com.aexdeck.client.domain.model.NightLightState
import com.aexdeck.client.domain.model.PowerProfile
import com.aexdeck.client.domain.model.PowerState
import com.aexdeck.client.domain.model.VolumeState
import com.aexdeck.client.domain.model.WindowsState
import com.aexdeck.client.domain.repository.AppsRepository
import com.aexdeck.client.domain.repository.AudioRepository
import com.aexdeck.client.domain.repository.BatteryRepository
import com.aexdeck.client.domain.repository.ConnectionRepository
import com.aexdeck.client.domain.repository.DisplayRepository
import com.aexdeck.client.domain.repository.MacroRepository
import com.aexdeck.client.domain.repository.MediaRepository
import com.aexdeck.client.domain.repository.NotificationMirrorRepository
import com.aexdeck.client.domain.repository.PowerRepository
import com.aexdeck.client.domain.repository.PreferencesRepository
import com.aexdeck.client.domain.repository.WindowsRepository
import com.aexdeck.client.domain.usecase.DisconnectHostUseCase
import com.aexdeck.client.domain.usecase.FocusWindowUseCase
import com.aexdeck.client.domain.usecase.GetAppIconUseCase
import com.aexdeck.client.domain.usecase.GetAppsUseCase
import com.aexdeck.client.domain.usecase.GetAudioStateUseCase
import com.aexdeck.client.domain.usecase.GetBatteryStateUseCase
import com.aexdeck.client.domain.usecase.GetDisplayStateUseCase
import com.aexdeck.client.domain.usecase.GetMediaArtworkUseCase
import com.aexdeck.client.domain.usecase.GetPowerStateUseCase
import com.aexdeck.client.domain.usecase.GetWindowsUseCase
import com.aexdeck.client.domain.usecase.LaunchAppUseCase
import com.aexdeck.client.domain.usecase.MediaNextUseCase
import com.aexdeck.client.domain.usecase.MediaPreviousUseCase
import com.aexdeck.client.domain.usecase.MediaSeekRelativeUseCase
import com.aexdeck.client.domain.usecase.PingHostUseCase
import com.aexdeck.client.domain.usecase.RefreshBatteryStateUseCase
import com.aexdeck.client.domain.usecase.RefreshMediaUseCase
import com.aexdeck.client.domain.usecase.RefreshVolumeUseCase
import com.aexdeck.client.domain.usecase.SelectMediaPlayerUseCase
import com.aexdeck.client.domain.usecase.SendMacroUseCase
import com.aexdeck.client.domain.usecase.SetFanModeUseCase
import com.aexdeck.client.domain.usecase.SetNightLightUseCase
import com.aexdeck.client.domain.usecase.SetPowerProfileUseCase
import com.aexdeck.client.domain.usecase.SetVolumeUseCase
import com.aexdeck.client.domain.usecase.ToggleMediaPlayPauseUseCase
import com.aexdeck.client.domain.usecase.ToggleMicMuteUseCase
import com.aexdeck.client.domain.usecase.ToggleMuteUseCase
import com.aexdeck.client.domain.usecase.UnpinAppTileUseCase
import com.aexdeck.client.presentation.common.BannerSeverity
import com.aexdeck.client.presentation.common.InAppBanner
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTest {

  private val testDispatcher = StandardTestDispatcher()

  private lateinit var connectionStateFlow: MutableStateFlow<ConnectionState>
  private lateinit var extensionsFlow: MutableStateFlow<HostExtensionsState>
  private lateinit var extensionVarsFlow: MutableStateFlow<Map<String, Map<String, String>>>
  private lateinit var networkFlow: MutableStateFlow<Boolean>
  private lateinit var volumeFlow: MutableStateFlow<VolumeState>
  private lateinit var mediaFlow: MutableStateFlow<MediaState>
  private lateinit var displayFlow: MutableStateFlow<DisplayState>
  private lateinit var batteryFlow: MutableStateFlow<BatteryState>
  private lateinit var powerFlow: MutableStateFlow<PowerState>
  private lateinit var audioFlow: MutableStateFlow<AudioState>
  private lateinit var appsFlow: MutableStateFlow<AppsCatalogState>
  private lateinit var preferencesFlow: MutableStateFlow<AppPreferences>
  private lateinit var notificationHistoryFlow: MutableStateFlow<List<DesktopNotification>>
  private lateinit var notificationUnreadFlow: MutableStateFlow<Boolean>
  private lateinit var windowsFlow: MutableStateFlow<WindowsState>
  private lateinit var tilesFlow: MutableStateFlow<List<MacroTile>>

  private lateinit var connectionRepo: ConnectionRepository
  private lateinit var macroRepo: MacroRepository
  private lateinit var mediaRepo: MediaRepository
  private lateinit var displayRepo: DisplayRepository
  private lateinit var batteryRepo: BatteryRepository
  private lateinit var powerRepo: PowerRepository
  private lateinit var audioRepo: AudioRepository
  private lateinit var appsRepo: AppsRepository
  private lateinit var notificationMirrorRepo: NotificationMirrorRepository
  private lateinit var preferencesRepo: PreferencesRepository
  private lateinit var windowsRepo: WindowsRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    val host = DiscoveredHost(hostId = "h1", address = "192.168.1.5", tcpPort = 18443, source = "mdns")
    connectionStateFlow = MutableStateFlow(ConnectionState.Connected(host, "h1"))
    extensionsFlow = MutableStateFlow(HostExtensionsState())
    extensionVarsFlow = MutableStateFlow(emptyMap())
    networkFlow = MutableStateFlow(true)
    volumeFlow = MutableStateFlow(VolumeState(volume = 60, muted = false, available = true, lastNonZeroVolume = 60, synced = true))
    mediaFlow = MutableStateFlow(MediaState(available = true, hasActivePlayer = false, synced = true))
    displayFlow = MutableStateFlow(DisplayState(available = true, synced = true))
    batteryFlow = MutableStateFlow(BatteryState(available = true, synced = true))
    powerFlow = MutableStateFlow(PowerState(available = true, synced = true))
    audioFlow = MutableStateFlow(AudioState(available = true, micAvailable = true, micVolume = 80, micMuted = false, synced = true))
    appsFlow = MutableStateFlow(AppsCatalogState(available = true, synced = true))
    preferencesFlow = MutableStateFlow(AppPreferences())
    notificationHistoryFlow = MutableStateFlow(emptyList())
    notificationUnreadFlow = MutableStateFlow(false)
    windowsFlow = MutableStateFlow(WindowsState(available = true, workspaceCount = 2, synced = true))
    tilesFlow = MutableStateFlow(
      listOf(
        MacroTile("t1", "Lock Screen", "Instant lock", "lock_screen", "lock", 0, true),
        MacroTile("t2", "Display", "Coming soon", "", "display", 1, false),
      ),
    )

    connectionRepo = mockk(relaxed = true)
    macroRepo = mockk(relaxed = true)
    mediaRepo = mockk(relaxed = true)
    displayRepo = mockk(relaxed = true)
    batteryRepo = mockk(relaxed = true)
    powerRepo = mockk(relaxed = true)
    audioRepo = mockk(relaxed = true)
    appsRepo = mockk(relaxed = true)
    notificationMirrorRepo = mockk(relaxed = true)
    preferencesRepo = mockk(relaxed = true)
    windowsRepo = mockk(relaxed = true)

    every { connectionRepo.connectionState } returns connectionStateFlow
    every { connectionRepo.extensionsState } returns extensionsFlow
    every { connectionRepo.extensionVars } returns extensionVarsFlow
    every { connectionRepo.isLocalNetworkAvailable } returns networkFlow
    every { macroRepo.volumeState } returns volumeFlow
    every { macroRepo.observeMacroTiles() } returns tilesFlow
    every { mediaRepo.mediaState } returns mediaFlow
    every { displayRepo.displayState } returns displayFlow
    every { batteryRepo.batteryState } returns batteryFlow
    every { powerRepo.powerState } returns powerFlow
    every { audioRepo.audioState } returns audioFlow
    every { appsRepo.appsCatalog } returns appsFlow
    every { notificationMirrorRepo.history } returns notificationHistoryFlow
    every { notificationMirrorRepo.hasUnread } returns notificationUnreadFlow
    every { notificationMirrorRepo.pendingOpenHistorySheet } returns MutableStateFlow(false)
    every { preferencesRepo.preferences } returns preferencesFlow
    every { windowsRepo.windowsState } returns windowsFlow
    every { appsRepo.getCachedAppIconSync(any()) } returns null
    every { macroRepo.getCachedExtensionIconSync(any()) } returns null
    coEvery { macroRepo.getExtensionIcon(any()) } returns null
    coEvery { windowsRepo.getWindows() } returns MacroResult(success = true)
    coEvery { windowsRepo.focusWindow(any()) } returns MacroResult(success = true)
    coEvery { audioRepo.getAudio() } returns MacroResult(success = true)
    coEvery { audioRepo.toggleMicMute() } returns MacroResult(success = true)
    coEvery { appsRepo.fetchApps(any()) } returns Result.success(AppsCatalogState(available = true, synced = true))
    coEvery { appsRepo.launchApp(any()) } returns MacroResult(success = true)
    coEvery { appsRepo.getAppIcon(any()) } returns null
    coEvery { displayRepo.getDisplay() } returns MacroResult(success = true)
    coEvery { displayRepo.setNightLight(any(), any()) } returns MacroResult(success = true)
    coEvery { batteryRepo.getBattery() } returns MacroResult(success = true)
    coEvery { batteryRepo.refreshBattery() } returns MacroResult(success = true)
    coEvery { powerRepo.getPower() } returns MacroResult(success = true)
    coEvery { powerRepo.setPowerProfile(any()) } returns MacroResult(success = true)
    coEvery { powerRepo.setFanMode(any()) } returns MacroResult(success = true)
    coEvery { macroRepo.refreshVolume() } returns MacroResult(success = true)
    coEvery { macroRepo.setVolume(any()) } returns MacroResult(success = true)
    coEvery { macroRepo.toggleMute() } returns MacroResult(success = true)
    coEvery { mediaRepo.refreshMedia() } returns MacroResult(success = true)
    coEvery { mediaRepo.playPause() } returns MacroResult(success = true)
    coEvery { mediaRepo.next() } returns MacroResult(success = true)
    coEvery { mediaRepo.previous() } returns MacroResult(success = true)
    coEvery { mediaRepo.seekRelative(any()) } returns MacroResult(success = true)
    coEvery { mediaRepo.selectPlayer(any()) } returns MacroResult(success = true)
    coEvery { mediaRepo.getArtwork(any()) } returns null
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): DashboardViewModel = DashboardViewModel(
    connectionRepository = connectionRepo,
    macroRepository = macroRepo,
    mediaRepository = mediaRepo,
    displayRepository = displayRepo,
    batteryRepository = batteryRepo,
    powerRepository = powerRepo,
    audioRepository = audioRepo,
    appsRepository = appsRepo,
    notificationMirrorRepository = notificationMirrorRepo,
    preferencesRepository = preferencesRepo,
    windowsRepository = windowsRepo,
    pingHostUseCase = PingHostUseCase(connectionRepo),
    disconnectHostUseCase = DisconnectHostUseCase(connectionRepo),
    sendMacroUseCase = SendMacroUseCase(macroRepo),
    refreshVolumeUseCase = RefreshVolumeUseCase(macroRepo),
    setVolumeUseCase = SetVolumeUseCase(macroRepo),
    toggleMuteUseCase = ToggleMuteUseCase(macroRepo),
    refreshMediaUseCase = RefreshMediaUseCase(mediaRepo),
    toggleMediaPlayPauseUseCase = ToggleMediaPlayPauseUseCase(mediaRepo),
    mediaNextUseCase = MediaNextUseCase(mediaRepo),
    mediaPreviousUseCase = MediaPreviousUseCase(mediaRepo),
    mediaSeekRelativeUseCase = MediaSeekRelativeUseCase(mediaRepo),
    selectMediaPlayerUseCase = SelectMediaPlayerUseCase(mediaRepo),
    getMediaArtworkUseCase = GetMediaArtworkUseCase(mediaRepo),
    getDisplayStateUseCase = GetDisplayStateUseCase(displayRepo),
    getBatteryStateUseCase = GetBatteryStateUseCase(batteryRepo),
    refreshBatteryStateUseCase = RefreshBatteryStateUseCase(batteryRepo),
    getPowerStateUseCase = GetPowerStateUseCase(powerRepo),
    setPowerProfileUseCase = SetPowerProfileUseCase(powerRepo),
    setFanModeUseCase = SetFanModeUseCase(powerRepo),
    setNightLightUseCase = SetNightLightUseCase(displayRepo),
    getAudioStateUseCase = GetAudioStateUseCase(audioRepo),
    toggleMicMuteUseCase = ToggleMicMuteUseCase(audioRepo),
    getAppsUseCase = GetAppsUseCase(appsRepo, macroRepo),
    launchAppUseCase = LaunchAppUseCase(appsRepo),
    getAppIconUseCase = GetAppIconUseCase(appsRepo),
    unpinAppTileUseCase = UnpinAppTileUseCase(macroRepo),
    getWindowsUseCase = GetWindowsUseCase(windowsRepo),
    focusWindowUseCase = FocusWindowUseCase(windowsRepo),
  )

  @Test
  fun sliderZeroAutoMutesAndPreservesLastNonZeroVolume() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.onVolumeSliderChange(0)
    assertTrue(vm.uiState.value.volumeState.muted)
    assertEquals(0, vm.uiState.value.volumeState.displayVolume)
    assertEquals(60, vm.uiState.value.volumeState.lastNonZeroVolume)

    // External volume event arriving during drag must not overwrite active drag state.
    volumeFlow.value = VolumeState(volume = 88, muted = false, available = true, lastNonZeroVolume = 88, synced = true)
    advanceTimeBy(20)
    assertEquals(0, vm.uiState.value.volumeState.displayVolume)

    vm.onVolumeSliderChangeFinished()
    advanceUntilIdle()
    coVerify { macroRepo.setVolume(0) }
    assertEquals(0, vm.uiState.value.volumeState.displayVolume)
    assertFalse(vm.uiState.value.isDraggingVolume)
  }

  @Test
  fun rapidUpAndDownReturningToConfirmedVolumeDuringPaceWindowSkipsStalePeak() = runTest(testDispatcher) {
    val dispatched = mutableListOf<Int>()
    coEvery { macroRepo.setVolume(any()) } coAnswers {
      val target = firstArg<Int>()
      dispatched += target
      delay(5)
      MacroResult(success = true)
    }

    val vm = createViewModel()
    advanceUntilIdle()

    // Leading-edge first move dispatches immediately with 0ms artificial debounce delay.
    vm.onVolumeSliderChange(70)
    advanceTimeBy(6)
    assertEquals(listOf(70), dispatched)

    // While inside the 25ms pace window (t=6..25ms), rapidly spike to 95 and return to 70.
    vm.onVolumeSliderChange(95)
    advanceTimeBy(5)
    vm.onVolumeSliderChange(70)
    assertEquals(70, vm.uiState.value.volumeState.displayVolume)

    vm.onVolumeSliderChangeFinished()
    advanceUntilIdle()

    // Stale intermediate peak 95 must never be dispatched after returning to confirmed 70.
    assertEquals(listOf(70), dispatched)
    assertEquals(70, vm.uiState.value.volumeState.displayVolume)
    assertFalse(vm.uiState.value.isDraggingVolume)
  }

  @Test
  fun rapidRepeatedDragsCancelPreviousSettleTimerAndNeverJumpBack() = runTest(testDispatcher) {
    val dispatched = mutableListOf<Int>()
    coEvery { macroRepo.setVolume(any()) } coAnswers {
      val target = firstArg<Int>()
      dispatched += target
      volumeFlow.value = VolumeState(
        volume = target,
        muted = target == 0,
        available = true,
        lastNonZeroVolume = if (target > 0) target else 60,
        synced = true,
      )
      MacroResult(success = true)
    }

    val vm = createViewModel()
    advanceUntilIdle()

    // First quick raise to 85 and release.
    vm.onVolumeSliderChange(85)
    vm.onVolumeSliderChangeFinished()
    advanceTimeBy(100)
    assertEquals(listOf(85), dispatched)

    // Immediately start lowering to 25 before the first drag's settle window expires.
    vm.onVolumeSliderChange(25)
    // Advance past the first drag's 300ms settle window while still holding Drag #2.
    advanceTimeBy(250)

    // Must still be dragging at 25 and never snapped back to 85.
    assertTrue(vm.uiState.value.isDraggingVolume)
    assertEquals(25, vm.uiState.value.volumeState.displayVolume)

    vm.onVolumeSliderChangeFinished()
    advanceUntilIdle()

    assertEquals(listOf(85, 25), dispatched)
    assertEquals(25, vm.uiState.value.volumeState.displayVolume)
    assertFalse(vm.uiState.value.isDraggingVolume)
  }

  @Test
  fun inFlightVolumeSetIsNotCancelledAndFinalValueAlwaysDispatchesInOrder() = runTest(testDispatcher) {
    val dispatched = mutableListOf<Int>()
    coEvery { macroRepo.setVolume(any()) } coAnswers {
      val target = firstArg<Int>()
      dispatched += target
      delay(120)
      volumeFlow.value = VolumeState(
        volume = target,
        muted = target == 0,
        available = true,
        lastNonZeroVolume = if (target > 0) target else 60,
        synced = true,
      )
      MacroResult(success = true)
    }

    val vm = createViewModel()
    advanceUntilIdle()

    // Start dragging up to 90 and allow the first debounced dispatch (90) to start in-flight.
    vm.onVolumeSliderChange(90)
    advanceTimeBy(70)
    assertEquals(listOf(90), dispatched)

    // While setVolume(90) is still in-flight, rapidly lower to 20 and release.
    vm.onVolumeSliderChange(70)
    vm.onVolumeSliderChange(40)
    vm.onVolumeSliderChange(20)
    vm.onVolumeSliderChangeFinished()

    // When setVolume(90) finishes and emits volumeFlow=90, UI must stay at 20.
    advanceTimeBy(120)
    assertEquals(20, vm.uiState.value.volumeState.displayVolume)

    advanceUntilIdle()

    // Only the coalesced in-flight 90 and final 20 are dispatched, in order, with zero jumps.
    assertEquals(listOf(90, 20), dispatched)
    assertEquals(20, vm.uiState.value.volumeState.displayVolume)
    assertFalse(vm.uiState.value.isDraggingVolume)
  }

  @Test
  fun staleRemoteEchoDuringGraceWindowDoesNotSnapSliderBackAndLaterExternalSyncWorks() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.onVolumeSliderChange(25)
    vm.onVolumeSliderChangeFinished()
    advanceTimeBy(50)

    // Stale remote echo arrives during the post-release grace period.
    volumeFlow.value = VolumeState(volume = 80, muted = false, available = true, lastNonZeroVolume = 80, synced = true)
    advanceUntilIdle()

    // Slider stays settled at 25 and never jumps to stale 80.
    assertEquals(25, vm.uiState.value.volumeState.displayVolume)
    assertFalse(vm.uiState.value.isDraggingVolume)

    // Subsequent external Ubuntu volume change after settle updates the UI normally.
    volumeFlow.value = VolumeState(volume = 35, muted = false, available = true, lastNonZeroVolume = 35, synced = true)
    advanceUntilIdle()
    assertEquals(35, vm.uiState.value.volumeState.displayVolume)
  }

  @Test
  fun fastDragToZeroPreservesConfirmedRestoreVolumeInsteadOfTransientStep() = runTest(testDispatcher) {
    coEvery { macroRepo.setVolume(any()) } coAnswers {
      val target = firstArg<Int>()
      delay(20)
      val prev = volumeFlow.value
      val nextLastNonZero = if (target > 0) target else prev.volume.takeIf { it > 0 } ?: prev.lastNonZeroVolume
      volumeFlow.value = VolumeState(
        volume = target,
        muted = target == 0,
        available = true,
        lastNonZeroVolume = nextLastNonZero,
        synced = true,
      )
      MacroResult(success = true, output = """{"volume":$target,"muted":${target == 0},"available":true,"last_non_zero_volume":$nextLastNonZero}""")
    }

    val vm = createViewModel()
    advanceUntilIdle()

    // Drag quickly from 60 -> 35 -> 4 -> 0 so intermediate 4 is never sent to host.
    vm.onVolumeSliderChange(35)
    advanceTimeBy(5)
    vm.onVolumeSliderChange(4)
    vm.onVolumeSliderChange(0)
    vm.onVolumeSliderChangeFinished()

    // While settling, lastNonZeroVolume uses confirmed value (never transient 4%).
    assertTrue(vm.uiState.value.isDraggingVolume)
    assertEquals(60, vm.uiState.value.volumeState.lastNonZeroVolume)

    advanceUntilIdle()

    // After host confirms 35 then 0, settled restore volume matches host (35%) cleanly.
    assertFalse(vm.uiState.value.isDraggingVolume)
    assertEquals(0, vm.uiState.value.volumeState.displayVolume)
    assertEquals(35, vm.uiState.value.volumeState.lastNonZeroVolume)
  }

  @Test
  fun unmuteFallsBackTo50PercentWhenPreviousWasZero() = runTest(testDispatcher) {
    volumeFlow.value = VolumeState(volume = 0, muted = true, available = true, lastNonZeroVolume = 0, synced = true)
    val vm = createViewModel()
    advanceUntilIdle()

    vm.toggleVolumeMute()
    assertFalse(vm.uiState.value.volumeState.muted)
    assertEquals(50, vm.uiState.value.volumeState.displayVolume)

    advanceUntilIdle()
    coVerify { macroRepo.toggleMute() }
  }

  @Test
  fun reorderTilesUpdatesUiAndPersistsOrder() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.reorderTiles(fromIndex = 0, toIndex = 1)
    assertEquals(listOf("t2", "t1"), vm.uiState.value.macroTiles.map { it.id })

    advanceUntilIdle()
    coVerify { macroRepo.reorderMacroTiles(listOf("t2", "t1")) }
  }

  @Test
  fun mediaRapidSeekTapsPoolIntoSingleRelativeSeekAfter380ms() = runTest(testDispatcher) {
    mediaFlow.value = MediaState(
      available = true,
      hasActivePlayer = true,
      playerId = "org.mpris.MediaPlayer2.spotify",
      playerName = "Spotify",
      title = "Track 1",
      playbackStatus = MediaPlaybackStatus.PLAYING,
      canPlay = true,
      canPause = true,
      canSeek = true,
      synced = true,
    )

    val vm = createViewModel()
    advanceUntilIdle()

    // Tap +10s 3x rapidly (150ms apart) -> accumulates to +30s with zero RPCs sent yet
    vm.mediaForward10s()
    assertEquals(10, vm.uiState.value.pendingMediaSeekSeconds)
    advanceTimeBy(150)

    vm.mediaForward10s()
    assertEquals(20, vm.uiState.value.pendingMediaSeekSeconds)
    advanceTimeBy(150)

    vm.mediaForward10s()
    assertEquals(30, vm.uiState.value.pendingMediaSeekSeconds)
    advanceTimeBy(379)
    coVerify(exactly = 0) { mediaRepo.seekRelative(any()) }

    // Cross the 380ms trailing debounce threshold -> exactly 1 RPC for +30s
    advanceTimeBy(2)
    coVerify(exactly = 1) { mediaRepo.seekRelative(30_000_000L) }

    // Badge clears smoothly after post-commit hold window
    advanceUntilIdle()
    assertEquals(0, vm.uiState.value.pendingMediaSeekSeconds)
  }

  @Test
  fun mediaSeekPoolingNetAlgebraAndZeroCancellation() = runTest(testDispatcher) {
    mediaFlow.value = MediaState(
      available = true,
      hasActivePlayer = true,
      playerId = "org.mpris.MediaPlayer2.chromium",
      playerName = "Chromium",
      title = "YouTube Video",
      playbackStatus = MediaPlaybackStatus.PLAYING,
      canPlay = true,
      canPause = true,
      canSeek = true,
      synced = true,
    )

    val vm = createViewModel()
    advanceUntilIdle()

    // +10s then -10s nets to 0 -> immediately cancels with 0 RPCs
    vm.mediaForward10s()
    assertEquals(10, vm.uiState.value.pendingMediaSeekSeconds)
    advanceTimeBy(100)
    vm.mediaRewind10s()
    assertEquals(0, vm.uiState.value.pendingMediaSeekSeconds)
    advanceUntilIdle()
    coVerify(exactly = 0) { mediaRepo.seekRelative(any()) }

    // +10s x3 then -10s -> nets to +20s and sends 1x +20s
    vm.mediaForward10s()
    vm.mediaForward10s()
    vm.mediaForward10s()
    vm.mediaRewind10s()
    assertEquals(20, vm.uiState.value.pendingMediaSeekSeconds)
    advanceUntilIdle()
    coVerify(exactly = 1) { mediaRepo.seekRelative(20_000_000L) }
    assertEquals(0, vm.uiState.value.pendingMediaSeekSeconds)
  }

  @Test
  fun mediaPendingSeekCancelsOnNextTrackOrRemoteTrackChange() = runTest(testDispatcher) {
    mediaFlow.value = MediaState(
      available = true,
      hasActivePlayer = true,
      playerId = "org.mpris.MediaPlayer2.spotify",
      playerName = "Spotify",
      title = "Song A",
      artist = "Artist A",
      playbackStatus = MediaPlaybackStatus.PLAYING,
      canPlay = true,
      canPause = true,
      canGoNext = true,
      canSeek = true,
      synced = true,
    )

    val vm = createViewModel()
    advanceUntilIdle()

    // Start +20s burst, then tap Next before 380ms expires -> seek must be cancelled
    vm.mediaForward10s()
    vm.mediaForward10s()
    assertEquals(20, vm.uiState.value.pendingMediaSeekSeconds)
    advanceTimeBy(120)
    vm.mediaNext()
    assertEquals(0, vm.uiState.value.pendingMediaSeekSeconds)
    advanceUntilIdle()
    coVerify(exactly = 1) { mediaRepo.next() }
    coVerify(exactly = 0) { mediaRepo.seekRelative(any()) }

    // Start -20s burst, then remote track changes -> seek must be cancelled
    vm.mediaRewind10s()
    vm.mediaRewind10s()
    assertEquals(-20, vm.uiState.value.pendingMediaSeekSeconds)
    mediaFlow.value = mediaFlow.value.copy(title = "Song B")
    advanceUntilIdle()
    assertEquals(0, vm.uiState.value.pendingMediaSeekSeconds)
    coVerify(exactly = 0) { mediaRepo.seekRelative(any()) }
  }

  @Test
  fun mediaSeekBackToBackBurstsWhileInFlightDispatchSequentially() = runTest(testDispatcher) {
    val dispatched = mutableListOf<Long>()
    coEvery { mediaRepo.seekRelative(any()) } coAnswers {
      dispatched += firstArg<Long>()
      delay(450)
      MacroResult(success = true)
    }

    mediaFlow.value = MediaState(
      available = true,
      hasActivePlayer = true,
      playerId = "org.mpris.MediaPlayer2.vlc",
      playerName = "VLC",
      title = "Movie",
      playbackStatus = MediaPlaybackStatus.PLAYING,
      canPlay = true,
      canPause = true,
      canSeek = true,
      synced = true,
    )

    val vm = createViewModel()
    advanceUntilIdle()

    // Burst #1: +30s
    vm.mediaForward10s()
    vm.mediaForward10s()
    vm.mediaForward10s()
    advanceTimeBy(385)
    assertEquals(listOf(30_000_000L), dispatched)

    // While Burst #1 (450ms RPC) is still in-flight, trigger Burst #2 (-20s)
    vm.mediaRewind10s()
    vm.mediaRewind10s()
    assertEquals(-20, vm.uiState.value.pendingMediaSeekSeconds)

    advanceUntilIdle()
    assertEquals(listOf(30_000_000L, -20_000_000L), dispatched)
    assertEquals(0, vm.uiState.value.pendingMediaSeekSeconds)
  }

  @Test
  fun mediaCapabilitiesGuardControlsAndSwitchPlayerWorks() = runTest(testDispatcher) {
    mediaFlow.value = MediaState(
      available = true,
      hasActivePlayer = true,
      playerId = "org.mpris.MediaPlayer2.firefox",
      playerName = "Firefox",
      title = "YouTube Live",
      playbackStatus = MediaPlaybackStatus.PAUSED,
      canPlay = true,
      canPause = true,
      canGoNext = false,
      canGoPrevious = false,
      canSeek = false,
      players = listOf(
        MediaPlayerSummary("org.mpris.MediaPlayer2.firefox", "Firefox", MediaPlaybackStatus.PAUSED),
        MediaPlayerSummary("org.mpris.MediaPlayer2.spotify", "Spotify", MediaPlaybackStatus.PAUSED),
      ),
      synced = true,
    )

    val vm = createViewModel()
    advanceUntilIdle()

    // Disabled capabilities must not dispatch RPCs
    vm.mediaNext()
    vm.mediaPrevious()
    vm.mediaRewind10s()
    vm.mediaForward10s()
    advanceUntilIdle()
    coVerify(exactly = 0) { mediaRepo.next() }
    coVerify(exactly = 0) { mediaRepo.previous() }
    coVerify(exactly = 0) { mediaRepo.seekRelative(any()) }

    // Allowed Play/Pause and Player Switch dispatch normally
    vm.toggleMediaPlayPause()
    vm.selectMediaPlayer("org.mpris.MediaPlayer2.spotify")
    advanceUntilIdle()
    coVerify(exactly = 1) { mediaRepo.playPause() }
    coVerify(exactly = 1) { mediaRepo.selectPlayer("org.mpris.MediaPlayer2.spotify") }
  }

  @Test
  fun mediaInlineArtworkAndUrlFallbackFetchFromHostOnce() = runTest(testDispatcher) {
    val thumbBytes = byteArrayOf(1, 2, 3, 4)
    coEvery { mediaRepo.getArtwork("local-hash") } returns MediaArtwork("local-hash", "image/jpeg", thumbBytes)
    coEvery { mediaRepo.getArtwork("remote-hash") } returns MediaArtwork("remote-hash", "image/jpeg", thumbBytes)

    val vm = createViewModel()
    advanceUntilIdle()

    // Inline local file:// artwork auto-fetches from host
    mediaFlow.value = MediaState(
      available = true,
      hasActivePlayer = true,
      playerId = "org.mpris.MediaPlayer2.chromium",
      playerName = "Chromium",
      playbackStatus = MediaPlaybackStatus.PAUSED,
      artworkId = "local-hash",
      artworkInline = true,
      synced = true,
    )
    advanceUntilIdle()
    coVerify(exactly = 1) { mediaRepo.getArtwork("local-hash") }
    assertEquals("local-hash", vm.uiState.value.mediaArtworkBytesId)
    assertTrue(vm.uiState.value.mediaArtworkBytes?.contentEquals(thumbBytes) == true)

    // Remote https:// URL does not fetch from host unless Coil reports load failure
    mediaFlow.value = mediaFlow.value.copy(
      artworkId = "remote-hash",
      artworkUrl = "https://i.scdn.co/image/test",
      artworkInline = false,
    )
    advanceUntilIdle()
    coVerify(exactly = 0) { mediaRepo.getArtwork("remote-hash") }

    vm.onMediaArtworkUrlLoadFailed("remote-hash")
    vm.onMediaArtworkUrlLoadFailed("remote-hash") // duplicate failure must not re-fetch
    advanceUntilIdle()
    coVerify(exactly = 1) { mediaRepo.getArtwork("remote-hash") }
    assertEquals("remote-hash", vm.uiState.value.mediaArtworkBytesId)
  }

  @Test
  fun batterySelectionTogglesAndAutoCollapsesWhenDeviceDisconnects() = runTest(testDispatcher) {
    val laptop = BatteryDevice(
      id = "upower:BAT0",
      name = "Laptop",
      category = "laptop",
      connectionType = "internal",
      isHostBattery = true,
      percentage = 95,
      powerState = BatteryPowerState.FULLY_CHARGED,
    )
    val buds = BatteryDevice(
      id = "bt:78:c1:1d:c0:83:4c",
      name = "Galaxy Buds3 FE",
      category = "headset",
      connectionType = "bluetooth",
      percentage = 18,
      powerState = BatteryPowerState.DISCHARGING,
      warningLevel = BatteryWarningLevel.LOW,
    )
    batteryFlow.value = BatteryState(
      available = true,
      devices = listOf(laptop, buds),
      bluezHint = BlueZBatteryHint(show = false, experimentalEnabled = true),
      synced = true,
    )

    val vm = createViewModel()
    advanceUntilIdle()
    coVerify(exactly = 1) { batteryRepo.getBattery() }

    // Select buds pill
    vm.selectBatteryDevice(buds.id)
    assertEquals(buds.id, vm.uiState.value.selectedBatteryDeviceId)

    // Tap again collapses
    vm.selectBatteryDevice(buds.id)
    assertEquals(null, vm.uiState.value.selectedBatteryDeviceId)

    // Select buds again, then simulate buds disconnecting -> must auto-collapse
    vm.selectBatteryDevice(buds.id)
    assertEquals(buds.id, vm.uiState.value.selectedBatteryDeviceId)

    batteryFlow.value = batteryFlow.value.copy(devices = listOf(laptop))
    advanceUntilIdle()
    assertEquals(null, vm.uiState.value.selectedBatteryDeviceId)
  }

  @Test
  fun batteryRefreshHandlesLegacyHostUnavailableGracefully() = runTest(testDispatcher) {
    batteryFlow.value = BatteryState(available = true, synced = false)
    coEvery { batteryRepo.getBattery() } returns MacroResult(
      success = false,
      error = "macro action \"battery_get\" is not allowlisted",
    )
    coEvery { batteryRepo.refreshBattery() } returns MacroResult(
      success = false,
      error = "macro action \"battery_refresh\" is not allowlisted",
    )

    val vm = createViewModel()
    advanceUntilIdle()

    assertFalse(vm.uiState.value.batteryState.available)
    assertTrue(vm.uiState.value.batteryState.synced)

    vm.refreshBattery()
    advanceUntilIdle()
    coVerify(exactly = 1) { batteryRepo.refreshBattery() }
    assertFalse(vm.uiState.value.isRefreshingBattery)
    assertFalse(vm.uiState.value.batteryState.available)
  }

  @Test
  fun pinnedAppTileLaunchesViaAppsRepoAndEditModeUnpinsSafely() = runTest(testDispatcher) {
    val pinnedChrome = MacroTile(
      id = "app:google-chrome.desktop",
      title = "Google Chrome",
      subtitle = "Internet",
      action = "app_launch",
      iconKey = "app_internet",
      position = 2,
      enabled = true,
      desktopId = "google-chrome.desktop",
      iconId = "chrome-icon",
    )
    tilesFlow.value = listOf(
      MacroTile("macro-lock-screen", "Lock Screen", "Instant lock", "lock_screen", "lock", 0, true),
      MacroTile("slot-apps", "Apps", "Launch Ubuntu apps", "open_apps", "apps", 1, true),
      pinnedChrome,
    )
    appsFlow.value = AppsCatalogState(
      available = true,
      synced = true,
      apps = listOf(
        DesktopApp("google-chrome.desktop", "Google Chrome", category = AppCategory.INTERNET, isFavorite = true, favoriteOrder = 0),
        DesktopApp("org.gnome.Settings.desktop", "Settings", category = AppCategory.SYSTEM),
      ),
    )

    val vm = createViewModel()
    advanceUntilIdle()

    val appsTile = vm.uiState.value.macroTiles.first { it.id == "slot-apps" }
    assertEquals("1 favorites · 2 apps", appsTile.subtitle)
    assertTrue(vm.uiState.value.hasPinnedApps)

    vm.executeTile(pinnedChrome)
    runCurrent()
    coVerify(exactly = 1) { appsRepo.launchApp("google-chrome.desktop") }
    assertEquals("Launched Google Chrome", vm.uiState.value.lastMessage)
    assertEquals(BannerSeverity.SUCCESS, vm.uiState.value.banner?.severity)

    advanceTimeBy(3_000L)
    runCurrent()
    assertNull(vm.uiState.value.banner)
    assertEquals("", vm.uiState.value.lastMessage)

    vm.toggleEditDeckMode()
    assertTrue(vm.uiState.value.isEditDeckMode)
    vm.unpinTile(pinnedChrome)
    runCurrent()
    coVerify(exactly = 1) { macroRepo.unpinAppTile("google-chrome.desktop") }
    assertEquals("Unpinned Google Chrome", vm.uiState.value.lastMessage)
    assertEquals(BannerSeverity.INFO, vm.uiState.value.banner?.severity)
    advanceUntilIdle()
    assertNull(vm.uiState.value.banner)

    // Removing the last pinned tile automatically exits edit mode.
    tilesFlow.value = tilesFlow.value.filterNot { it.isPinnedApp }
    advanceUntilIdle()
    assertFalse(vm.uiState.value.isEditDeckMode)
  }

  @Test
  fun rapidReorderTilesCoalescesRoomWritesAndResistsStaleEmissions() = runTest(testDispatcher) {
    tilesFlow.value = listOf(
      MacroTile("t1", "Lock", "", "lock_screen", "lock", 0, true),
      MacroTile("t2", "Display", "", "open_display", "display", 1, true),
      MacroTile("t3", "Apps", "", "open_apps", "apps", 2, true),
    )
    val vm = createViewModel()
    advanceUntilIdle()

    // Perform rapid multi-step drag: t1 from 0 -> 1 -> 2 within the 120ms debounce window.
    vm.reorderTiles(fromIndex = 0, toIndex = 1)
    advanceTimeBy(40)
    vm.reorderTiles(fromIndex = 1, toIndex = 2)
    assertEquals(listOf("t2", "t3", "t1"), vm.uiState.value.macroTiles.map { it.id })

    // Stale Room emission arriving mid-drag must not overwrite the user's in-progress order.
    tilesFlow.value = listOf(
      MacroTile("t1", "Lock", "", "lock_screen", "lock", 0, true),
      MacroTile("t2", "Display", "", "open_display", "display", 1, true),
      MacroTile("t3", "Apps", "", "open_apps", "apps", 2, true),
    )
    advanceTimeBy(40)
    assertEquals(listOf("t2", "t3", "t1"), vm.uiState.value.macroTiles.map { it.id })
    coVerify(exactly = 0) { macroRepo.reorderMacroTiles(any()) }

    // After 120ms debounce completes, only the final coalesced order is persisted once.
    advanceUntilIdle()
    coVerify(exactly = 1) { macroRepo.reorderMacroTiles(listOf("t2", "t3", "t1")) }
  }

  @Test
  fun disconnectCancelsInFlightSeekAndSuppressesErrorBanner() = runTest(testDispatcher) {
    coEvery { mediaRepo.seekRelative(any()) } coAnswers {
      delay(300)
      MacroResult(success = false, error = "Disconnected")
    }
    mediaFlow.value = MediaState(
      available = true,
      hasActivePlayer = true,
      playerId = "org.mpris.MediaPlayer2.spotify",
      playerName = "Spotify",
      title = "Track 1",
      playbackStatus = MediaPlaybackStatus.PLAYING,
      canPlay = true,
      canPause = true,
      canSeek = true,
      synced = true,
    )

    val vm = createViewModel()
    advanceUntilIdle()

    vm.mediaForward10s()
    advanceTimeBy(390) // seekDispatchJob is now in-flight inside mediaRepo.seekRelative

    connectionStateFlow.value = ConnectionState.Disconnected
    advanceTimeBy(310)
    runCurrent()

    assertEquals(0, vm.uiState.value.pendingMediaSeekSeconds)
    assertNull(vm.uiState.value.banner)
    assertFalse(vm.uiState.value.lastMessage.startsWith("Seek failed:"))
  }

  @Test
  fun initialStateStartsEmptyAndBannersAutoDismissAndDismissManually() = runTest(testDispatcher) {
    assertEquals("", DashboardUiState().lastMessage)
    assertNull(DashboardUiState().banner)

    coEvery { connectionRepo.ping() } returns Result.success(4L)
    val vm = createViewModel()
    advanceUntilIdle()
    assertEquals("", vm.uiState.value.lastMessage)
    assertNull(vm.uiState.value.banner)

    // Success banner auto-dismisses at 3000ms.
    vm.ping()
    runCurrent()
    assertEquals("Pong received (4 ms)", vm.uiState.value.lastMessage)
    assertEquals(BannerSeverity.SUCCESS, vm.uiState.value.banner?.severity)

    advanceTimeBy(2_999L)
    runCurrent()
    assertEquals("Pong received (4 ms)", vm.uiState.value.banner?.message)

    advanceTimeBy(1L)
    runCurrent()
    assertNull(vm.uiState.value.banner)
    assertEquals("", vm.uiState.value.lastMessage)

    // Error banner stays at 3000ms and auto-dismisses at 5000ms.
    coEvery { connectionRepo.ping() } returns Result.failure(IllegalStateException("timeout"))
    vm.ping()
    runCurrent()
    assertEquals("Ping failed: timeout", vm.uiState.value.lastMessage)
    assertEquals(BannerSeverity.ERROR, vm.uiState.value.banner?.severity)

    advanceTimeBy(3_000L)
    runCurrent()
    assertEquals("Ping failed: timeout", vm.uiState.value.banner?.message)

    advanceTimeBy(2_000L)
    runCurrent()
    assertNull(vm.uiState.value.banner)

    // Manual dismiss clears immediately.
    vm.ping()
    runCurrent()
    assertEquals("Ping failed: timeout", vm.uiState.value.banner?.message)
    vm.dismissBanner()
    assertNull(vm.uiState.value.banner)
    assertEquals("", vm.uiState.value.lastMessage)
  }

  @Test
  fun dashboardUiStateUsesValueEqualityForAppIconBytesMapAndBanner() {
    val stateA = DashboardUiState(
      appIconBytesById = mapOf("icon-1" to byteArrayOf(1, 2, 3)),
      banner = InAppBanner(id = 1L, message = "Pong received (4 ms)", severity = BannerSeverity.SUCCESS),
    )
    val stateB = DashboardUiState(
      appIconBytesById = mapOf("icon-1" to byteArrayOf(1, 2, 3)),
      banner = InAppBanner(id = 1L, message = "Pong received (4 ms)", severity = BannerSeverity.SUCCESS),
    )
    val stateC = DashboardUiState(
      appIconBytesById = mapOf("icon-1" to byteArrayOf(9, 8, 7)),
    )
    val stateReTriggered = DashboardUiState(
      appIconBytesById = mapOf("icon-1" to byteArrayOf(1, 2, 3)),
      banner = InAppBanner(id = 2L, message = "Pong received (4 ms)", severity = BannerSeverity.SUCCESS),
    )

    assertEquals(stateA, stateB)
    assertEquals(stateA.hashCode(), stateB.hashCode())
    assertNotEquals(stateA, stateC)
    assertNotEquals(stateA, stateReTriggered)
  }

  @Test
  fun lockScreenDispatchesLockMacroAndUpdatesBanner() = runTest(testDispatcher) {
    coEvery { macroRepo.sendMacro(any(), any()) } returns MacroResult(success = true)
    tilesFlow.value = listOf(
      MacroTile("macro-lock-screen", "Lock Screen", "Instant Ubuntu lock", "lock_screen", "lock", 0, true),
    )

    val vm = createViewModel()
    advanceUntilIdle()

    vm.lockScreen()
    runCurrent()
    coVerify(exactly = 1) { macroRepo.sendMacro("macro-lock-screen", "lock_screen") }
    assertEquals("Lock Screen executed", vm.uiState.value.lastMessage)
    assertEquals(BannerSeverity.SUCCESS, vm.uiState.value.banner?.severity)
  }

  @Test
  fun reorderPinnedAppsPersistsOrderWhilePreservingNonPinnedTiles() = runTest(testDispatcher) {
    val chrome = MacroTile(
      id = "app:chrome.desktop",
      title = "Chrome",
      subtitle = "Internet",
      action = "app_launch",
      iconKey = "app_internet",
      position = 1,
      enabled = true,
      desktopId = "chrome.desktop",
    )
    val vscode = MacroTile(
      id = "app:code.desktop",
      title = "VS Code",
      subtitle = "Dev",
      action = "app_launch",
      iconKey = "app_dev",
      position = 3,
      enabled = true,
      desktopId = "code.desktop",
    )
    val terminal = MacroTile(
      id = "app:terminal.desktop",
      title = "Terminal",
      subtitle = "System",
      action = "app_launch",
      iconKey = "app_system",
      position = 4,
      enabled = true,
      desktopId = "terminal.desktop",
    )
    tilesFlow.value = listOf(
      MacroTile("macro-lock-screen", "Lock Screen", "Instant lock", "lock_screen", "lock", 0, true),
      chrome,
      MacroTile("slot-display", "Display", "Brightness", "open_display", "display", 2, true),
      vscode,
      terminal,
    )

    val vm = createViewModel()
    advanceUntilIdle()

    assertEquals(
      listOf("app:chrome.desktop", "app:code.desktop", "app:terminal.desktop"),
      vm.uiState.value.pinnedApps.map { it.id },
    )

    vm.reorderPinnedApps(fromPinnedIndex = 0, toPinnedIndex = 2)
    assertEquals(
      listOf("app:code.desktop", "app:terminal.desktop", "app:chrome.desktop"),
      vm.uiState.value.pinnedApps.map { it.id },
    )
    // Non-pinned slots stay in their original positions while pinned slots swap cleanly.
    assertEquals(
      listOf(
        "macro-lock-screen",
        "app:code.desktop",
        "slot-display",
        "app:terminal.desktop",
        "app:chrome.desktop",
      ),
      vm.uiState.value.macroTiles.map { it.id },
    )

    advanceUntilIdle()
    coVerify(exactly = 1) {
      macroRepo.reorderMacroTiles(
        listOf(
          "macro-lock-screen",
          "app:code.desktop",
          "slot-display",
          "app:terminal.desktop",
          "app:chrome.desktop",
        ),
      )
    }
  }

  @Test
  fun clearSelectedBatteryDeviceResetsSelection() = runTest(testDispatcher) {
    val laptop = BatteryDevice(
      id = "upower:BAT0",
      name = "Laptop",
      category = "laptop",
      connectionType = "internal",
      isHostBattery = true,
      percentage = 82,
      powerState = BatteryPowerState.DISCHARGING,
    )
    batteryFlow.value = BatteryState(available = true, devices = listOf(laptop), synced = true)

    val vm = createViewModel()
    advanceUntilIdle()

    vm.selectBatteryDevice(laptop.id)
    assertEquals(laptop.id, vm.uiState.value.selectedBatteryDeviceId)

    vm.clearSelectedBatteryDevice()
    assertNull(vm.uiState.value.selectedBatteryDeviceId)
  }

  @Test
  fun toggleFanModeSwitchesBetweenAutoAndMaxAndRespectsSetupRequired() = runTest(testDispatcher) {
    powerFlow.value = PowerState(
      available = true,
      fan = FanState(supported = true, controllable = true, setupRequired = false, mode = FanMode.AUTO),
      synced = true,
    )
    val vm = createViewModel()
    advanceUntilIdle()

    vm.toggleFanMode()
    advanceUntilIdle()
    coVerify(exactly = 1) { powerRepo.setFanMode(FanMode.MAX) }

    powerFlow.value = powerFlow.value.copy(
      fan = FanState(supported = true, controllable = false, setupRequired = true, mode = FanMode.AUTO),
    )
    advanceUntilIdle()

    vm.toggleFanMode()
    runCurrent()
    // Should surface setup banner instead of calling setFanMode when setupRequired=true.
    coVerify(exactly = 1) { powerRepo.setFanMode(any()) }
    assertEquals(BannerSeverity.INFO, vm.uiState.value.banner?.severity)
  }

  @Test
  fun toggleNightLightInvokesDisplayUseCaseAndShowsFeedback() = runTest(testDispatcher) {
    displayFlow.value = DisplayState(
      available = true,
      nightLight = NightLightState(supported = true, enabled = false, active = false),
      synced = true,
    )
    val vm = createViewModel()
    advanceUntilIdle()

    vm.toggleNightLight()
    runCurrent()
    coVerify(exactly = 1) { displayRepo.setNightLight(enabled = true, temperature = null) }
    assertEquals(BannerSeverity.SUCCESS, vm.uiState.value.banner?.severity)

    displayFlow.value = displayFlow.value.copy(
      nightLight = NightLightState(supported = true, enabled = true, active = true),
    )
    runCurrent()

    vm.toggleNightLight()
    runCurrent()
    coVerify(exactly = 1) { displayRepo.setNightLight(enabled = false, temperature = null) }
  }

  @Test
  fun cyclePowerProfileCyclesAvailableProfilesInCanonicalOrder() = runTest(testDispatcher) {
    val allProfiles = listOf(PowerProfile.POWER_SAVER, PowerProfile.BALANCED, PowerProfile.PERFORMANCE)
    powerFlow.value = PowerState(
      available = true,
      profileAvailable = true,
      activeProfile = PowerProfile.BALANCED,
      availableProfiles = allProfiles,
      synced = true,
    )
    val vm = createViewModel()
    advanceUntilIdle()

    vm.cyclePowerProfile()
    advanceUntilIdle()
    coVerify(exactly = 1) { powerRepo.setPowerProfile(PowerProfile.PERFORMANCE) }

    powerFlow.value = powerFlow.value.copy(activeProfile = PowerProfile.PERFORMANCE)
    advanceUntilIdle()

    vm.cyclePowerProfile()
    advanceUntilIdle()
    coVerify(exactly = 1) { powerRepo.setPowerProfile(PowerProfile.POWER_SAVER) }

    // Single-profile host cannot cycle.
    val singleProfileState = powerFlow.value.copy(availableProfiles = listOf(PowerProfile.BALANCED))
    assertNull(DashboardViewModel.nextPowerProfile(singleProfileState))
  }

  @Test
  fun keepScreenAwakePreferencesPersistAndUpdateState() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.setKeepScreenAwake(false)
    vm.setKeepScreenAwakeMinBatteryPercent(50)
    advanceUntilIdle()

    assertFalse(vm.uiState.value.keepScreenAwake)
    assertEquals(50, vm.uiState.value.keepScreenAwakeMinBatteryPercent)
    coVerify(exactly = 1) { preferencesRepo.setKeepScreenAwake(false) }
    coVerify(exactly = 1) { preferencesRepo.setKeepScreenAwakeMinBatteryPercent(50) }
  }

  @Test
  fun portraitHeaderDynamicMappingRejectsHeadersAndMapsPinnedIndices() {
    val slots = PortraitDashboardHeaderSlot.entries
    val headerCount = slots.size
    assertEquals(6, headerCount)
    assertEquals(
      listOf(
        PortraitDashboardHeaderSlot.VOLUME,
        PortraitDashboardHeaderSlot.BENTO,
        PortraitDashboardHeaderSlot.MEDIA,
        PortraitDashboardHeaderSlot.QUICK_ACTIONS,
        PortraitDashboardHeaderSlot.QUICK_FOCUS,
        PortraitDashboardHeaderSlot.PINNED_HEADER,
      ),
      slots,
    )

    // Dragging inside header slots must be ignored.
    assertNull(resolvePortraitPinnedReorderIndices(0, 1, headerCount, pinnedCount = 3))
    assertNull(resolvePortraitPinnedReorderIndices(headerCount - 1, headerCount, headerCount, pinnedCount = 3))

    // Valid pinned app indices map cleanly relative to dynamic headerItemCount.
    assertEquals(
      0 to 2,
      resolvePortraitPinnedReorderIndices(headerCount, headerCount + 2, headerCount, pinnedCount = 3),
    )

    // Out-of-bounds target index is rejected safely.
    assertNull(resolvePortraitPinnedReorderIndices(headerCount, headerCount + 3, headerCount, pinnedCount = 3))
  }

  @Test
  fun muteAndUnmuteNotificationAppPersistPreferencesAndPruneHistory() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.muteNotificationApp("Slack")
    runCurrent()
    coVerify(exactly = 1) { preferencesRepo.setNotificationAppMuted("Slack", true) }
    io.mockk.verify(exactly = 1) { notificationMirrorRepo.removeAppFromHistory("Slack") }

    vm.unmuteNotificationApp("Slack")
    runCurrent()
    coVerify(exactly = 1) { preferencesRepo.setNotificationAppMuted("Slack", false) }

    vm.setNotificationsEnabled(false)
    runCurrent()
    assertFalse(vm.uiState.value.notificationsEnabled)
    coVerify(exactly = 1) { preferencesRepo.setNotificationsEnabled(false) }
  }

  @Test
  fun volumeDragFailureShowsErrorBannerAndDeduplicatesRefreshAndMicMute() = runTest(testDispatcher) {
    var refreshCalls = 0
    var micMuteCalls = 0
    coEvery { macroRepo.setVolume(any()) } returns MacroResult(success = false, error = "sink offline")
    coEvery { macroRepo.refreshVolume() } coAnswers {
      refreshCalls++
      delay(100)
      MacroResult(success = true)
    }
    coEvery { audioRepo.toggleMicMute() } coAnswers {
      micMuteCalls++
      delay(100)
      MacroResult(success = true)
    }

    val vm = createViewModel()
    advanceUntilIdle()
    refreshCalls = 0
    micMuteCalls = 0

    // Dragging volume when RPC fails must show error banner after release while connected.
    vm.onVolumeSliderChange(40)
    vm.onVolumeSliderChangeFinished()
    runCurrent()

    assertEquals(BannerSeverity.ERROR, vm.uiState.value.banner?.severity)
    assertEquals("sink offline", vm.uiState.value.banner?.message)

    // Calling refreshVolume again while already in-flight must be deduplicated.
    vm.refreshVolume()
    vm.refreshVolume()

    // Double-tapping toggleMicMute while in-flight must dispatch only once.
    vm.toggleMicMute()
    vm.toggleMicMute()

    advanceUntilIdle()

    assertEquals(1, micMuteCalls)
    assertEquals(1, refreshCalls)
  }

  @Test
  fun mediaBlankUrlFetchesFromHostMarksFailedArtworkIdAndDisconnectClearsBytes() = runTest(testDispatcher) {
    coEvery { mediaRepo.getArtwork("art-http-fail") } returns null
    coEvery { mediaRepo.getArtwork("art-ok") } returns MediaArtwork(
      artworkId = "art-ok",
      mimeType = "image/jpeg",
      bytes = byteArrayOf(1, 2, 3),
    )

    val vm = createViewModel()
    advanceUntilIdle()

    // Non-inline track whose URL was sanitized to blank must fall back to host fetch; null marks failedArtworkId.
    mediaFlow.value = MediaState(
      available = true,
      hasActivePlayer = true,
      playerId = "p1",
      title = "Track 1",
      artworkId = "art-http-fail",
      artworkUrl = "",
      artworkInline = false,
      synced = true,
    )
    advanceUntilIdle()
    assertEquals("art-http-fail", vm.uiState.value.failedArtworkId)
    assertNull(vm.uiState.value.mediaArtworkBytes)

    // Next track succeeds -> failedArtworkId clears and bytes populate.
    mediaFlow.value = mediaFlow.value.copy(
      title = "Track 2",
      artworkId = "art-ok",
      artworkInline = true,
    )
    advanceUntilIdle()
    assertEquals("", vm.uiState.value.failedArtworkId)
    assertEquals("art-ok", vm.uiState.value.mediaArtworkBytesId)
    assertEquals(3, vm.uiState.value.mediaArtworkBytes?.size)

    // Disconnect must clear mediaArtworkBytes & mediaArtworkBytesId.
    connectionStateFlow.value = ConnectionState.Disconnected
    advanceUntilIdle()
    assertNull(vm.uiState.value.mediaArtworkBytes)
    assertEquals("", vm.uiState.value.mediaArtworkBytesId)
    assertEquals("", vm.uiState.value.failedArtworkId)
  }

  @Test
  fun mediaControlsDeduplicateConcurrentTapsAndSeekClampsToBounds() = runTest(testDispatcher) {
    var playPauseCalls = 0
    var selectCalls = 0
    var refreshCalls = 0
    coEvery { mediaRepo.playPause() } coAnswers {
      playPauseCalls++
      delay(100)
      MacroResult(success = true)
    }
    coEvery { mediaRepo.selectPlayer("p2") } coAnswers {
      selectCalls++
      delay(100)
      MacroResult(success = true)
    }
    coEvery { mediaRepo.refreshMedia() } coAnswers {
      refreshCalls++
      delay(100)
      MacroResult(success = true)
    }

    mediaFlow.value = MediaState(
      available = true,
      hasActivePlayer = true,
      playerId = "p1",
      title = "Song",
      canPlay = true,
      canPause = true,
      canSeek = true,
      synced = true,
    )

    val vm = createViewModel()
    advanceUntilIdle()
    refreshCalls = 0

    // Double-taps while in-flight must each dispatch only once, without blocking each other.
    vm.toggleMediaPlayPause()
    vm.toggleMediaPlayPause()
    vm.selectMediaPlayer("p2")
    vm.selectMediaPlayer("p2")
    vm.refreshMedia()
    vm.refreshMedia()

    // Spamming +10s seek beyond 3600s must clamp to MAX_MEDIA_SEEK_DELTA_SECONDS.
    repeat(400) {
      vm.mediaForward10s()
    }
    assertEquals(DashboardViewModel.MAX_MEDIA_SEEK_DELTA_SECONDS, vm.uiState.value.pendingMediaSeekSeconds)

    advanceUntilIdle()

    assertEquals(1, playPauseCalls)
    assertEquals(1, selectCalls)
    assertEquals(1, refreshCalls)
  }

  @Test
  fun smartPinnedAppsRoutesByRunningWindowCountAndFocusState() = runTest(testDispatcher) {
    val codeTile = MacroTile(
      id = "app:code.desktop",
      title = "VS Code",
      subtitle = "Pinned",
      action = "app_launch",
      iconKey = "app_dev",
      position = 2,
      enabled = true,
      desktopId = "code.desktop",
    )
    tilesFlow.value = listOf(codeTile)

    val vm = createViewModel()
    advanceUntilIdle()

    // 1. 0 matching windows -> app_launch
    vm.onPinnedAppClick(codeTile)
    advanceUntilIdle()
    coVerify(exactly = 1) { appsRepo.launchApp("code.desktop") }
    assertNull(vm.uiState.value.appWindowsSheetTile)

    // 2. 1 unfocused window -> 1-tap window_focus
    val w1 = DesktopWindow(id = "101", title = "Project A", appName = "VS Code", desktopId = "code.desktop", focused = false)
    windowsFlow.value = WindowsState(available = true, windows = listOf(w1), synced = true)
    advanceUntilIdle()

    vm.onPinnedAppClick(codeTile)
    advanceUntilIdle()
    coVerify(exactly = 1) { windowsRepo.focusWindow("101") }
    assertNull(vm.uiState.value.appWindowsSheetTile)

    // 3. 1 already-focused window -> opens App Windows mini sheet (with Open New Window)
    windowsFlow.value = WindowsState(available = true, focusedWindowId = "101", windows = listOf(w1.copy(focused = true)), synced = true)
    advanceUntilIdle()

    vm.onPinnedAppClick(codeTile)
    assertEquals(codeTile, vm.uiState.value.appWindowsSheetTile)

    vm.launchNewWindowFromSheet(codeTile)
    advanceUntilIdle()
    assertNull(vm.uiState.value.appWindowsSheetTile)
    coVerify(exactly = 2) { appsRepo.launchApp("code.desktop") }

    // 4. >= 2 windows -> opens App Windows mini sheet -> focusWindowFromSheet focuses chosen window
    val w2 = DesktopWindow(id = "202", title = "Project B", appName = "VS Code", desktopId = "code.desktop", focused = false)
    windowsFlow.value = WindowsState(available = true, focusedWindowId = "101", windows = listOf(w1.copy(focused = true), w2), synced = true)
    advanceUntilIdle()

    vm.onPinnedAppClick(codeTile)
    assertEquals(codeTile, vm.uiState.value.appWindowsSheetTile)

    vm.focusWindowFromSheet(w2)
    advanceUntilIdle()
    assertNull(vm.uiState.value.appWindowsSheetTile)
    coVerify(exactly = 1) { windowsRepo.focusWindow("202") }
  }

  @Test
  fun syncWindowsSummaryTransientErrorDoesNotMarkSetupRequired() = runTest(testDispatcher) {
    windowsFlow.value = WindowsState(available = false, setupRequired = false, synced = false)
    coEvery { windowsRepo.getWindows() } returns MacroResult(success = false, error = "Macro dispatch timed out")

    val vm = createViewModel()
    advanceUntilIdle()

    assertFalse(vm.uiState.value.windowsState.available)
    assertFalse(vm.uiState.value.windowsState.setupRequired)
    assertTrue(vm.uiState.value.windowsState.synced)
  }

  @Test
  fun disconnectCancelsInFlightPingAndMediaNextPreviousAndSuppressesErrorBanners() = runTest(testDispatcher) {
    coEvery { connectionRepo.ping() } coAnswers {
      delay(300)
      Result.failure(IllegalStateException("Disconnected"))
    }
    coEvery { mediaRepo.next() } coAnswers {
      delay(300)
      MacroResult(success = false, error = "Disconnected")
    }
    coEvery { mediaRepo.previous() } coAnswers {
      delay(300)
      MacroResult(success = false, error = "Disconnected")
    }
    mediaFlow.value = MediaState(
      available = true,
      hasActivePlayer = true,
      playerId = "p1",
      title = "Song",
      canGoNext = true,
      canGoPrevious = true,
      synced = true,
    )

    val vm = createViewModel()
    advanceUntilIdle()

    vm.ping()
    vm.mediaNext()
    vm.mediaPrevious()
    advanceTimeBy(50)

    connectionStateFlow.value = ConnectionState.Disconnected
    advanceUntilIdle()

    assertNull(vm.uiState.value.banner)
    assertEquals("", vm.uiState.value.lastMessage)

    // Disconnected pinned tile updates must not trigger app icon RPC fetches.
    tilesFlow.value = listOf(
      MacroTile(
        id = "app:code.desktop",
        title = "VS Code",
        subtitle = "Dev",
        action = "app_launch",
        iconKey = "app_dev",
        position = 0,
        enabled = true,
        desktopId = "code.desktop",
        iconId = "icon-code-offline",
      ),
    )
    advanceUntilIdle()
    coVerify(exactly = 0) { appsRepo.getAppIcon("icon-code-offline") }
  }

  @Test
  fun extensionsStateSkipsWindowsSyncWhenQuickFocusDisabledAndSyncsWhenEnabled() = runTest(testDispatcher) {
    windowsFlow.value = WindowsState(available = false, synced = false)
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "quickfocus", name = "Quick Focus", version = "2.2.0", status = "disabled"),
        HostExtensionInfo(id = "notifications", name = "Notifications", version = "2.2.0", status = "disabled"),
      ),
    )

    val codeTile = MacroTile(
      id = "app:code.desktop",
      title = "VS Code",
      subtitle = "Pinned",
      action = "app_launch",
      iconKey = "app_dev",
      position = 2,
      enabled = true,
      desktopId = "code.desktop",
    )
    tilesFlow.value = listOf(codeTile)

    val vm = createViewModel()
    advanceUntilIdle()

    assertFalse(vm.uiState.value.quickFocusEnabled)
    assertFalse(vm.uiState.value.notificationsExtensionEnabled)
    coVerify(exactly = 0) { windowsRepo.getWindows() }

    // Even if cached windows exist, pinned app click must treat as standard app_launch when quickfocus disabled.
    val w1 = DesktopWindow(id = "101", title = "Project A", appName = "VS Code", desktopId = "code.desktop", focused = false)
    windowsFlow.value = WindowsState(available = true, windows = listOf(w1), synced = false)
    advanceUntilIdle()
    assertTrue(vm.uiState.value.matchingWindowsForTile(codeTile).isEmpty())
    vm.onPinnedAppClick(codeTile)
    advanceUntilIdle()
    coVerify(exactly = 1) { appsRepo.launchApp("code.desktop") }
    coVerify(exactly = 0) { windowsRepo.focusWindow(any()) }

    // Enabling quickfocus & notifications dynamically updates flags and triggers windows sync.
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "quickfocus", name = "Quick Focus", version = "2.2.0", status = "running"),
        HostExtensionInfo(id = "notifications", name = "Notifications", version = "2.2.0", status = "running"),
      ),
    )
    advanceUntilIdle()

    assertTrue(vm.uiState.value.quickFocusEnabled)
    assertTrue(vm.uiState.value.notificationsExtensionEnabled)
    coVerify(exactly = 1) { windowsRepo.getWindows() }
  }

  @Test
  fun extensionsStateCancelsInFlightWindowsSyncWhenQuickFocusDisabled() = runTest(testDispatcher) {
    windowsFlow.value = WindowsState(available = false, synced = false)
    var completed = false
    coEvery { windowsRepo.getWindows() } coAnswers {
      delay(300)
      completed = true
      MacroResult(success = false, error = "not allowlisted")
    }

    val vm = createViewModel()
    advanceTimeBy(50)

    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "quickfocus", name = "Quick Focus", version = "2.2.0", status = "disabled"),
      ),
    )
    advanceUntilIdle()

    assertFalse(vm.uiState.value.quickFocusEnabled)
    assertFalse(completed)
  }

  @Test
  fun dashboardUiStateExposesRemainingExtensionFlagsForLegacyAndSyncedHosts() {
    // Legacy unsynced host keeps all built-in extensions enabled.
    val legacyState = DashboardUiState(extensionsState = HostExtensionsState(synced = false))
    assertTrue(legacyState.displayEnabled)
    assertTrue(legacyState.powerEnabled)
    assertTrue(legacyState.batteryEnabled)
    assertTrue(legacyState.webEnabled)

    // Synced host with all extensions disabled (Core-only mode).
    val coreOnlyState = DashboardUiState(
      extensionsState = HostExtensionsState(
        synced = true,
        extensions = listOf(
          HostExtensionInfo(id = "display", name = "Display", version = "2.2.0", status = "disabled"),
          HostExtensionInfo(id = "power", name = "Power", version = "2.2.0", status = "disabled"),
          HostExtensionInfo(id = "battery", name = "Battery", version = "2.2.0", status = "disabled"),
          HostExtensionInfo(id = "web", name = "Web Links", version = "2.2.0", status = "disabled"),
        ),
      ),
    )
    assertFalse(coreOnlyState.displayEnabled)
    assertFalse(coreOnlyState.powerEnabled)
    assertFalse(coreOnlyState.batteryEnabled)
    assertFalse(coreOnlyState.webEnabled)

    // Synced host with a subset enabled (`display` + `web` running; `power` error; `battery` disabled).
    val subsetState = DashboardUiState(
      extensionsState = HostExtensionsState(
        synced = true,
        extensions = listOf(
          HostExtensionInfo(id = "display", name = "Display", version = "2.2.0", status = "running"),
          HostExtensionInfo(id = "power", name = "Power", version = "2.2.0", status = "error"),
          HostExtensionInfo(id = "battery", name = "Battery", version = "2.2.0", status = "disabled"),
          HostExtensionInfo(id = "web", name = "Web Links", version = "2.2.0", status = "running"),
        ),
      ),
    )
    assertTrue(subsetState.displayEnabled)
    assertFalse(subsetState.powerEnabled)
    assertFalse(subsetState.batteryEnabled)
    assertTrue(subsetState.webEnabled)
  }

  @Test
  fun extensionsStateSkipsBatteryDisplayPowerSyncWhenDisabledAndSyncsWhenEnabled() = runTest(testDispatcher) {
    batteryFlow.value = BatteryState(available = false, synced = false)
    displayFlow.value = DisplayState(available = false, synced = false)
    powerFlow.value = PowerState(available = false, synced = false)
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "display", name = "Display", version = "2.2.0", status = "disabled"),
        HostExtensionInfo(id = "power", name = "Power", version = "2.2.0", status = "disabled"),
        HostExtensionInfo(id = "battery", name = "Battery", version = "2.2.0", status = "disabled"),
        HostExtensionInfo(id = "web", name = "Web Links", version = "2.2.0", status = "disabled"),
      ),
    )

    val vm = createViewModel()
    advanceUntilIdle()

    assertFalse(vm.uiState.value.displayEnabled)
    assertFalse(vm.uiState.value.powerEnabled)
    assertFalse(vm.uiState.value.batteryEnabled)
    assertFalse(vm.uiState.value.webEnabled)
    coVerify(exactly = 0) { batteryRepo.getBattery() }
    coVerify(exactly = 0) { displayRepo.getDisplay() }
    coVerify(exactly = 0) { powerRepo.getPower() }

    // Transition battery, display, and power to running -> triggers initial sync for each unsynced state.
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "display", name = "Display", version = "2.2.0", status = "running"),
        HostExtensionInfo(id = "power", name = "Power", version = "2.2.0", status = "running"),
        HostExtensionInfo(id = "battery", name = "Battery", version = "2.2.0", status = "running"),
        HostExtensionInfo(id = "web", name = "Web Links", version = "2.2.0", status = "running"),
      ),
    )
    advanceUntilIdle()

    assertTrue(vm.uiState.value.displayEnabled)
    assertTrue(vm.uiState.value.powerEnabled)
    assertTrue(vm.uiState.value.batteryEnabled)
    assertTrue(vm.uiState.value.webEnabled)
    coVerify(exactly = 1) { batteryRepo.getBattery() }
    coVerify(exactly = 1) { displayRepo.getDisplay() }
    coVerify(exactly = 1) { powerRepo.getPower() }
  }

  @Test
  fun extensionsStateCancelsInFlightBatterySyncAndActionJobsWhenDisabled() = runTest(testDispatcher) {
    batteryFlow.value = BatteryState(available = true, synced = false)
    displayFlow.value = DisplayState(
      available = true,
      nightLight = NightLightState(supported = true, enabled = false, active = false),
      synced = true,
    )
    powerFlow.value = PowerState(
      available = true,
      profileAvailable = true,
      activeProfile = PowerProfile.BALANCED,
      availableProfiles = listOf(PowerProfile.POWER_SAVER, PowerProfile.BALANCED, PowerProfile.PERFORMANCE),
      fan = FanState(supported = true, controllable = true, setupRequired = false, mode = FanMode.AUTO),
      synced = true,
    )

    var batterySyncCompleted = false
    var nightLightCompleted = false
    var fanCompleted = false
    var powerProfileCompleted = false

    coEvery { batteryRepo.getBattery() } coAnswers {
      delay(300)
      batterySyncCompleted = true
      MacroResult(success = true)
    }
    coEvery { displayRepo.setNightLight(any(), any()) } coAnswers {
      delay(300)
      nightLightCompleted = true
      MacroResult(success = true)
    }
    coEvery { powerRepo.setFanMode(any()) } coAnswers {
      delay(300)
      fanCompleted = true
      MacroResult(success = true)
    }
    coEvery { powerRepo.setPowerProfile(any()) } coAnswers {
      delay(300)
      powerProfileCompleted = true
      MacroResult(success = true)
    }

    val vm = createViewModel()
    advanceTimeBy(50)

    vm.toggleNightLight()
    vm.toggleFanMode()
    vm.cyclePowerProfile()
    advanceTimeBy(50)

    assertTrue(vm.uiState.value.isTogglingNightLight)
    assertTrue(vm.uiState.value.isTogglingFan)
    assertTrue(vm.uiState.value.isCyclingPowerProfile)

    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "display", name = "Display", version = "2.2.0", status = "disabled"),
        HostExtensionInfo(id = "power", name = "Power", version = "2.2.0", status = "disabled"),
        HostExtensionInfo(id = "battery", name = "Battery", version = "2.2.0", status = "disabled"),
      ),
    )
    advanceUntilIdle()

    assertFalse(batterySyncCompleted)
    assertFalse(nightLightCompleted)
    assertFalse(fanCompleted)
    assertFalse(powerProfileCompleted)
    assertFalse(vm.uiState.value.isTogglingNightLight)
    assertFalse(vm.uiState.value.isTogglingFan)
    assertFalse(vm.uiState.value.isCyclingPowerProfile)
  }

  @Test
  fun portraitHeaderSlotsAdaptCountAccuratelyAcrossExtensionCombinations() {
    // Core-only mode (no Bento, no Quick Focus) -> 4 header items before pinned apps.
    val coreOnlySlots = visiblePortraitDashboardHeaderSlots(showSystemBento = false, quickFocusEnabled = false)
    assertEquals(
      listOf(
        PortraitDashboardHeaderSlot.VOLUME,
        PortraitDashboardHeaderSlot.MEDIA,
        PortraitDashboardHeaderSlot.QUICK_ACTIONS,
        PortraitDashboardHeaderSlot.PINNED_HEADER,
      ),
      coreOnlySlots,
    )
    assertNull(resolvePortraitPinnedReorderIndices(3, 4, coreOnlySlots.size, pinnedCount = 3))
    assertEquals(0 to 2, resolvePortraitPinnedReorderIndices(4, 6, coreOnlySlots.size, pinnedCount = 3))

    // Bento enabled, Quick Focus disabled -> 5 header items.
    val bentoOnlySlots = visiblePortraitDashboardHeaderSlots(showSystemBento = true, quickFocusEnabled = false)
    assertEquals(5, bentoOnlySlots.size)
    assertTrue(PortraitDashboardHeaderSlot.BENTO in bentoOnlySlots)
    assertFalse(PortraitDashboardHeaderSlot.QUICK_FOCUS in bentoOnlySlots)
    assertEquals(0 to 1, resolvePortraitPinnedReorderIndices(5, 6, bentoOnlySlots.size, pinnedCount = 2))

    // Quick Focus enabled, Bento disabled -> 5 header items.
    val quickFocusOnlySlots = visiblePortraitDashboardHeaderSlots(showSystemBento = false, quickFocusEnabled = true)
    assertEquals(5, quickFocusOnlySlots.size)
    assertFalse(PortraitDashboardHeaderSlot.BENTO in quickFocusOnlySlots)
    assertTrue(PortraitDashboardHeaderSlot.QUICK_FOCUS in quickFocusOnlySlots)

    // Both enabled -> 6 header items.
    val allSlots = visiblePortraitDashboardHeaderSlots(showSystemBento = true, quickFocusEnabled = true)
    assertEquals(6, allSlots.size)
  }

  @Test
  fun coldConnectDisabledExtensionErrorDoesNotPoisonSyncedAndReEnableResyncsFreshState() = runTest(testDispatcher) {
    // Cold connect before extensions_state arrives (synced = false) where host returns disabled error.
    extensionsFlow.value = HostExtensionsState(synced = false)
    batteryFlow.value = BatteryState(available = false, synced = false)
    windowsFlow.value = WindowsState(available = false, synced = false)

    var batteryCalls = 0
    var windowsCalls = 0
    coEvery { batteryRepo.getBattery() } coAnswers {
      batteryCalls++
      delay(100)
      if (batteryCalls == 1) {
        MacroResult(success = false, error = "battery extension is not installed")
      } else {
        batteryFlow.value = BatteryState(available = true, synced = true)
        MacroResult(success = true)
      }
    }
    coEvery { windowsRepo.getWindows() } coAnswers {
      windowsCalls++
      delay(100)
      if (windowsCalls == 1) {
        MacroResult(success = false, error = "quickfocus extension is not installed")
      } else {
        windowsFlow.value = WindowsState(available = true, synced = true)
        MacroResult(success = true)
      }
    }

    val vm = createViewModel()
    advanceTimeBy(50)

    // extensions_state arrives reporting battery & quickfocus disabled before RPCs finish.
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = emptyList(),
    )
    advanceUntilIdle()

    assertFalse(vm.uiState.value.batteryState.synced)
    assertFalse(vm.uiState.value.windowsState.synced)

    // Later runtime enable must trigger a fresh sync for both extensions.
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "battery", name = "Battery", version = "2.2.0", status = "running"),
        HostExtensionInfo(id = "quickfocus", name = "Quick Focus", version = "2.2.0", status = "running"),
      ),
    )
    advanceUntilIdle()

    assertEquals(2, batteryCalls)
    assertEquals(2, windowsCalls)
    assertTrue(vm.uiState.value.batteryState.available)
    assertTrue(vm.uiState.value.windowsState.available)
  }

  @Test
  fun disabledQuickFocusIgnoresWindowsEmissionsAndSkipsFocusedWindowIconRpc() = runTest(testDispatcher) {
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "quickfocus", name = "Quick Focus", version = "2.2.0", status = "disabled"),
      ),
    )

    val vm = createViewModel()
    advanceUntilIdle()

    windowsFlow.value = WindowsState(
      available = true,
      focusedWindowId = "w-1",
      windows = listOf(
        DesktopWindow(
          id = "w-1",
          title = "Editor",
          appName = "VS Code",
          desktopId = "code.desktop",
          iconId = "icon-focused-win",
          focused = true,
        ),
      ),
      synced = true,
    )
    advanceUntilIdle()

    assertFalse(vm.uiState.value.windowsState.synced)
    assertTrue(vm.uiState.value.windowsState.windows.isEmpty())
    coVerify(exactly = 0) { appsRepo.getAppIcon("icon-focused-win") }
  }

  @Test
  fun lockScreenConfirmationGatesMacroExecutionAndClearsAfterConfirm() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.requestLockScreen()
    assertTrue(vm.uiState.value.pendingLockScreenConfirm)
    coVerify(exactly = 0) { macroRepo.sendMacro(any(), eq(DashboardViewModel.LOCK_SCREEN_ACTION), any()) }

    vm.dismissLockScreenDialog()
    assertFalse(vm.uiState.value.pendingLockScreenConfirm)
    coVerify(exactly = 0) { macroRepo.sendMacro(any(), eq(DashboardViewModel.LOCK_SCREEN_ACTION), any()) }

    vm.requestLockScreen()
    assertTrue(vm.uiState.value.pendingLockScreenConfirm)
    vm.confirmLockScreen()
    advanceUntilIdle()

    coVerify(exactly = 1) {
      macroRepo.sendMacro(
        macroId = "t1",
        action = DashboardViewModel.LOCK_SCREEN_ACTION,
        params = null,
      )
    }
    assertFalse(vm.uiState.value.pendingLockScreenConfirm)
    assertFalse(vm.uiState.value.isLockScreenExecuting)
  }

  @Test
  fun dynamicExtensionTilePinExecuteConfirmLiveVarsAndAutoHideWithoutRoomDeletion() = runTest(testDispatcher) {
    val pomoAction = HostExtensionTileAction(
      action = "pomo_start",
      label = "Start Focus",
      description = "Start a Pomodoro timer",
      icon = "timer",
      kind = HostExtensionTileAction.KIND_TOGGLE,
      stateVar = "running",
      badgeVar = "remaining",
      accent = "emerald",
      confirm = true,
      confirmTitle = "Start Pomodoro?",
      confirmBody = "Begin 25m focus session",
      paramsSchema = listOf(
        HostExtensionParamField(
          key = "minutes",
          label = "Minutes",
          type = HostExtensionParamField.TYPE_INT,
          required = true,
          min = 1,
          max = 120,
        ),
      ),
    )
    val pomoExt = HostExtensionInfo(
      id = "pomodoro",
      name = "Pomodoro",
      version = "1.0.0",
      status = HostExtensionInfo.STATUS_RUNNING,
      iconId = "ext-0123456789abcdef",
      tileActions = listOf(pomoAction),
    )
    val pinnedExtTile = MacroTile(
      id = "ext:pomodoro:pomo_start:1234abcd",
      title = "Focus 25m",
      subtitle = "Start a Pomodoro timer",
      action = "pomo_start",
      iconKey = "timer",
      position = 2,
      enabled = true,
      iconId = "ext-0123456789abcdef",
      extensionId = "pomodoro",
      paramsJson = """{"minutes":25,"sound":true}""",
      stateVar = "running",
      badgeVar = "remaining",
      accentKey = "emerald",
      requireConfirm = true,
      confirmTitle = "Start Pomodoro?",
      confirmBody = "Begin 25m focus session",
    )
    val extIconBytes = byteArrayOf(1, 2, 3, 4)

    extensionsFlow.value = HostExtensionsState(synced = true, extensions = listOf(pomoExt))
    tilesFlow.value = listOf(
      MacroTile("macro-lock-screen", "Lock Screen", "Instant lock", "lock_screen", "lock", 0, true),
      pinnedExtTile,
    )
    coEvery { macroRepo.getExtensionIcon("ext-0123456789abcdef") } returns extIconBytes
    coEvery {
      macroRepo.pinExtensionTile(any(), any(), any(), any(), any())
    } returns pinnedExtTile
    coEvery { macroRepo.sendMacro(any(), any(), any()) } returns MacroResult(success = true)

    val vm = createViewModel()
    advanceUntilIdle()

    // Custom ext- icon fetched via ext_get_icon and visible in deck.
    coVerify(exactly = 1) { macroRepo.getExtensionIcon("ext-0123456789abcdef") }
    assertTrue(vm.uiState.value.hasAvailableExtensionTileActions)
    assertEquals(listOf(pinnedExtTile.id), vm.uiState.value.pinnedDeckTiles.map { it.id })

    // Pinning an extension tile delegates to MacroRepository with paramsJson.
    vm.pinExtensionTile(
      extension = pomoExt,
      action = pomoAction,
      customTitle = "Focus 25m",
      paramsJson = """{"minutes":25}""",
    )
    advanceUntilIdle()
    coVerify(exactly = 1) {
      macroRepo.pinExtensionTile(
        extensionId = "pomodoro",
        action = pomoAction,
        title = "Focus 25m",
        paramsJson = """{"minutes":25}""",
        iconId = "ext-0123456789abcdef",
      )
    }

    // Live extension variables update active state and badge text dynamically.
    extensionVarsFlow.value = mapOf("pomodoro" to mapOf("running" to "true", "remaining" to "24:15"))
    advanceUntilIdle()
    assertTrue(vm.uiState.value.isExtensionTileActive(pinnedExtTile))
    assertEquals("24:15", vm.uiState.value.extensionTileBadge(pinnedExtTile))

    // Confirm-gated tile does NOT dispatch immediately on tap.
    vm.onDeckTileClick(pinnedExtTile)
    advanceUntilIdle()
    assertEquals(pinnedExtTile, vm.uiState.value.pendingConfirmExtensionTile)
    coVerify(exactly = 0) { macroRepo.sendMacro(eq(pinnedExtTile.id), any(), any()) }

    // Dismissing clears pending confirm without sending.
    vm.dismissExtensionTileConfirmDialog()
    assertNull(vm.uiState.value.pendingConfirmExtensionTile)

    // Confirming parses paramsJson into typed JsonObject and executes macro.
    vm.onDeckTileClick(pinnedExtTile)
    vm.confirmExtensionTileExecution()
    advanceUntilIdle()
    val expectedParams = JsonObject(
      mapOf(
        "minutes" to JsonPrimitive(25),
        "sound" to JsonPrimitive(true),
      ),
    )
    coVerify(exactly = 1) {
      macroRepo.sendMacro(
        macroId = pinnedExtTile.id,
        action = "pomo_start",
        params = expectedParams,
      )
    }
    assertNull(vm.uiState.value.pendingConfirmExtensionTile)

    // Disabling the extension auto-hides the tile WITHOUT deleting it from Room.
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(pomoExt.copy(status = HostExtensionInfo.STATUS_DISABLED)),
    )
    advanceUntilIdle()
    assertTrue(vm.uiState.value.pinnedDeckTiles.isEmpty())
    coVerify(exactly = 0) { macroRepo.unpinTileById(any()) }

    // Re-enabling restores the tile immediately in place.
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(pomoExt.copy(status = HostExtensionInfo.STATUS_RUNNING)),
    )
    advanceUntilIdle()
    assertEquals(listOf(pinnedExtTile.id), vm.uiState.value.pinnedDeckTiles.map { it.id })
  }

  @Test
  fun dynamicParamFormValidationAndSerializationHandlesAllFieldTypes() {
    val schema = listOf(
      HostExtensionParamField(
        key = "scene",
        label = "Scene",
        type = HostExtensionParamField.TYPE_STRING,
        required = true,
        maxLength = 16,
      ),
      HostExtensionParamField(
        key = "delay",
        label = "Delay",
        type = HostExtensionParamField.TYPE_INT,
        required = true,
        defaultValue = "5",
        min = 1,
        max = 60,
      ),
      HostExtensionParamField(
        key = "muted",
        label = "Muted",
        type = HostExtensionParamField.TYPE_BOOL,
        defaultValue = "true",
      ),
      HostExtensionParamField(
        key = "quality",
        label = "Quality",
        type = HostExtensionParamField.TYPE_ENUM,
        required = true,
        options = listOf("720p", "1080p"),
      ),
    )

    val defaults = parseInitialExtensionParams(schema)
    assertEquals("", defaults["scene"])
    assertEquals("5", defaults["delay"])
    assertEquals("true", defaults["muted"])
    assertEquals("720p", defaults["quality"])

    // Missing required string & out-of-range int fail validation.
    val invalidErrors = validateExtensionParams(
      schema,
      mapOf("scene" to "   ", "delay" to "999", "muted" to "false", "quality" to "4k"),
    )
    assertTrue("scene" in invalidErrors)
    assertTrue("delay" in invalidErrors)
    assertTrue("quality" in invalidErrors)

    val validValues = mapOf("scene" to "Gaming", "delay" to "10", "muted" to "false", "quality" to "1080p")
    assertTrue(validateExtensionParams(schema, validValues).isEmpty())

    val serialized = buildExtensionParamsJson(schema, validValues)
    val parsedBack = parseInitialExtensionParams(schema, serialized)
    assertEquals("Gaming", parsedBack["scene"])
    assertEquals("10", parsedBack["delay"])
    assertEquals("false", parsedBack["muted"])
    assertEquals("1080p", parsedBack["quality"])
  }
}
