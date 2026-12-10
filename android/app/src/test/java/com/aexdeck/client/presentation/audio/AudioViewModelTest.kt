package com.aexdeck.client.presentation.audio

import com.aexdeck.client.domain.model.AudioAppStream
import com.aexdeck.client.domain.model.AudioSink
import com.aexdeck.client.domain.model.AudioSource
import com.aexdeck.client.domain.model.AudioState
import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.model.VolumeState
import com.aexdeck.client.domain.repository.AudioRepository
import com.aexdeck.client.domain.repository.MacroRepository
import com.aexdeck.client.domain.usecase.GetAudioStateUseCase
import com.aexdeck.client.domain.usecase.MoveAppSinkUseCase
import com.aexdeck.client.domain.usecase.RefreshAudioStateUseCase
import com.aexdeck.client.domain.usecase.SetAppMuteUseCase
import com.aexdeck.client.domain.usecase.SetAppVolumeUseCase
import com.aexdeck.client.domain.usecase.SetDefaultSinkUseCase
import com.aexdeck.client.domain.usecase.SetDefaultSourceUseCase
import com.aexdeck.client.domain.usecase.SetMicVolumeUseCase
import com.aexdeck.client.domain.usecase.ToggleMicMuteUseCase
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
class AudioViewModelTest {

  private val testDispatcher = StandardTestDispatcher()

  private val usbSink = AudioSink(1, "usb_sink", "USB Audio", "usb", 65, false, true, "RUNNING")
  private val budsSink = AudioSink(2, "buds_sink", "Galaxy Buds3 FE", "bluetooth", 80, false, false, "SUSPENDED")
  private val budsMic = AudioSource(11, "bluez_mic", "Galaxy Buds3 FE", "bluetooth", 80, false, true)
  private val laptopMic = AudioSource(12, "laptop_mic", "Laptop Mic", "mic", 75, false, false)
  private val chromeStream = AudioAppStream(100, "Google Chrome", "YouTube", "chrome", 1, "usb_sink", 70, false)

