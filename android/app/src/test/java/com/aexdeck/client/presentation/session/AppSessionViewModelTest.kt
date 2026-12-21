package com.aexdeck.client.presentation.session

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.aexdeck.client.data.protocol.AexDeckProtocol
import com.aexdeck.client.domain.model.AppPreferences
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DiscoveredHost
import com.aexdeck.client.domain.model.HostExtensionInfo
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.model.SavedHost
import com.aexdeck.client.domain.repository.AppsRepository
import com.aexdeck.client.domain.repository.ConnectionRepository
import com.aexdeck.client.domain.repository.DiscoveryRepository
import com.aexdeck.client.domain.repository.MacroRepository
import com.aexdeck.client.domain.repository.NotificationMirrorRepository
import com.aexdeck.client.domain.repository.PreferencesRepository
import com.aexdeck.client.domain.repository.SavedHostRepository
import com.aexdeck.client.domain.repository.WebLinksRepository
import com.aexdeck.client.domain.usecase.ConnectHostUseCase
import com.aexdeck.client.domain.usecase.DiscoverHostsUseCase
import com.aexdeck.client.domain.usecase.HandleHostWakeUseCase
import com.aexdeck.client.domain.usecase.ObserveHostWakeRequestsUseCase
import com.aexdeck.client.service.AexDeckConnectionService
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppSessionViewModelTest {

  private val testDispatcher = StandardTestDispatcher()

  private lateinit var context: Context
  private lateinit var connectionFlow: MutableStateFlow<ConnectionState>
  private lateinit var extensionsFlow: MutableStateFlow<HostExtensionsState>
  private lateinit var networkFlow: MutableStateFlow<Boolean>
  private lateinit var networkChangesFlow: MutableStateFlow<Long>
  private lateinit var prefsFlow: MutableStateFlow<AppPreferences>

  private lateinit var connectionRepo: ConnectionRepository
  private lateinit var macroRepo: MacroRepository
  private lateinit var appsRepo: AppsRepository
  private lateinit var webLinksRepo: WebLinksRepository
  private lateinit var notificationMirrorRepo: NotificationMirrorRepository
  private lateinit var prefsRepo: PreferencesRepository
  private lateinit var savedHostRepo: SavedHostRepository
  private lateinit var discoveryRepo: DiscoveryRepository
  private lateinit var lifecycleOwner: LifecycleOwner

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    mockkObject(ProcessLifecycleOwner.Companion)
    mockkObject(AexDeckConnectionService.Companion)

    lifecycleOwner = mockk(relaxed = true)
    val lifecycle = mockk<Lifecycle>(relaxed = true)
    every { lifecycleOwner.lifecycle } returns lifecycle
    every { ProcessLifecycleOwner.get() } returns lifecycleOwner
    every { AexDeckConnectionService.start(any(), any()) } just Runs
    every { AexDeckConnectionService.stop(any()) } just Runs

    context = mockk(relaxed = true)
    connectionFlow = MutableStateFlow(ConnectionState.Disconnected)
    extensionsFlow = MutableStateFlow(HostExtensionsState())
    networkFlow = MutableStateFlow(false)
    networkChangesFlow = MutableStateFlow(0L)
    prefsFlow = MutableStateFlow(AppPreferences(devMode = true))

    connectionRepo = mockk(relaxed = true)
    macroRepo = mockk(relaxed = true)
    appsRepo = mockk(relaxed = true)
    webLinksRepo = mockk(relaxed = true)
    notificationMirrorRepo = mockk(relaxed = true)
    prefsRepo = mockk(relaxed = true)
    savedHostRepo = mockk(relaxed = true)
    discoveryRepo = mockk(relaxed = true)

    every { connectionRepo.connectionState } returns connectionFlow
    every { connectionRepo.extensionsState } returns extensionsFlow
    every { connectionRepo.isLocalNetworkAvailable } returns networkFlow
    every { connectionRepo.localNetworkChanges } returns networkChangesFlow
    every { connectionRepo.lastDisconnectReason } returns MutableStateFlow<String?>(null)
    every { connectionRepo.isAutoReconnectAllowed() } returns false
    every { prefsRepo.preferences } returns prefsFlow
    every { discoveryRepo.observeHostWakeRequests(any()) } returns emptyFlow()
    coEvery { macroRepo.refreshVolume() } returns MacroResult(success = true)
  }

  @After
  fun tearDown() {
    unmockkObject(AexDeckConnectionService.Companion)
    unmockkObject(ProcessLifecycleOwner.Companion)
    Dispatchers.resetMain()
  }

  private fun createViewModel(): AppSessionViewModel = AppSessionViewModel(
    appContext = context,
    connectionRepository = connectionRepo,
    macroRepository = macroRepo,
    appsRepository = appsRepo,
    webLinksRepository = webLinksRepo,
    notificationMirrorRepository = notificationMirrorRepo,
    preferencesRepository = prefsRepo,
    savedHostRepository = savedHostRepo,
    observeHostWakeRequestsUseCase = ObserveHostWakeRequestsUseCase(discoveryRepo),
    handleHostWakeUseCase = HandleHostWakeUseCase(connectionRepo),
    connectHostUseCase = ConnectHostUseCase(connectionRepo),
    discoverHostsUseCase = DiscoverHostsUseCase(discoveryRepo),
  )

  @Test
  fun deduplicatesConcurrentSmartReconnectAttempts() = runTest(testDispatcher) {
    every { connectionRepo.isAutoReconnectAllowed() } returns true
    val saved = SavedHost(
      hostId = "host-1",
      name = "Ubuntu",
      address = "192.168.1.10",
      tcpPort = 18443,
      source = "udp",
      lastConnectedAtMs = 1_000L,
    )
    coEvery { savedHostRepo.getMostRecentHost() } coAnswers {
      delay(100)
      saved
    }
    coEvery { connectionRepo.connect(any(), any()) } coAnswers {
      connectionFlow.value = ConnectionState.Connected(saved.toDiscoveredHost(), saved.hostId)
    }

    val vm = createViewModel()
    advanceUntilIdle()

    // Trigger both network recovery and foreground resume concurrently.
    networkFlow.value = true
    testScheduler.runCurrent()
    vm.onStart(lifecycleOwner)
    advanceTimeBy(50)
    vm.onStart(lifecycleOwner)
    advanceUntilIdle()

    coVerify(exactly = 1) { connectionRepo.connect(saved.toDiscoveredHost(), true) }
  }

  @Test
  fun clearsAppsAndWebSessionCachesOnDisconnectErrorAndHostSwitch() = runTest(testDispatcher) {
    val hostA = DiscoveredHost("host-a", "192.168.1.10", 18443, "udp", "Host A")
    val hostB = DiscoveredHost("host-b", "192.168.1.20", 18443, "udp", "Host B")
    connectionFlow.value = ConnectionState.Connected(hostA, "host-a")

    createViewModel()
    advanceUntilIdle()
    verify(exactly = 0) { appsRepo.clearSessionCache() }
    verify(exactly = 0) { webLinksRepo.clearSessionCache() }
    coVerify(exactly = 0) { macroRepo.refreshVolume() }

    // Switching directly to a different host clears session caches.
    connectionFlow.value = ConnectionState.Connected(hostB, "host-b")
    advanceUntilIdle()
    verify(exactly = 1) { appsRepo.clearSessionCache() }
    verify(exactly = 1) { webLinksRepo.clearSessionCache() }

    // Transitioning to Error clears session caches.
    connectionFlow.value = ConnectionState.Error("TLS dropped")
    advanceUntilIdle()
    verify(exactly = 2) { appsRepo.clearSessionCache() }
    verify(exactly = 2) { webLinksRepo.clearSessionCache() }

    // Transitioning to Disconnected clears session caches.
    connectionFlow.value = ConnectionState.Disconnected
    advanceUntilIdle()
    verify(exactly = 3) { appsRepo.clearSessionCache() }
    verify(exactly = 3) { webLinksRepo.clearSessionCache() }
  }

  @Test
  fun wakeListenerFailureDoesNotCrashViewModel() = runTest(testDispatcher) {
    every { discoveryRepo.observeHostWakeRequests(any()) } returns flow {
      throw java.net.BindException("Address already in use")
    }

    createViewModel()
    advanceUntilIdle()
    // Should complete cleanly without propagating uncaught exception.
  }

  @Test
  fun manualDisconnectReasonSuppressesAutoReconnect() = runTest(testDispatcher) {
    val host = DiscoveredHost("host-1", "192.168.1.10", 18443, "udp", "Ubuntu")
    val reasonFlow = MutableStateFlow<String?>(null)
    every { connectionRepo.lastDisconnectReason } returns reasonFlow
    networkFlow.value = true
    connectionFlow.value = ConnectionState.Connected(host, "host-1")

    createViewModel()
    advanceUntilIdle()

    reasonFlow.value = AexDeckProtocol.DISCONNECT_REASON_MANUAL
    connectionFlow.value = ConnectionState.Disconnected
    advanceUntilIdle()

    verify(atLeast = 1) { connectionRepo.markManualDisconnect() }
    coVerify(exactly = 0) { connectionRepo.connect(any()) }
  }

  @Test
  fun coldStartRespectsPersistedManualDisconnect() = runTest(testDispatcher) {
    val saved = SavedHost(
      hostId = "host-1",
      name = "Ubuntu",
      address = "192.168.1.10",
      tcpPort = 18443,
      source = "udp",
      lastConnectedAtMs = 1_000L,
    )
    coEvery { savedHostRepo.getMostRecentHost() } returns saved
    prefsFlow.value = AppPreferences(devMode = true, manualDisconnect = true)
    networkFlow.value = true

    val vm = createViewModel()
    vm.onStart(lifecycleOwner)
    advanceUntilIdle()

    coVerify(exactly = 0) { connectionRepo.connect(any(), any()) }
  }

  @Test
  fun networkSwitchDropsStaleConnectionAndTriggersReconnect() = runTest(testDispatcher) {
    val host = DiscoveredHost(
      hostId = "host-1",
      address = "192.168.1.10",
      tcpPort = 18443,
      source = "udp",
      name = "Ubuntu",
    )
    val saved = SavedHost(
      hostId = "host-1",
      name = "Ubuntu",
      address = "192.168.1.10",
      tcpPort = 18443,
      source = "udp",
      lastConnectedAtMs = 1_000L,
    )
    coEvery { savedHostRepo.getMostRecentHost() } returns saved
    networkFlow.value = true
    connectionFlow.value = ConnectionState.Connected(host, "host-1")
    coEvery { connectionRepo.dropStaleConnectionForNetworkChange() } coAnswers {
      connectionFlow.value = ConnectionState.Disconnected
    }
    coEvery { connectionRepo.connect(any(), any()) } coAnswers {
      connectionFlow.value = ConnectionState.Connected(host, "host-1")
    }

    createViewModel()
    advanceUntilIdle()

    networkChangesFlow.value = 1L
    advanceUntilIdle()

    coVerify(exactly = 1) { connectionRepo.dropStaleConnectionForNetworkChange() }
    coVerify(atLeast = 1) { connectionRepo.connect(any(), true) }
  }

  @Test
  fun smartAutoReconnectRetriesAcrossBackoffWhenSilentAttemptsFail() = runTest(testDispatcher) {
    val saved = SavedHost(
      hostId = "host-1",
      name = "Ubuntu",
      address = "192.168.1.10",
      tcpPort = 18443,
      source = "udp",
      lastConnectedAtMs = 1_000L,
    )
    coEvery { savedHostRepo.getMostRecentHost() } returns saved
    coEvery { discoveryRepo.discoverHosts(any(), any()) } returns emptyList()
    var attempts = 0
    coEvery { connectionRepo.connect(any(), true) } coAnswers {
      attempts++
      if (attempts == 1) {
        // First silent reachability failure resets state to Disconnected.
        connectionFlow.value = ConnectionState.Disconnected
      } else {
        connectionFlow.value = ConnectionState.Connected(saved.toDiscoveredHost(), saved.hostId)
      }
    }
    networkFlow.value = true

    createViewModel()
    advanceUntilIdle()

    coVerify(exactly = 2) { connectionRepo.connect(saved.toDiscoveredHost(), true) }
  }

  @Test
  fun rapidNetworkFlappingDebouncesToSingleReconnectHandoff() = runTest(testDispatcher) {
    val host = DiscoveredHost("host-1", "192.168.1.10", 18443, "udp", "Ubuntu")
    val saved = SavedHost("host-1", "Ubuntu", "192.168.1.10", 18443, "udp", 1_000L)
    coEvery { savedHostRepo.getMostRecentHost() } returns saved
    networkFlow.value = true
    connectionFlow.value = ConnectionState.Connected(host, "host-1")
    coEvery { connectionRepo.dropStaleConnectionForNetworkChange() } coAnswers {
      connectionFlow.value = ConnectionState.Disconnected
    }
    coEvery { connectionRepo.connect(any(), any()) } coAnswers {
      connectionFlow.value = ConnectionState.Connected(host, "host-1")
    }

    createViewModel()
    advanceUntilIdle()

    // Simulate rapid ConnectivityManager callback burst within debounce window.
    networkChangesFlow.value = 1L
    advanceTimeBy(150L)
    networkChangesFlow.value = 2L
    advanceTimeBy(150L)
    networkChangesFlow.value = 3L
    advanceUntilIdle()

    coVerify(exactly = 1) { connectionRepo.dropStaleConnectionForNetworkChange() }
    coVerify(exactly = 1) { connectionRepo.connect(any(), true) }
  }

  @Test
  fun connectionStateCollectorSurvivesSavedHostPersistenceFailure() = runTest(testDispatcher) {
    val host = DiscoveredHost("host-1", "192.168.1.10", 18443, "udp", "Ubuntu")
    coEvery { savedHostRepo.saveConnectedHost(any(), any()) } throws java.io.IOException("disk full")

    createViewModel()
    advanceUntilIdle()

    connectionFlow.value = ConnectionState.Connected(host, "host-1")
    advanceUntilIdle()

    // Collector must still be alive to handle the subsequent disconnect and clear caches.
    connectionFlow.value = ConnectionState.Disconnected
    advanceUntilIdle()

    verify(atLeast = 1) { appsRepo.clearSessionCache() }
    verify(atLeast = 1) { webLinksRepo.clearSessionCache() }
  }

  @Test
  fun externalFgsManualDisconnectSuppressesUnexpectedDropAutoReconnectAndConnectClearsPref() = runTest(testDispatcher) {
    val host = DiscoveredHost("host-1", "192.168.1.10", 18443, "udp", "Ubuntu")
    val saved = SavedHost("host-1", "Ubuntu", "192.168.1.10", 18443, "udp", 1_000L)
    coEvery { savedHostRepo.getMostRecentHost() } returns saved
    every { connectionRepo.isAutoReconnectAllowed() } returns true
    networkFlow.value = true
    connectionFlow.value = ConnectionState.Connected(host, "host-1")

    createViewModel()
    advanceUntilIdle()

    // Simulate FGS ACTION_DISCONNECT: marks repository manual disconnect, persists pref, disconnects.
    every { connectionRepo.isAutoReconnectAllowed() } returns false
    prefsFlow.value = AppPreferences(devMode = true, manualDisconnect = true)
    connectionFlow.value = ConnectionState.Disconnected
    advanceUntilIdle()

    // Unexpected-drop loop must NOT fire.
    coVerify(exactly = 0) { connectionRepo.connect(any(), any()) }

    // Subsequent manual connection must clear persisted manualDisconnect = false.
    every { connectionRepo.isAutoReconnectAllowed() } returns true
    connectionFlow.value = ConnectionState.Connected(host, "host-1")
    advanceUntilIdle()

    coVerify(atLeast = 1) { prefsRepo.setManualDisconnect(false) }
  }

  @Test
  fun externalManualDisconnectPreferenceCancelsInFlightSmartReconnect() = runTest(testDispatcher) {
    val saved = SavedHost("host-1", "Ubuntu", "192.168.1.10", 18443, "udp", 1_000L)
    coEvery { savedHostRepo.getMostRecentHost() } returns saved
    coEvery { discoveryRepo.discoverHosts(any(), any()) } returns emptyList()
    coEvery { connectionRepo.connect(any(), true) } coAnswers {
      connectionFlow.value = ConnectionState.Disconnected
    }
    networkFlow.value = true

    createViewModel()
    // Let first attempt complete and enter backoff delay.
    advanceTimeBy(500L)
    coVerify(exactly = 1) { connectionRepo.connect(saved.toDiscoveredHost(), true) }

    // External manual disconnect arrives via DataStore -> cancels reconnect backoff immediately.
    prefsFlow.value = AppPreferences(devMode = true, manualDisconnect = true)
    advanceUntilIdle()

    coVerify(exactly = 1) { connectionRepo.connect(saved.toDiscoveredHost(), true) }
  }

  @Test
  fun disablingWebExtensionClearsWebLinksSessionCache() = runTest(testDispatcher) {
    val host = DiscoveredHost("host-1", "192.168.1.10", 18443, "udp", "Ubuntu")
    connectionFlow.value = ConnectionState.Connected(host, "host-1")
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "web", name = "Web Links", version = "2.2.0", status = "running"),
      ),
    )

    createViewModel()
    advanceUntilIdle()
    verify(exactly = 0) { webLinksRepo.clearSessionCache() }

    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "web", name = "Web Links", version = "2.2.0", status = "disabled"),
      ),
    )
    advanceUntilIdle()

    verify(exactly = 1) { webLinksRepo.clearSessionCache() }
  }
}
