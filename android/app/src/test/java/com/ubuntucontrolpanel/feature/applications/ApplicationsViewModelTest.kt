package com.ubuntucontrolpanel.feature.applications

import com.ubuntucontrolpanel.core.model.ApiError
import com.ubuntucontrolpanel.core.model.ApiResponse
import com.ubuntucontrolpanel.core.model.AppLaunchDto
import com.ubuntucontrolpanel.core.network.UcpApiService
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class ApplicationsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val apiService: UcpApiService = mockk(relaxed = true)
    private lateinit var viewModel: ApplicationsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        viewModel = ApplicationsViewModel(apiService)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial state contains registered allowlisted apps`() {
        val state = viewModel.uiState.value
        assertEquals(4, state.apps.size)
        assertEquals("chrome", state.apps[0].id)
        assertEquals("terminal", state.apps[1].id)
    }

    @Test
    fun `launchApp success sets status message with PID`() = runTest {
        val respData = AppLaunchDto(appId = "terminal", status = "launched", pid = 12345)
        val apiResp = ApiResponse(success = true, data = respData)
        coEvery { apiService.launchApp("terminal") } returns Response.success(apiResp)

        viewModel.launchApp("terminal")
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull(state.launchingAppId)
        assertFalse(state.isError)
        assertEquals("Successfully launched terminal (PID: 12345)", state.statusMessage)
    }

    @Test
    fun `launchApp failure sets error status message`() = runTest {
        val apiResp: ApiResponse<AppLaunchDto> = ApiResponse(
            success = false,
            error = ApiError("APP_NOT_ALLOWED", "App not allowed")
        )
        coEvery { apiService.launchApp("unauthorized") } returns Response.success(apiResp)

        viewModel.launchApp("unauthorized")
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull(state.launchingAppId)
        assertTrue(state.isError)
        assertEquals("App not allowed", state.statusMessage)
    }
}
