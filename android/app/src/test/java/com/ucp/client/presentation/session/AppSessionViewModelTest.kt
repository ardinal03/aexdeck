package com.ucp.client.presentation.session

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.ucp.client.data.protocol.UcpProtocol
import com.ucp.client.domain.model.AppPreferences
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.model.MacroResult
import com.ucp.client.domain.model.SavedHost
import com.ucp.client.domain.repository.AppsRepository
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.DiscoveryRepository
import com.ucp.client.domain.repository.MacroRepository
import com.ucp.client.domain.repository.PreferencesRepository
import com.ucp.client.domain.repository.SavedHostRepository
import com.ucp.client.domain.repository.WebLinksRepository
import com.ucp.client.domain.usecase.ConnectHostUseCase
import com.ucp.client.domain.usecase.DiscoverHostsUseCase
import com.ucp.client.domain.usecase.HandleHostWakeUseCase
import com.ucp.client.domain.usecase.ObserveHostWakeRequestsUseCase
import com.ucp.client.service.UcpConnectionService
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
  private lateinit var networkFlow: MutableStateFlow<Boolean>
  private lateinit var prefsFlow: MutableStateFlow<AppPreferences>

  private lateinit var connectionRepo: ConnectionRepository
  private lateinit var macroRepo: MacroRepository
  private lateinit var appsRepo: AppsRepository
  private lateinit var webLinksRepo: WebLinksRepository
  private lateinit var prefsRepo: PreferencesRepository
  private lateinit var savedHostRepo: SavedHostRepository
  private lateinit var discoveryRepo: DiscoveryRepository
  private lateinit var lifecycleOwner: LifecycleOwner

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    mockkObject(ProcessLifecycleOwner.Companion)
    mockkObject(UcpConnectionService.Companion)

    lifecycleOwner = mockk(relaxed = true)
    val lifecycle = mockk<Lifecycle>(relaxed = true)
    every { lifecycleOwner.lifecycle } returns lifecycle
    every { ProcessLifecycleOwner.get() } returns lifecycleOwner
    every { UcpConnectionService.start(any(), any()) } just Runs
    every { UcpConnectionService.stop(any()) } just Runs

    context = mockk(relaxed = true)
    connectionFlow = MutableStateFlow(ConnectionState.Disconnected)
    networkFlow = MutableStateFlow(false)
    prefsFlow = MutableStateFlow(AppPreferences(devMode = true))

    connectionRepo = mockk(relaxed = true)
    macroRepo = mockk(relaxed = true)
    appsRepo = mockk(relaxed = true)
    webLinksRepo = mockk(relaxed = true)
    prefsRepo = mockk(relaxed = true)
    savedHostRepo = mockk(relaxed = true)
    discoveryRepo = mockk(relaxed = true)

    every { connectionRepo.connectionState } returns connectionFlow
    every { connectionRepo.isLocalNetworkAvailable } returns networkFlow
    every { connectionRepo.lastDisconnectReason } returns MutableStateFlow<String?>(null)
    every { connectionRepo.isAutoReconnectAllowed() } returns false
    every { prefsRepo.preferences } returns prefsFlow
    every { discoveryRepo.observeHostWakeRequests(any()) } returns emptyFlow()
    coEvery { macroRepo.refreshVolume() } returns MacroResult(success = true)
  }

  @After
  fun tearDown() {
    unmockkObject(UcpConnectionService.Companion)
    unmockkObject(ProcessLifecycleOwner.Companion)
    Dispatchers.resetMain()
  }

  private fun createViewModel(): AppSessionViewModel = AppSessionViewModel(
    appContext = context,
    connectionRepository = connectionRepo,
    macroRepository = macroRepo,
    appsRepository = appsRepo,
    webLinksRepository = webLinksRepo,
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
    coEvery { connectionRepo.connect(any()) } coAnswers {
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

    coVerify(exactly = 1) { connectionRepo.connect(saved.toDiscoveredHost()) }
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

    reasonFlow.value = UcpProtocol.DISCONNECT_REASON_MANUAL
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

    coVerify(exactly = 0) { connectionRepo.connect(any()) }
  }
}
