package com.aexdeck.client.presentation.pairing

import com.aexdeck.client.BuildConfig
import com.aexdeck.client.domain.model.AppPreferences
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DeviceIdentity
import com.aexdeck.client.domain.model.DiscoveredHost
import com.aexdeck.client.domain.model.SavedHost
import com.aexdeck.client.domain.repository.ConnectionRepository
import com.aexdeck.client.domain.repository.DiscoveryRepository
import com.aexdeck.client.domain.repository.PreferencesRepository
import com.aexdeck.client.domain.repository.SavedHostRepository
import com.aexdeck.client.domain.usecase.ConnectHostUseCase
import com.aexdeck.client.domain.usecase.DisconnectHostUseCase
import com.aexdeck.client.domain.usecase.DiscoverHostsUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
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
class PairingViewModelTest {

  private val testDispatcher = StandardTestDispatcher()

  private lateinit var connectionFlow: MutableStateFlow<ConnectionState>
  private lateinit var networkFlow: MutableStateFlow<Boolean>
  private lateinit var savedHostsFlow: MutableStateFlow<List<SavedHost>>
  private lateinit var prefsFlow: MutableSharedFlow<AppPreferences>

  private lateinit var connectionRepo: ConnectionRepository
  private lateinit var discoveryRepo: DiscoveryRepository
  private lateinit var prefsRepo: PreferencesRepository
  private lateinit var savedHostRepo: SavedHostRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    connectionFlow = MutableStateFlow(ConnectionState.Disconnected)
    networkFlow = MutableStateFlow(true)
    savedHostsFlow = MutableStateFlow(emptyList())
    prefsFlow = MutableSharedFlow(replay = 1)

    connectionRepo = mockk(relaxed = true)
    discoveryRepo = mockk(relaxed = true)
    prefsRepo = mockk(relaxed = true)
    savedHostRepo = mockk(relaxed = true)

