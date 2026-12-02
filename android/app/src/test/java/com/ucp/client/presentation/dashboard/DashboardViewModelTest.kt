package com.ucp.client.presentation.dashboard

import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.model.MacroResult
import com.ucp.client.domain.model.MacroTile
import com.ucp.client.domain.model.VolumeState
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.MacroRepository
import com.ucp.client.domain.usecase.DisconnectHostUseCase
import com.ucp.client.domain.usecase.PingHostUseCase
import com.ucp.client.domain.usecase.RefreshVolumeUseCase
import com.ucp.client.domain.usecase.SendMacroUseCase
import com.ucp.client.domain.usecase.SetVolumeUseCase
import com.ucp.client.domain.usecase.ToggleMuteUseCase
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
class DashboardViewModelTest {

  private val testDispatcher = StandardTestDispatcher()

  private lateinit var connectionStateFlow: MutableStateFlow<ConnectionState>
  private lateinit var networkFlow: MutableStateFlow<Boolean>
  private lateinit var volumeFlow: MutableStateFlow<VolumeState>
  private lateinit var tilesFlow: MutableStateFlow<List<MacroTile>>

  private lateinit var connectionRepo: ConnectionRepository
  private lateinit var macroRepo: MacroRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    val host = DiscoveredHost(hostId = "h1", address = "192.168.1.5", tcpPort = 18443, source = "mdns")
    connectionStateFlow = MutableStateFlow(ConnectionState.Connected(host, "h1"))
    networkFlow = MutableStateFlow(true)
    volumeFlow = MutableStateFlow(VolumeState(volume = 60, muted = false, available = true, lastNonZeroVolume = 60, synced = true))
    tilesFlow = MutableStateFlow(
      listOf(
        MacroTile("t1", "Lock Screen", "Instant lock", "lock_screen", "lock", 0, true),
        MacroTile("t2", "Media", "Coming soon", "", "media", 1, false),
      ),
    )

    connectionRepo = mockk(relaxed = true)
    macroRepo = mockk(relaxed = true)

    every { connectionRepo.connectionState } returns connectionStateFlow
    every { connectionRepo.isLocalNetworkAvailable } returns networkFlow
    every { macroRepo.volumeState } returns volumeFlow
    every { macroRepo.observeMacroTiles() } returns tilesFlow
    coEvery { macroRepo.refreshVolume() } returns MacroResult(success = true)
    coEvery { macroRepo.setVolume(any()) } returns MacroResult(success = true)
    coEvery { macroRepo.toggleMute() } returns MacroResult(success = true)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): DashboardViewModel = DashboardViewModel(
    connectionRepository = connectionRepo,
    macroRepository = macroRepo,
    pingHostUseCase = PingHostUseCase(connectionRepo),
    disconnectHostUseCase = DisconnectHostUseCase(connectionRepo),
    sendMacroUseCase = SendMacroUseCase(macroRepo),
    refreshVolumeUseCase = RefreshVolumeUseCase(macroRepo),
    setVolumeUseCase = SetVolumeUseCase(macroRepo),
    toggleMuteUseCase = ToggleMuteUseCase(macroRepo),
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
}
