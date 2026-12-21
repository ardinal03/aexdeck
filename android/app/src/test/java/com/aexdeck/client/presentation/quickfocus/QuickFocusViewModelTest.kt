package com.aexdeck.client.presentation.quickfocus

import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DesktopWindow
import com.aexdeck.client.domain.model.DiscoveredHost
import com.aexdeck.client.domain.model.HostExtensionInfo
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.model.WindowsState
import com.aexdeck.client.domain.repository.AppsRepository
import com.aexdeck.client.domain.repository.ConnectionRepository
import com.aexdeck.client.domain.repository.WindowsRepository
import com.aexdeck.client.domain.usecase.FocusWindowUseCase
import com.aexdeck.client.domain.usecase.GetAppIconUseCase
import com.aexdeck.client.domain.usecase.GetWindowsUseCase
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
class QuickFocusViewModelTest {

  private val testDispatcher = StandardTestDispatcher()

  private lateinit var connectionFlow: MutableStateFlow<ConnectionState>
  private lateinit var extensionsFlow: MutableStateFlow<HostExtensionsState>
  private lateinit var windowsFlow: MutableStateFlow<WindowsState>
  private lateinit var connectionRepo: ConnectionRepository
  private lateinit var windowsRepo: WindowsRepository
  private lateinit var appsRepo: AppsRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    val host = DiscoveredHost(hostId = "h1", address = "192.168.1.10", tcpPort = 18443, source = "mdns")
    connectionFlow = MutableStateFlow(ConnectionState.Connected(host, "h1"))
    extensionsFlow = MutableStateFlow(HostExtensionsState())
    windowsFlow = MutableStateFlow(
      WindowsState(
        available = true,
        bridgeVersion = "1",
        activeWorkspace = 0,
        workspaceCount = 2,
        focusedWindowId = "1",
        windows = listOf(
          DesktopWindow(
            id = "1",
            title = "AEXDeck — VS Code",
            appName = "Visual Studio Code",
            desktopId = "code.desktop",
            workspaceIndex = 0,
            monitorIndex = 0,
            monitorName = "Built-in Display",
            focused = true,
          ),
          DesktopWindow(
            id = "2",
            title = "Telegram (3)",
            appName = "Telegram",
            desktopId = "telegram.desktop",
            workspaceIndex = 1,
            monitorIndex = 1,
            monitorName = "DELL U2723QE",
            focused = false,
          ),
        ),
        synced = true,
      ),
    )

    connectionRepo = mockk(relaxed = true)
    windowsRepo = mockk(relaxed = true)
    appsRepo = mockk(relaxed = true)

