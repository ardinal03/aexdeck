package com.ubuntucontrolpanel.feature.settings

import com.ubuntucontrolpanel.core.database.KeystoreStorage
import com.ubuntucontrolpanel.core.database.UserPreferencesRepository
import com.ubuntucontrolpanel.core.database.UserSettings
import com.ubuntucontrolpanel.core.model.ApiResponse
import com.ubuntucontrolpanel.core.model.PairResponse
import com.ubuntucontrolpanel.core.network.NsdDiscoveryManager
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
class PairingViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val apiService: UcpApiService = mockk(relaxed = true)
    private val userPreferencesRepository: UserPreferencesRepository = mockk(relaxed = true)
    private val keystoreStorage: KeystoreStorage = mockk(relaxed = true)
    private val nsdDiscoveryManager: NsdDiscoveryManager = mockk(relaxed = true)

    private lateinit var viewModel: PairingViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { userPreferencesRepository.userSettingsFlow } returns flowOf(
            UserSettings(hostIp = "192.168.1.10", port = 8080, isPaired = false, clientId = null, tlsFingerprint = null)
        )
        every { keystoreStorage.getAuthToken() } returns null
        viewModel = PairingViewModel(apiService, userPreferencesRepository, keystoreStorage, nsdDiscoveryManager)
        testDispatcher.scheduler.advanceUntilIdle()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial state loads saved settings`() {
        val state = viewModel.uiState.value
        assertEquals("192.168.1.10", state.hostIp)
        assertEquals("8080", state.port)
        assertFalse(state.isPaired)
    }

    @Test
    fun `pair fails if PIN is not 6 digits`() = runTest {
        viewModel.onPinChanged("123")
        viewModel.pair()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("PIN harus 6 digit angka.", viewModel.uiState.value.errorMessage)
        assertFalse(viewModel.uiState.value.isPairing)
    }

    @Test
    fun `pair success saves token and updates paired state`() = runTest {
        val pairResp = ApiResponse(
            success = true,
            data = PairResponse(
                authToken = "tok_123",
                clientId = "client_1",
                pairedAt = 12345,
                tlsFingerprint = "sha256/dGVzdC1maW5nZXJwcmludA=="
            )
        )
        coEvery { apiService.pair(any()) } returns Response.success(pairResp)

        viewModel.onPinChanged("123456")
        viewModel.pair()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue("Pairing failed: ${state.errorMessage}", state.isPaired)
        assertEquals("Berhasil terhubung ke Ubuntu Agent!", state.successMessage)
        coVerify { keystoreStorage.saveAuthToken("tok_123") }
        coVerify { userPreferencesRepository.setPaired(true, "client_1") }
    }

    @Test
    fun `unpair clears token and preference`() = runTest {
        coEvery { apiService.unpair() } returns Response.success(
            ApiResponse(success = true, data = emptyMap(), error = null)
        )
        viewModel.unpair()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isPaired)
        coVerify { keystoreStorage.clearAuthToken() }
        coVerify { userPreferencesRepository.setPaired(false) }
    }

    @Test
    fun `unpair failure preserves local credential`() = runTest {
        coEvery { apiService.unpair() } throws java.io.IOException("offline")
        viewModel.unpair()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value.errorMessage!!.contains("Credential tetap tersimpan"))
        coVerify(exactly = 0) { keystoreStorage.clearAuthToken() }
        coVerify(exactly = 0) { userPreferencesRepository.setPaired(false) }
    }
}