package com.ubuntucontrolpanel.feature.dashboard

import com.ubuntucontrolpanel.core.model.*
import com.ubuntucontrolpanel.core.network.SseClient
import com.ubuntucontrolpanel.core.network.SseConnectionState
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
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val sseClient: SseClient = mockk(relaxed = true)
    private lateinit var viewModel: DashboardViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `formatUptime displays correct formatted string`() {
        sseClientMock(SseConnectionState.Disconnected, null)
        viewModel = DashboardViewModel(sseClient)

        assertEquals("2d 3h 15m", viewModel.formatUptime(184500))
        assertEquals("4h 20m", viewModel.formatUptime(15600))
        assertEquals("45m", viewModel.formatUptime(2700))
    }

    @Test
    fun `formatBytes converts bytes to gigabytes string`() {
        sseClientMock(SseConnectionState.Disconnected, null)
        viewModel = DashboardViewModel(sseClient)

        val bytes = 16 * 1024 * 1024 * 1024L
        assertEquals("16.0 GB", viewModel.formatBytes(bytes))
    }

    @Test
    fun `startMonitoring updates UI state on SSE metrics`() = runTest {
        val sampleMetrics = SystemMetricsDto(
            timestamp = 1000,
            cpu = CpuMetricsDto(usagePercent = 25.0, cores = 8),
            ram = RamMetricsDto(usedBytes = 4000, totalBytes = 8000, usagePercent = 50.0),
            gpu = GpuMetricsDto(name = "RTX 2060", usagePercent = 30.0, memoryUsedBytes = 1000, memoryTotalBytes = 6000, tempCelsius = 50.0),
            disk = DiskMetricsDto(usedBytes = 100, totalBytes = 500, usagePercent = 20.0),
            uptimeSeconds = 3600
        )
        sseClientMock(SseConnectionState.Connected, sampleMetrics)

        viewModel = DashboardViewModel(sseClient)
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(SseConnectionState.Connected, state.connectionState)
        assertEquals(25.0, state.metrics?.cpu?.usagePercent ?: 0.0, 0.01)
    }

    private fun sseClientMock(state: SseConnectionState, metrics: SystemMetricsDto?) {
        every { sseClient.observeSystemMetrics() } returns flowOf(Pair(state, metrics))
    }
}