    every { connectionRepo.connectionState } returns connectionFlow
    every { connectionRepo.extensionsState } returns extensionsFlow
    every { windowsRepo.windowsState } returns windowsFlow
    every { appsRepo.getCachedAppIconSync(any()) } returns null
    coEvery { appsRepo.getAppIcon(any()) } returns null
    coEvery { windowsRepo.getWindows() } returns MacroResult(success = true)
    coEvery { windowsRepo.focusWindow(any()) } returns MacroResult(success = true)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): QuickFocusViewModel = QuickFocusViewModel(
    connectionRepository = connectionRepo,
    windowsRepository = windowsRepo,
    appsRepository = appsRepo,
    getWindowsUseCase = GetWindowsUseCase(windowsRepo),
    focusWindowUseCase = FocusWindowUseCase(windowsRepo),
    getAppIconUseCase = GetAppIconUseCase(appsRepo),
  )

  @Test
  fun filtersBySearchWorkspaceAndMonitor() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    assertEquals(2, vm.uiState.value.filteredWindows.size)

    vm.selectWorkspace(1)
    assertEquals(listOf("2"), vm.uiState.value.filteredWindows.map { it.id })

    vm.clearFilters()
    vm.selectMonitor(0)
    assertEquals(listOf("1"), vm.uiState.value.filteredWindows.map { it.id })

    vm.clearFilters()
    vm.onSearchQueryChange("telegram")
    assertEquals(listOf("2"), vm.uiState.value.filteredWindows.map { it.id })
  }

  @Test
  fun focusWindowGuardsInFlightAndClearsOnDisconnect() = runTest(testDispatcher) {
    var focusCalls = 0
    coEvery { windowsRepo.focusWindow("2") } coAnswers {
      focusCalls++
      delay(200)
      MacroResult(success = true)
    }

    val vm = createViewModel()
    advanceUntilIdle()

    val target = vm.uiState.value.windowsState.windows[1]
    vm.focusWindow(target)
    vm.focusWindow(target)
    runCurrent()

    assertEquals(1, focusCalls)
    assertEquals("2", vm.uiState.value.focusingWindowId)

    advanceTimeBy(250)
    runCurrent()
    assertNull(vm.uiState.value.focusingWindowId)
    assertEquals(BannerSeverity.SUCCESS, vm.uiState.value.banner?.severity)

    // Disconnect resets transient UI state and cancels banner
    connectionFlow.value = ConnectionState.Disconnected
    advanceUntilIdle()
    assertNull(vm.uiState.value.focusingWindowId)
    assertNull(vm.uiState.value.banner)
    assertTrue(vm.uiState.value.appIconBytesById.isEmpty())
    coVerify(exactly = 1) { windowsRepo.focusWindow("2") }
  }

  @Test
  fun searchQueryIsCappedAt100CharsAndUnsyncedRefreshErrorOmitsRedundantBanner() = runTest(testDispatcher) {
    windowsFlow.value = WindowsState(available = false, synced = false)
    coEvery { windowsRepo.getWindows() } returns MacroResult(success = false, error = "Host timeout")

    val vm = createViewModel()
    advanceUntilIdle()

    assertEquals("Host timeout", vm.uiState.value.loadError)
    assertNull(vm.uiState.value.banner)

    vm.onSearchQueryChange("x".repeat(250))
    assertEquals(100, vm.uiState.value.searchQuery.length)
  }

  @Test
  fun prunedWindowIconIsNotReinsertedWhenSlowFetchCompletes() = runTest(testDispatcher) {
    coEvery { appsRepo.getAppIcon("icon-stale") } coAnswers {
      delay(300)
      byteArrayOf(1, 2, 3, 4)
    }
    windowsFlow.value = WindowsState(
      available = true,
      windows = listOf(
        DesktopWindow(id = "1", title = "Old Window", appName = "Old", iconId = "icon-stale"),
      ),
      synced = true,
    )

    val vm = createViewModel()
    advanceTimeBy(50)

    // Window closes while its icon RPC is still in-flight.
    windowsFlow.value = WindowsState(
      available = true,
      windows = emptyList(),
      synced = true,
    )
    advanceUntilIdle()

    assertTrue(vm.uiState.value.appIconBytesById.isEmpty())
  }

  @Test
  fun disabledQuickFocusExtensionSuppressesRpcsAndCancelsInFlightJobs() = runTest(testDispatcher) {
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "quickfocus", name = "Quick Focus", version = "2.2.0", status = "disabled"),
      ),
    )

    val vm = createViewModel()
    advanceUntilIdle()

    coVerify(exactly = 0) { windowsRepo.getWindows() }
    vm.focusWindow(DesktopWindow(id = "2", title = "Telegram", appName = "Telegram"))
    advanceUntilIdle()
    coVerify(exactly = 0) { windowsRepo.focusWindow(any()) }

    // Enable -> triggers refresh; start in-flight focus + icon load, then disable -> cancels all.
    var focusCompleted = false
    var iconCompleted = false
    coEvery { windowsRepo.focusWindow("2") } coAnswers {
      delay(300)
      focusCompleted = true
      MacroResult(success = true)
    }
    coEvery { appsRepo.getAppIcon("icon-2") } coAnswers {
      delay(300)
      iconCompleted = true
      byteArrayOf(1, 2, 3)
    }

    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "quickfocus", name = "Quick Focus", version = "2.2.0", status = "running"),
      ),
    )
    runCurrent()
    coVerify(exactly = 1) { windowsRepo.getWindows() }

    windowsFlow.value = WindowsState(
      available = true,
      windows = listOf(DesktopWindow(id = "2", title = "Telegram", appName = "Telegram", iconId = "icon-2")),
      synced = true,
    )
    runCurrent()
    vm.focusWindow(vm.uiState.value.windowsState.windows.single())
    advanceTimeBy(50)
    assertEquals("2", vm.uiState.value.focusingWindowId)

    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "quickfocus", name = "Quick Focus", version = "2.2.0", status = "disabled"),
      ),
    )
    advanceUntilIdle()

    assertFalse(focusCompleted)
    assertFalse(iconCompleted)
    assertNull(vm.uiState.value.focusingWindowId)
    assertFalse(vm.uiState.value.windowsState.synced)
    assertTrue(vm.uiState.value.appIconBytesById.isEmpty())
  }
}
