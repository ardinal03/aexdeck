package com.ubuntucontrolpanel.feature.media

import com.ubuntucontrolpanel.core.model.*
import com.ubuntucontrolpanel.core.network.UcpApiService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class MediaViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val apiService: UcpApiService = mockk(relaxed = true)
    private lateinit var viewModel: MediaViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        coEvery { apiService.getAudioStatus() } returns Response.success(
            ApiResponse(success = true, data = AudioStatusDto(volumePercent = 60, isMuted = false, activeSink = "default"))
        )
        coEvery { apiService.getMediaStatus() } returns Response.success(
            ApiResponse(success = true, data = MediaStatusDto(playerName = "Spotify", playbackStatus = "Playing", track = TrackDto(title = "Song", artist = "Artist", album = "Album")))
        )
        viewModel = MediaViewModel(apiService)
        testDispatcher.scheduler.advanceUntilIdle()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial state loads audio and media status`() {
        val state = viewModel.uiState.value
        assertEquals(60, state.audioStatus?.volumePercent)
        assertEquals("Spotify", state.mediaStatus?.playerName)
    }

    @Test
    fun `setVolume clamps volume value between 0 and 100`() = runTest {
        coEvery { apiService.setVolume(SetVolumeRequest(100)) } returns Response.success(
            ApiResponse(success = true, data = AudioStatusDto(volumePercent = 100, isMuted = false, activeSink = "default"))
        )

        viewModel.setVolume(150)
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(100, state.audioStatus?.volumePercent)
    }

    @Test
    fun `toggleMute sends toggled mute request`() = runTest {
        coEvery { apiService.setMute(SetMuteRequest(true)) } returns Response.success(
            ApiResponse(success = true, data = AudioStatusDto(volumePercent = 60, isMuted = true, activeSink = "default"))
        )

        viewModel.toggleMute()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.audioStatus?.isMuted == true)
    }

    @Test
    fun `controlMedia updates playback status`() = runTest {
        coEvery { apiService.controlMedia("play-pause") } returns Response.success(
            ApiResponse(success = true, data = MediaStatusDto(playerName = "Spotify", playbackStatus = "Paused", track = TrackDto(title = "Song", artist = "Artist", album = "Album")))
        )

        viewModel.controlMedia("play-pause")
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("Paused", state.mediaStatus?.playbackStatus)
    }

    @Test
    fun `setVolume updates UI state optimistically before network call completes`() = runTest {
        coEvery { apiService.setVolume(SetVolumeRequest(75)) } returns Response.success(
            ApiResponse(success = true, data = AudioStatusDto(volumePercent = 75, isMuted = false, activeSink = "default"))
        )

        viewModel.setVolume(75)

        assertEquals(75, viewModel.uiState.value.audioStatus?.volumePercent)
    }

    @Test
    fun `setVolume debounces network calls during rapid slider changes`() = runTest {
        coEvery { apiService.setVolume(any()) } returns Response.success(
            ApiResponse(success = true, data = AudioStatusDto(volumePercent = 80, isMuted = false, activeSink = "default"))
        )

        viewModel.setVolume(70, debounce = true)
        viewModel.setVolume(75, debounce = true)
        viewModel.setVolume(80, debounce = true)

        assertEquals(80, viewModel.uiState.value.audioStatus?.volumePercent)

        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 1) { apiService.setVolume(SetVolumeRequest(80)) }
        coVerify(exactly = 0) { apiService.setVolume(SetVolumeRequest(70)) }
        coVerify(exactly = 0) { apiService.setVolume(SetVolumeRequest(75)) }
    }

    @Test
    fun `onVolumeChangeFinished dispatches immediate network request without delay`() = runTest {
        coEvery { apiService.setVolume(SetVolumeRequest(85)) } returns Response.success(
            ApiResponse(success = true, data = AudioStatusDto(volumePercent = 85, isMuted = false, activeSink = "default"))
        )

        viewModel.setVolume(85, debounce = true)
        viewModel.onVolumeChangeFinished()

        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 1) { apiService.setVolume(SetVolumeRequest(85)) }
    }

    @Test
    fun `adjustVolume updates volume and dispatches immediately`() = runTest {
        coEvery { apiService.setVolume(SetVolumeRequest(65)) } returns Response.success(
            ApiResponse(success = true, data = AudioStatusDto(volumePercent = 65, isMuted = false, activeSink = "default"))
        )

        viewModel.adjustVolume(5)

        assertEquals(65, viewModel.uiState.value.audioStatus?.volumePercent)

        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 1) { apiService.setVolume(SetVolumeRequest(65)) }
    }
}
