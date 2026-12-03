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
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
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
    advanceUntilIdle()
    coVerify(exactly = 1) { audioRepo.setDefaultSink("buds_sink", true) }
    assertEquals("Output switched to Galaxy Buds3 FE", vm.uiState.value.statusMessage)

    vm.moveAppToSink(chromeStream, budsSink)
    advanceUntilIdle()
    coVerify(exactly = 1) { audioRepo.moveAppSink(100, "buds_sink") }
    assertEquals("Routed Google Chrome to Galaxy Buds3 FE", vm.uiState.value.statusMessage)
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
}
