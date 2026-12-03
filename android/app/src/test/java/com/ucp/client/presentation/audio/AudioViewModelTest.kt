package com.ucp.client.presentation.audio

import com.ucp.client.domain.model.AudioAppStream
import com.ucp.client.domain.model.AudioSink
import com.ucp.client.domain.model.AudioSource
import com.ucp.client.domain.model.AudioState
import com.ucp.client.domain.model.MacroResult
import com.ucp.client.domain.repository.AudioRepository
import com.ucp.client.domain.usecase.GetAudioStateUseCase
import com.ucp.client.domain.usecase.MoveAppSinkUseCase
import com.ucp.client.domain.usecase.RefreshAudioStateUseCase
import com.ucp.client.domain.usecase.SetAppMuteUseCase
import com.ucp.client.domain.usecase.SetAppVolumeUseCase
import com.ucp.client.domain.usecase.SetDefaultSinkUseCase
import com.ucp.client.domain.usecase.SetDefaultSourceUseCase
import com.ucp.client.domain.usecase.SetMicVolumeUseCase
import com.ucp.client.domain.usecase.ToggleMicMuteUseCase
import com.ucp.client.presentation.common.BannerSeverity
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
  private lateinit var audioRepo: AudioRepository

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
    audioRepo = mockk(relaxed = true)
    every { audioRepo.audioState } returns audioFlow
    coEvery { audioRepo.getAudio() } returns MacroResult(success = true)
    coEvery { audioRepo.refreshAudio() } returns MacroResult(success = true)
    coEvery { audioRepo.setDefaultSink(any(), any()) } returns MacroResult(success = true)
    coEvery { audioRepo.setDefaultSource(any(), any()) } returns MacroResult(success = true)
    coEvery { audioRepo.setMicVolume(any()) } returns MacroResult(success = true)
    coEvery { audioRepo.toggleMicMute() } returns MacroResult(success = true)
    coEvery { audioRepo.setAppVolume(any(), any()) } returns MacroResult(success = true)
    coEvery { audioRepo.setAppMute(any(), any()) } returns MacroResult(success = true)
    coEvery { audioRepo.moveAppSink(any(), any()) } returns MacroResult(success = true)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): AudioViewModel = AudioViewModel(
    audioRepository = audioRepo,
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
}