    every { connectionRepo.connectionState } returns connectionFlow
    every { connectionRepo.isLocalNetworkAvailable } returns networkFlow
    every { connectionRepo.localNetworkChanges } returns MutableStateFlow(0L)
    every { connectionRepo.getDeviceIdentity() } returns DeviceIdentity("dev1", "pub1", "Pixel")
    every { prefsRepo.preferences } returns prefsFlow
    every { savedHostRepo.observeSavedHosts() } returns savedHostsFlow
    coEvery { prefsRepo.setDevMode(any()) } coAnswers {
      val enabled = firstArg<Boolean>()
      prefsFlow.emit(AppPreferences(devMode = enabled))
    }
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): PairingViewModel = PairingViewModel(
    connectionRepository = connectionRepo,
    preferencesRepository = prefsRepo,
    savedHostRepository = savedHostRepo,
    discoverHostsUseCase = DiscoverHostsUseCase(discoveryRepo),
    connectHostUseCase = ConnectHostUseCase(connectionRepo),
    disconnectHostUseCase = DisconnectHostUseCase(connectionRepo),
  )

  @Test
  fun defaultDevModeMatchesBuildConfigAndFirstDiscoveryAwaitsPreferences() = runTest {
    assertEquals(BuildConfig.DEBUG, PairingUiState().devMode)

    val prodHost = DiscoveredHost("h-prod", "192.168.1.20", 8443, "udp", "Prod Ubuntu")
    coEvery { discoveryRepo.discoverHosts(8444, any()) } returns listOf(prodHost)

    val vm = createViewModel()
    vm.discoverHosts()
    testScheduler.runCurrent()

    // Preferences haven't emitted yet -> discovery must wait instead of scanning wrong port.
    coVerify(exactly = 0) { discoveryRepo.discoverHosts(any(), any()) }

    // Emit persisted prod preference (devMode = false).
    prefsFlow.emit(AppPreferences(devMode = false))
    advanceUntilIdle()

    coVerify(exactly = 1) { discoveryRepo.discoverHosts(8444, any()) }
    coVerify(exactly = 0) { discoveryRepo.discoverHosts(18444, any()) }
    assertFalse(vm.uiState.value.devMode)
    assertEquals(listOf(prodHost), vm.uiState.value.hosts)
  }

  @Test
  fun toggleDevModeCancelsActiveDiscoveryAndRestartsOnNewPort() = runTest {
    prefsFlow.emit(AppPreferences(devMode = true))

    val devHost = DiscoveredHost("h-dev", "192.168.1.21", 18443, "udp", "Dev Ubuntu")
    val prodHost = DiscoveredHost("h-prod", "192.168.1.20", 8443, "udp", "Prod Ubuntu")

    coEvery { discoveryRepo.discoverHosts(18444, any()) } coAnswers {
      delay(2_500L)
      listOf(devHost)
    }
    coEvery { discoveryRepo.discoverHosts(8444, any()) } coAnswers {
      delay(100L)
      listOf(prodHost)
    }

    val vm = createViewModel()
    advanceUntilIdle()

    // Start discovery on Dev port (18444).
    vm.discoverHosts()
    advanceTimeBy(200L)
    coVerify(exactly = 1) { discoveryRepo.discoverHosts(18444, any()) }

    // Toggle to Prod while Dev scan is still in-flight -> must cancel Dev scan and start Prod scan.
    vm.toggleDevMode(false)
    advanceUntilIdle()

    coVerify(exactly = 1) { discoveryRepo.discoverHosts(8444, any()) }
    assertFalse(vm.uiState.value.devMode)
    assertFalse(vm.uiState.value.isDiscovering)
    assertEquals(listOf(prodHost), vm.uiState.value.hosts)
  }

  @Test
  fun connectManualParsesIpv6AndValidatesPortBeforePersisting() = runTest {
    prefsFlow.emit(AppPreferences(devMode = true))
    val vm = createViewModel()
    advanceUntilIdle()

    // Invalid ports and blank hosts must fail BEFORE persisting to DataStore or connecting.
    for (invalid in listOf("", "   ", ":18443", "192.168.1.50:", "192.168.1.50:abc", "192.168.1.50:0", "192.168.1.50:65536", "[::1]:70000", "[::1")) {
      vm.updateManualAddress(invalid)
      assertFalse("Expected '$invalid' to be rejected", vm.connectManual())
    }
    advanceUntilIdle()
    coVerify(exactly = 0) { prefsRepo.setManualAddress(any()) }
    coVerify(exactly = 0) { connectionRepo.connect(any()) }

    // Bracketed IPv6 with explicit port.
    vm.updateManualAddress("[fe80::1]:8443")
    assertTrue(vm.connectManual())
    advanceUntilIdle()
    coVerify(exactly = 1) { prefsRepo.setManualAddress("[fe80::1]:8443") }
    coVerify(exactly = 1) {
      connectionRepo.connect(
        DiscoveredHost(hostId = "", address = "fe80::1", tcpPort = 8443, source = "manual", name = "fe80::1"),
      )
    }

    // Bare IPv6 (>= 2 colons) falls back to defaultTcpPort (18443 in devMode).
    vm.updateManualAddress("2001:db8::42")
    assertTrue(vm.connectManual())
    advanceUntilIdle()
    coVerify(exactly = 1) {
      connectionRepo.connect(
        DiscoveredHost(hostId = "", address = "2001:db8::42", tcpPort = 18443, source = "manual", name = "2001:db8::42"),
      )
    }

    // Bracketed IPv6 without port falls back to defaultTcpPort.
    vm.updateManualAddress("[::1]")
    assertTrue(vm.connectManual())
    advanceUntilIdle()
    coVerify(exactly = 1) {
      connectionRepo.connect(
        DiscoveredHost(hostId = "", address = "::1", tcpPort = 18443, source = "manual", name = "::1"),
      )
    }
  }

  @Test
  fun forgetSavedHostDelegatesToSavedHostRepository() = runTest {
    prefsFlow.emit(AppPreferences(devMode = false))
    val vm = createViewModel()
    advanceUntilIdle()

    vm.forgetSavedHost("192.168.1.42", 8443)
    advanceUntilIdle()

    coVerify(exactly = 1) { savedHostRepo.removeSavedHost("192.168.1.42", 8443) }
  }

  @Test
  fun connectManualResolvesSavedHostIdForMatchingEndpoint() = runTest {
    prefsFlow.emit(AppPreferences(devMode = false))
    savedHostsFlow.value = listOf(
      SavedHost(
        hostId = "pinned-host-id-123",
        name = "Workstation",
        address = "192.168.1.50",
        tcpPort = 8443,
        source = "udp",
        lastConnectedAtMs = 1_000L,
      ),
    )

    val vm = createViewModel()
    advanceUntilIdle()

    vm.updateManualAddress("192.168.1.50:8443")
    assertTrue(vm.connectManual())
    advanceUntilIdle()

    coVerify(exactly = 1) {
      connectionRepo.connect(
        DiscoveredHost(
          hostId = "pinned-host-id-123",
          address = "192.168.1.50",
          tcpPort = 8443,
          source = "manual",
          name = "192.168.1.50",
        ),
        true,
      )
    }
  }

  @Test
  fun discoveredHostWithBlankHostIdInheritsSavedHostId() = runTest {
    prefsFlow.emit(AppPreferences(devMode = false))
    savedHostsFlow.value = listOf(
      SavedHost(
        hostId = "pinned-host-id-999",
        name = "Studio PC",
        address = "192.168.1.77",
        tcpPort = 8443,
        source = "udp",
        lastConnectedAtMs = 2_000L,
      ),
    )
    val blankDiscovered = DiscoveredHost(
      hostId = "",
      address = "192.168.1.77",
      tcpPort = 8443,
      source = "mdns",
      name = "Studio PC",
    )
    coEvery { discoveryRepo.discoverHosts(8444, any()) } returns listOf(blankDiscovered)

    val vm = createViewModel()
    advanceUntilIdle()
    vm.discoverHosts()
    advanceUntilIdle()

    assertEquals(1, vm.uiState.value.hosts.size)
    assertEquals("pinned-host-id-999", vm.uiState.value.hosts.single().hostId)
  }

  @Test
  fun connectFallsBackToDiscoveryByHostIdWhenDirectIpIsUnreachable() = runTest {
    prefsFlow.emit(AppPreferences(devMode = false))
    val staleHost = DiscoveredHost(
      hostId = "host-abc",
      address = "192.168.1.99",
      tcpPort = 8443,
      source = "saved",
      name = "Ubuntu",
    )
    val freshHost = DiscoveredHost(
      hostId = "host-abc",
      address = "10.42.0.15",
      tcpPort = 8443,
      source = "mdns",
      name = "Ubuntu",
    )
    coEvery { connectionRepo.connect(staleHost, true) } coAnswers {
      connectionFlow.value = ConnectionState.Disconnected
    }
    coEvery { discoveryRepo.discoverHosts(8444, any()) } returns listOf(freshHost)
    coEvery { connectionRepo.connect(freshHost, false) } coAnswers {
      connectionFlow.value = ConnectionState.Connected(freshHost, "host-abc")
    }

    val vm = createViewModel()
    advanceUntilIdle()
    vm.connect(staleHost)
    advanceUntilIdle()

    coVerify(exactly = 1) { connectionRepo.connect(staleHost, true) }
    coVerify(exactly = 1) { discoveryRepo.discoverHosts(8444, any()) }
    coVerify(exactly = 1) { connectionRepo.connect(freshHost, false) }
    assertEquals(ConnectionState.Connected(freshHost, "host-abc"), vm.uiState.value.connectionState)
  }

  @Test
  fun dismissPairingSheetCancelsInFlightFallbackDiscovery() = runTest {
    prefsFlow.emit(AppPreferences(devMode = false))
    val staleHost = DiscoveredHost(
      hostId = "host-abc",
      address = "192.168.1.99",
      tcpPort = 8443,
      source = "saved",
      name = "Ubuntu",
    )
    val freshHost = staleHost.copy(address = "10.42.0.15", source = "mdns")
    coEvery { connectionRepo.connect(staleHost, true) } coAnswers {
      connectionFlow.value = ConnectionState.Disconnected
    }
    coEvery { discoveryRepo.discoverHosts(8444, any()) } coAnswers {
      kotlinx.coroutines.delay(2_000L)
      listOf(freshHost)
    }

    val vm = createViewModel()
    advanceUntilIdle()
    vm.connect(staleHost)
    testScheduler.advanceTimeBy(500L)
    vm.dismissPairingSheet()
    advanceUntilIdle()

    coVerify(exactly = 0) { connectionRepo.connect(freshHost, any()) }
    assertFalse(vm.uiState.value.showPairingSheet)
  }

  @Test
  fun backgroundConnectingDoesNotAutoOpenPairingSheet() = runTest {
    prefsFlow.emit(AppPreferences(devMode = false))
    val vm = createViewModel()
    advanceUntilIdle()

    val host = DiscoveredHost("host-1", "192.168.1.10", 8443, "saved", "Ubuntu")
    connectionFlow.value = ConnectionState.Connecting(host)
    advanceUntilIdle()

    assertFalse(vm.uiState.value.showPairingSheet)

    // PendingApproval must still open the sheet so the user knows to approve on Ubuntu.
    connectionFlow.value = ConnectionState.PendingApproval(host, "host-1")
    advanceUntilIdle()
    assertTrue(vm.uiState.value.showPairingSheet)
  }

  @Test
  fun parseManualHostAddressRejectsOverlongWhitespaceAndInvalidHostnames() {
    assertEquals(
      ManualAddressParseResult.Valid("192.168.1.50", 8443),
      parseManualHostAddress("192.168.1.50", 8443),
    )
    assertEquals(
      ManualAddressParseResult.Valid("ubuntu-desk.local", 18443),
      parseManualHostAddress("ubuntu-desk.local:18443", 8443),
    )
    assertEquals(
      ManualAddressParseResult.Valid("::1", 8443),
      parseManualHostAddress("[::1]:8443", 18443),
    )

    assertTrue(parseManualHostAddress("a".repeat(254), 8443) is ManualAddressParseResult.Invalid)
    assertTrue(parseManualHostAddress("192.168.1.10 bad", 8443) is ManualAddressParseResult.Invalid)
    assertTrue(parseManualHostAddress("host\nname", 8443) is ManualAddressParseResult.Invalid)
    assertTrue(parseManualHostAddress("-badhost.local", 8443) is ManualAddressParseResult.Invalid)
    assertTrue(parseManualHostAddress("bad..host", 8443) is ManualAddressParseResult.Invalid)
    assertTrue(parseManualHostAddress("host/path", 8443) is ManualAddressParseResult.Invalid)
  }

  @Test
  fun forgetSavedHostDisconnectsWhenEndpointIsActive() = runTest {
    prefsFlow.emit(AppPreferences(devMode = false))
    val activeHost = DiscoveredHost("host-1", "192.168.1.10", 8443, "saved", "Ubuntu")
    connectionFlow.value = ConnectionState.Connected(activeHost, "host-1")

    val vm = createViewModel()
    advanceUntilIdle()

    // Forgetting a different saved host must not disconnect the active session.
    vm.forgetSavedHost("192.168.1.99", 8443)
    advanceUntilIdle()
    coVerify(exactly = 0) { connectionRepo.disconnect() }
    coVerify(exactly = 1) { savedHostRepo.removeSavedHost("192.168.1.99", 8443) }

    // Forgetting the active endpoint must mark manual disconnect, remove the saved host, then disconnect.
    vm.forgetSavedHost("192.168.1.10", 8443)
    advanceUntilIdle()
    verify(exactly = 1) { connectionRepo.markManualDisconnect() }
    coVerifyOrder {
      prefsRepo.setManualDisconnect(true)
      savedHostRepo.removeSavedHost("192.168.1.10", 8443)
      connectionRepo.disconnect()
    }
  }
}
