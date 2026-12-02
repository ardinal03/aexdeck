package com.ubuntucontrolpanel.feature.control

import com.ubuntucontrolpanel.core.database.KeystoreStorage
import com.ubuntucontrolpanel.core.database.UserPreferencesRepository
import com.ubuntucontrolpanel.core.database.UserSettings
import com.ubuntucontrolpanel.core.model.ApiResponse
import com.ubuntucontrolpanel.core.model.AudioStatusDto
import com.ubuntucontrolpanel.core.model.MacroDto
import com.ubuntucontrolpanel.core.model.MacroExecuteResponse
import com.ubuntucontrolpanel.core.network.UcpApiService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class ControlViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val apiService: UcpApiService = mockk(relaxed = true)
    private val userPreferencesRepository: UserPreferencesRepository = mockk(relaxed = true)
    private val keystoreStorage: KeystoreStorage = mockk(relaxed = true)

    private lateinit var viewModel: ControlViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { userPreferencesRepository.userSettingsFlow } returns flowOf(
            UserSettings(hostIp = "192.168.1.10", port = 8080, isPaired = true, clientId = "client_1", tlsFingerprint = "fp")
        )
        every { keystoreStorage.getAuthToken() } returns "tok_123"
        viewModel = ControlViewModel(apiService, userPreferencesRepository, keystoreStorage)
        testDispatcher.scheduler.advanceUntilIdle()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `fetchAudioStatus updates volume state`() = runTest {
        val audioStatus = AudioStatusDto(volumePercent = 75, isMuted = false, activeSink = "speaker")
        coEvery { apiService.getAudioStatus() } returns Response.success(
            ApiResponse(success = true, data = audioStatus, error = null)
        )

        viewModel.fetchAudioStatus()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(75, state.volumePercent)
        assertFalse(state.isMuted)
    }

    @Test
    fun `executeMacro success updates status message`() = runTest {
        val resp = MacroExecuteResponse(macroId = "chrome", executed = true, pid = 1234)
        coEvery { apiService.executeMacro("chrome") } returns Response.success(
            ApiResponse(success = true, data = resp, error = null)
        )

        viewModel.executeMacro("chrome")
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isError)
        assertTrue(state.statusMessage!!.contains("chrome"))
        assertTrue(state.statusMessage!!.contains("1234"))
    }
}