  private lateinit var audioFlow: MutableStateFlow<AudioState>
  private lateinit var volumeFlow: MutableStateFlow<VolumeState>
  private lateinit var audioRepo: AudioRepository
  private lateinit var macroRepo: MacroRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    audioFlow = MutableStateFlow(
      AudioState(
        available = true,
        defaultSinkName = usbSink.name,
        defaultSourceName = budsMic.name,
        micVolume = 80,
        micMuted = false,
        micAvailable = true,
        micInUse = true,
        micActiveApps = listOf("Google Chrome"),
        sinks = listOf(usbSink, budsSink),
        sources = listOf(budsMic, laptopMic),
        appStreams = listOf(chromeStream),
        synced = true,
      ),
    )
    volumeFlow = MutableStateFlow(
      VolumeState(
        volume = 65,
        muted = false,
        available = true,
        sinkName = "USB Audio",
        lastNonZeroVolume = 65,
        synced = true,
      ),
    )
    audioRepo = mockk(relaxed = true)
    macroRepo = mockk(relaxed = true)
    every { audioRepo.audioState } returns audioFlow
    every { macroRepo.volumeState } returns volumeFlow
    coEvery { audioRepo.getAudio() } returns MacroResult(success = true)
    coEvery { audioRepo.refreshAudio() } returns MacroResult(success = true)
    coEvery { audioRepo.setDefaultSink(any(), any()) } returns MacroResult(success = true)
    coEvery { audioRepo.setDefaultSource(any(), any()) } returns MacroResult(success = true)
    coEvery { audioRepo.setMicVolume(any()) } returns MacroResult(success = true)
    coEvery { audioRepo.toggleMicMute() } returns MacroResult(success = true)
    coEvery { audioRepo.setAppVolume(any(), any()) } returns MacroResult(success = true)
    coEvery { audioRepo.setAppMute(any(), any()) } returns MacroResult(success = true)
    coEvery { audioRepo.moveAppSink(any(), any()) } returns MacroResult(success = true)
    coEvery { macroRepo.refreshVolume() } returns MacroResult(success = true)
    coEvery { macroRepo.setVolume(any()) } returns MacroResult(success = true)
    coEvery { macroRepo.toggleMute() } returns MacroResult(success = true)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): AudioViewModel = AudioViewModel(
    audioRepository = audioRepo,
    macroRepository = macroRepo,
    getAudioStateUseCase = GetAudioStateUseCase(audioRepo),
    refreshAudioStateUseCase = RefreshAudioStateUseCase(audioRepo),
    setDefaultSinkUseCase = SetDefaultSinkUseCase(audioRepo),
    setDefaultSourceUseCase = SetDefaultSourceUseCase(audioRepo),
    setMicVolumeUseCase = SetMicVolumeUseCase(audioRepo),
    toggleMicMuteUseCase = ToggleMicMuteUseCase(audioRepo),
    setAppVolumeUseCase = SetAppVolumeUseCase(audioRepo),
    setAppMuteUseCase = SetAppMuteUseCase(audioRepo),
    moveAppSinkUseCase = MoveAppSinkUseCase(audioRepo),
  )

  @Test
  fun outputSwitchMovesStreamsAndPerAppRoutingWorks() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.selectOutputSink(budsSink)
    runCurrent()
    coVerify(exactly = 1) { audioRepo.setDefaultSink("buds_sink", true) }
    assertEquals("Output switched to Galaxy Buds3 FE", vm.uiState.value.statusMessage)
    assertEquals(BannerSeverity.SUCCESS, vm.uiState.value.banner?.severity)

    advanceTimeBy(3_000L)
    runCurrent()
    assertNull(vm.uiState.value.banner)
    assertEquals("", vm.uiState.value.statusMessage)

    vm.moveAppToSink(chromeStream, budsSink)
    runCurrent()
    coVerify(exactly = 1) { audioRepo.moveAppSink(100, "buds_sink") }
    assertEquals("Routed Google Chrome to Galaxy Buds3 FE", vm.uiState.value.statusMessage)
    assertEquals(BannerSeverity.SUCCESS, vm.uiState.value.banner?.severity)

    advanceTimeBy(3_000L)
    runCurrent()
    assertNull(vm.uiState.value.banner)
    assertEquals("", vm.uiState.value.statusMessage)
  }

  @Test
  fun outputVolumeDragCoalescesResistsEchoAndSwitchClearsLastSent() = runTest(testDispatcher) {
    val dispatched = mutableListOf<Int>()
    coEvery { macroRepo.setVolume(any()) } coAnswers {
      val vol = firstArg<Int>()
      dispatched += vol
      volumeFlow.value = volumeFlow.value.copy(volume = vol, muted = vol == 0)
      MacroResult(success = true)
    }

    val vm = createViewModel()
    advanceUntilIdle()

    // Leading-edge drag to 0 auto-mutes optimistically and locks against stale echoes.
    vm.onOutputVolumeChange(0)
    assertEquals(0, vm.uiState.value.effectiveOutputVolume)
    assertTrue(vm.uiState.value.isOutputMuted)

    advanceTimeBy(15)
    assertEquals(listOf(0), dispatched)

    // Rapid intermediate drags inside 60ms throttle coalesce cleanly to final release value.
    vm.onOutputVolumeChange(30)
    vm.onOutputVolumeChange(55)
    vm.onOutputVolumeChange(72)
    assertEquals(72, vm.uiState.value.effectiveOutputVolume)
    assertFalse(vm.uiState.value.isOutputMuted)

    // Stale remote volume echo while dragging must not snap slider back.
    volumeFlow.value = volumeFlow.value.copy(volume = 95, muted = false)
    advanceTimeBy(10)
    assertEquals(72, vm.uiState.value.effectiveOutputVolume)

    vm.onOutputVolumeChangeFinished(72)
    advanceTimeBy(20)
    assertEquals(listOf(0, 72), dispatched)

    // Stale remote echo during settle window must not override local target.
    volumeFlow.value = volumeFlow.value.copy(volume = 92, muted = false)
    advanceTimeBy(100)
    assertEquals(72, vm.uiState.value.effectiveOutputVolume)

    // After settle unlocks, remote updates apply normally.
    advanceUntilIdle()
    volumeFlow.value = volumeFlow.value.copy(volume = 48, muted = false)
    advanceUntilIdle()
    assertEquals(48, vm.uiState.value.effectiveOutputVolume)

    // Switching output sink clears cached lastSentOutputVolume so setting the same % dispatches again.
    vm.onOutputVolumeChangeFinished(72)
    advanceUntilIdle()
    assertEquals(listOf(0, 72, 72), dispatched)

    vm.selectOutputSink(budsSink)
    advanceUntilIdle()

    vm.onOutputVolumeChangeFinished(72)
    advanceUntilIdle()
    assertEquals(listOf(0, 72, 72, 72), dispatched)

    vm.toggleOutputMute()
    advanceUntilIdle()
    coVerify(exactly = 1) { macroRepo.toggleMute() }
  }

  @Test
  fun micControlsAndAppMixerDispatchCorrectly() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.toggleMicMute()
    advanceUntilIdle()
    coVerify(exactly = 1) { audioRepo.toggleMicMute() }

    vm.onMicVolumeChangeFinished(45)
    advanceUntilIdle()
    coVerify(exactly = 1) { audioRepo.setMicVolume(45) }

    vm.selectInputSource(laptopMic)
    advanceUntilIdle()
    coVerify(exactly = 1) { audioRepo.setDefaultSource("laptop_mic", true) }

    vm.onAppVolumeChangeFinished(chromeStream, 55)
    advanceUntilIdle()
    coVerify(exactly = 1) { audioRepo.setAppVolume(100, 55) }

    vm.toggleAppMute(chromeStream)
    advanceUntilIdle()
    coVerify(exactly = 1) { audioRepo.setAppMute(100, true) }
  }

  @Test
  fun micDragOptimisticallyUpdatesCoalescesAndResistsStaleRemoteEcho() = runTest(testDispatcher) {
    val dispatched = mutableListOf<Int>()
    coEvery { audioRepo.setMicVolume(any()) } coAnswers {
      val vol = firstArg<Int>()
      dispatched += vol
      audioFlow.value = audioFlow.value.copy(micVolume = vol, micMuted = vol == 0)
      MacroResult(success = true)
    }

    val vm = createViewModel()
    advanceUntilIdle()

    // Leading-edge drag to 0 auto-mutes optimistically and locks against stale remote echoes.
    vm.onMicVolumeChange(0)
    assertEquals(0, vm.uiState.value.audioState.micVolume)
    assertTrue(vm.uiState.value.audioState.micMuted)

    advanceTimeBy(15)
    assertEquals(listOf(0), dispatched)

    // Rapid intermediate drag values inside 60ms throttle coalesce to final value on release.
    vm.onMicVolumeChange(25)
    vm.onMicVolumeChange(40)
    vm.onMicVolumeChange(65)
    assertEquals(65, vm.uiState.value.audioState.micVolume)
    assertFalse(vm.uiState.value.audioState.micMuted)

    // Stale remote echo during active drag must not snap slider back.
    audioFlow.value = audioFlow.value.copy(micVolume = 90, micMuted = false)
    advanceTimeBy(10)
    assertEquals(65, vm.uiState.value.audioState.micVolume)

    vm.onMicVolumeChangeFinished(65)
    advanceTimeBy(20)
    assertEquals(listOf(0, 65), dispatched)

    // Stale remote echo during settle grace window must not snap slider back.
    audioFlow.value = audioFlow.value.copy(micVolume = 88, micMuted = false)
    advanceTimeBy(100)
    assertEquals(65, vm.uiState.value.audioState.micVolume)

    // After settle unlocks, remote updates apply normally.
    advanceUntilIdle()
    audioFlow.value = audioFlow.value.copy(micVolume = 50, micMuted = false)
    advanceUntilIdle()
    assertEquals(50, vm.uiState.value.audioState.micVolume)
  }

  @Test
  fun appStreamFailureReconcilesUiAndAllowsRetryAndPrunesDisappearedStream() = runTest(testDispatcher) {
    var failFirst = true
    coEvery { audioRepo.setAppVolume(100, 30) } coAnswers {
      if (failFirst) {
        failFirst = false
        MacroResult(success = false, error = "pactl busy")
      } else {
        audioFlow.value = audioFlow.value.copy(
          appStreams = audioFlow.value.appStreams.map { s ->
            if (s.id == 100) s.copy(volume = 30, muted = false) else s
          },
        )
        MacroResult(success = true)
      }
    }

    val vm = createViewModel()
    advanceUntilIdle()

    // Failed app volume RPC reconciles UI back to remote (70) and clears lastSent so retry works.
    vm.onAppVolumeChange(chromeStream, 30)
    assertEquals(30, vm.uiState.value.audioState.appStreams.first().volume)
    vm.onAppVolumeChangeFinished(chromeStream, 30)
    runCurrent()

    assertEquals(70, vm.uiState.value.audioState.appStreams.first().volume)
    assertEquals("pactl busy", vm.uiState.value.statusMessage)
    assertEquals(BannerSeverity.ERROR, vm.uiState.value.banner?.severity)
    coVerify(exactly = 1) { audioRepo.setAppVolume(100, 30) }

    // Error banner stays visible at 3000ms and auto-dismisses at 5000ms.
    advanceTimeBy(3_000L)
    runCurrent()
    assertEquals("pactl busy", vm.uiState.value.banner?.message)

    advanceTimeBy(2_000L)
    runCurrent()
    assertNull(vm.uiState.value.banner)
    assertEquals("", vm.uiState.value.statusMessage)

    // Retrying the exact same value 30 must dispatch again and succeed.
    vm.onAppVolumeChangeFinished(chromeStream, 30)
    advanceUntilIdle()
    coVerify(exactly = 2) { audioRepo.setAppVolume(100, 30) }
    assertEquals(30, vm.uiState.value.audioState.appStreams.first().volume)

    // When stream 100 disappears and later reappears with same ID, pruned cache allows setting 30 again.
    audioFlow.value = audioFlow.value.copy(appStreams = emptyList())
    advanceUntilIdle()
    audioFlow.value = audioFlow.value.copy(appStreams = listOf(chromeStream.copy(volume = 80)))
    advanceUntilIdle()

    vm.onAppVolumeChangeFinished(chromeStream, 30)
    advanceUntilIdle()
    coVerify(exactly = 3) { audioRepo.setAppVolume(100, 30) }
  }

  @Test
  fun micSourceSwitchClearsLastSentMicVolume() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.onMicVolumeChangeFinished(55)
    advanceUntilIdle()
    coVerify(exactly = 1) { audioRepo.setMicVolume(55) }

    // Switching microphone source must clear cached lastSentMicVolume.
    vm.selectInputSource(laptopMic)
    advanceUntilIdle()

    vm.onMicVolumeChangeFinished(55)
    advanceUntilIdle()
    coVerify(exactly = 2) { audioRepo.setMicVolume(55) }
  }

  @Test
  fun settleWindowExpiryPreservesTargetsWhenRemoteSnapshotIsStillStale() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    // Drag mic (80 -> 45) and app stream (70 -> 35) without remote echo yet.
    vm.onMicVolumeChange(45)
    vm.onMicVolumeChangeFinished(45)
    vm.onAppVolumeChange(chromeStream, 35)
    vm.onAppVolumeChangeFinished(chromeStream, 35)
    advanceUntilIdle()

    // After 260ms settle window expires while remote still reports old values, UI stays at committed targets.
    assertEquals(45, vm.uiState.value.audioState.micVolume)
    assertEquals(35, vm.uiState.value.audioState.appStreams.first { it.id == 100 }.volume)

    // Later external remote update applies normally.
    audioFlow.value = audioFlow.value.copy(
      micVolume = 60,
      appStreams = listOf(chromeStream.copy(volume = 50)),
    )
    advanceUntilIdle()
    assertEquals(60, vm.uiState.value.audioState.micVolume)
    assertEquals(50, vm.uiState.value.audioState.appStreams.first { it.id == 100 }.volume)
  }

  @Test
  fun doubleTapMuteAndMoveAppAreDeduplicatedAndZeroVolumeStreamUnmutes() = runTest(testDispatcher) {
    coEvery { macroRepo.toggleMute() } coAnswers {
      delay(100)
      MacroResult(success = true)
    }
    coEvery { audioRepo.toggleMicMute() } coAnswers {
      delay(100)
      MacroResult(success = true)
    }
    coEvery { audioRepo.setAppMute(100, false) } coAnswers {
      delay(100)
      MacroResult(success = true)
    }
    coEvery { audioRepo.moveAppSink(100, "buds_sink") } coAnswers {
      delay(100)
      MacroResult(success = true)
    }

    val vm = createViewModel()
    advanceUntilIdle()

    // Double-tap output mute and mic mute while in-flight must each dispatch once.
    vm.toggleOutputMute()
    vm.toggleOutputMute()
    vm.toggleMicMute()
    vm.toggleMicMute()

    // Stream at 0% (even with muted=false) is effectively muted -> toggleAppMute sends muted=false.
    val zeroStream = chromeStream.copy(volume = 0, muted = false)
    vm.toggleAppMute(zeroStream)
    vm.toggleAppMute(zeroStream)

    // moveAppToSink tracks movingStreamIds and deduplicates concurrent taps.
    vm.moveAppToSink(chromeStream, budsSink)
    assertTrue(100 in vm.uiState.value.movingStreamIds)
    vm.moveAppToSink(chromeStream, budsSink)

    advanceUntilIdle()

    assertFalse(100 in vm.uiState.value.movingStreamIds)
    coVerify(exactly = 1) { macroRepo.toggleMute() }
    coVerify(exactly = 1) { audioRepo.toggleMicMute() }
    coVerify(exactly = 1) { audioRepo.setAppMute(100, false) }
    coVerify(exactly = 1) { audioRepo.moveAppSink(100, "buds_sink") }
  }

  @Test
  fun refreshShowsErrorBannerWhenVolumeRefreshFails() = runTest(testDispatcher) {
    coEvery { macroRepo.refreshVolume() } returns MacroResult(success = false, error = "volume rpc failed")

    val vm = createViewModel()
    advanceUntilIdle()

    vm.refresh()
    runCurrent()

    assertEquals(BannerSeverity.ERROR, vm.uiState.value.banner?.severity)
    assertEquals("volume rpc failed", vm.uiState.value.banner?.message)
  }
}
