package com.aexdeck.client.presentation.pairing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aexdeck.client.BuildConfig
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DeviceIdentity
import com.aexdeck.client.domain.model.DiscoveredHost
import com.aexdeck.client.domain.model.SavedHost
import com.aexdeck.client.domain.repository.ConnectionRepository
import com.aexdeck.client.domain.repository.PreferencesRepository
import com.aexdeck.client.domain.repository.SavedHostRepository
import com.aexdeck.client.domain.usecase.ConnectHostUseCase
import com.aexdeck.client.domain.usecase.DisconnectHostUseCase
import com.aexdeck.client.domain.usecase.DiscoverHostsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PairingUiState(
  val identity: DeviceIdentity? = null,
  val devMode: Boolean = BuildConfig.DEBUG,
  val isLocalNetworkAvailable: Boolean = true,
  val isDiscovering: Boolean = false,
  val hosts: ImmutableList<DiscoveredHost> = persistentListOf(),
  val savedHosts: ImmutableList<SavedHost> = persistentListOf(),
  val connectionState: ConnectionState = ConnectionState.Disconnected,
  val selectedHost: DiscoveredHost? = null,
  val showPairingSheet: Boolean = false,
  val manualAddress: String = "",
  val lastMessage: String = "Ready to scan nearby Ubuntu hosts",
) {
  val udpDiscoveryPort: Int get() = if (devMode) 18444 else 8444
  val defaultTcpPort: Int get() = if (devMode) 18443 else 8443
}

@HiltViewModel
class PairingViewModel @Inject constructor(
  private val connectionRepository: ConnectionRepository,
  private val preferencesRepository: PreferencesRepository,
  private val savedHostRepository: SavedHostRepository,
  private val discoverHostsUseCase: DiscoverHostsUseCase,
  private val connectHostUseCase: ConnectHostUseCase,
  private val disconnectHostUseCase: DisconnectHostUseCase,
) : ViewModel() {

  private val _uiState = MutableStateFlow(
    PairingUiState(
      identity = connectionRepository.getDeviceIdentity(),
      isLocalNetworkAvailable = connectionRepository.isLocalNetworkAvailable.value,
      connectionState = connectionRepository.connectionState.value,
    ),
  )
  val uiState: StateFlow<PairingUiState> = _uiState.asStateFlow()

  private var discoveryJob: Job? = null
  private var connectJob: Job? = null
  private var hasLoadedPreferences: Boolean = false
  @Volatile private var userInitiatedConnect: Boolean = false
  @Volatile private var fallbackInProgress: Boolean = false

  init {
    viewModelScope.launch {
      preferencesRepository.preferences.collect { prefs ->
        hasLoadedPreferences = true
        _uiState.update { current ->
          current.copy(
            devMode = prefs.devMode,
            manualAddress = if (current.manualAddress.isEmpty()) prefs.manualAddress else current.manualAddress,
          )
        }
      }
    }

    viewModelScope.launch {
      savedHostRepository.observeSavedHosts().collect { saved ->
        _uiState.update { current ->
          current.copy(
            savedHosts = saved.toImmutableList(),
            hosts = enrichDiscoveredHostsWithSavedIds(current.hosts, saved).toImmutableList(),
          )
        }
      }
    }

    viewModelScope.launch {
      connectionRepository.isLocalNetworkAvailable.collect { available ->
        _uiState.update { current ->
          current.copy(
            isLocalNetworkAvailable = available,
            lastMessage = if (!available) {
              "Connect to Wi-Fi or local LAN to discover Ubuntu"
            } else {
              current.lastMessage
            },
          )
        }
      }
    }

    viewModelScope.launch {
      connectionRepository.localNetworkChanges
        .drop(1)
        .collectLatest {
          delay(NETWORK_SWITCH_RESCAN_DEBOUNCE_MS)
          if (_uiState.value.isLocalNetworkAvailable) {
            discoverHosts(forceRestart = true)
          }
        }
    }

    viewModelScope.launch {
      connectionRepository.connectionState.collect { state ->
        _uiState.update { current ->
          val selectedForFallback = current.selectedHost
          val effectiveState = if (
            fallbackInProgress && state is ConnectionState.Disconnected && selectedForFallback != null
          ) {
            ConnectionState.Connecting(selectedForFallback)
          } else {
            state
          }
          if (state is ConnectionState.Connected || (state is ConnectionState.Disconnected && !fallbackInProgress)) {
            userInitiatedConnect = false
          }
          val nextSelected = when (effectiveState) {
            is ConnectionState.Connecting -> effectiveState.host
            is ConnectionState.PendingApproval -> effectiveState.host
            is ConnectionState.Connected -> effectiveState.host
            else -> current.selectedHost
          }
          val nextShowSheet = when (effectiveState) {
            is ConnectionState.PendingApproval -> true
            is ConnectionState.Connecting,
            is ConnectionState.Error,
            -> userInitiatedConnect || current.showPairingSheet
            ConnectionState.Disconnected -> false
            is ConnectionState.Connected -> current.showPairingSheet
          }
          val nextMsg = when (effectiveState) {
            is ConnectionState.Connected -> "Connected to ${effectiveState.host.name}"
            is ConnectionState.PendingApproval -> "Waiting for approval on Ubuntu"
            is ConnectionState.Error -> effectiveState.message
            else -> current.lastMessage
          }
          current.copy(
            connectionState = effectiveState,
            selectedHost = nextSelected,
            showPairingSheet = nextShowSheet,
            lastMessage = nextMsg,
          )
        }
      }
    }
  }

  fun toggleDevMode(enabled: Boolean) {
    hasLoadedPreferences = true
    discoveryJob?.cancel()
    discoveryJob = null
    viewModelScope.launch {
      preferencesRepository.setDevMode(enabled)
      _uiState.update {
        it.copy(
          devMode = enabled,
          isDiscovering = false,
          lastMessage = if (enabled) {
            "Switched to Dev ports (18443/18444)"
          } else {
            "Switched to Prod ports (8443/8444)"
          },
        )
      }
      discoverHosts(forceRestart = true)
    }
  }

  fun updateManualAddress(value: String) {
    _uiState.update { it.copy(manualAddress = value) }
  }

  fun discoverHosts() {
    discoverHosts(forceRestart = false)
  }

  fun discoverHosts(forceRestart: Boolean) {
    if (forceRestart) {
      discoveryJob?.cancel()
      discoveryJob = null
    } else if (discoveryJob?.isActive == true || _uiState.value.isDiscovering) {
      return
    }
    if (!_uiState.value.isLocalNetworkAvailable) {
      _uiState.update { it.copy(isDiscovering = false, lastMessage = "Connect to Wi-Fi or local LAN to scan") }
      return
    }
    discoveryJob = viewModelScope.launch {
      _uiState.update {
        it.copy(
          isDiscovering = true,
          lastMessage = "Scanning nearby Ubuntu hosts...",
        )
      }
      try {
        if (!hasLoadedPreferences) {
          val prefs = preferencesRepository.preferences.first()
          hasLoadedPreferences = true
          _uiState.update { current ->
            current.copy(
              devMode = prefs.devMode,
              manualAddress = if (current.manualAddress.isEmpty()) prefs.manualAddress else current.manualAddress,
            )
          }
        }
        val udpPort = _uiState.value.udpDiscoveryPort
        val hosts = runCatching { discoverHostsUseCase(udpPort) }
          .onFailure { err -> if (err is CancellationException) throw err }
          .getOrDefault(emptyList())
        _uiState.update { current ->
          val enriched = enrichDiscoveredHostsWithSavedIds(hosts, current.savedHosts)
          current.copy(
            isDiscovering = false,
            hosts = enriched.toImmutableList(),
            lastMessage = if (enriched.isEmpty()) {
              "No Ubuntu hosts found on local network"
            } else {
              "${enriched.size} Ubuntu host${if (enriched.size == 1) "" else "s"} nearby"
            },
          )
        }
      } finally {
        if (discoveryJob === coroutineContext[Job]) {
          discoveryJob = null
        }
      }
    }
  }

  fun connect(host: DiscoveredHost) {
    val resolvedHost = if (host.hostId.isNotBlank()) {
      host
    } else {
      val savedId = findSavedHostId(host.address, host.tcpPort, _uiState.value.savedHosts)
      if (savedId.isNotEmpty()) host.copy(hostId = savedId) else host
    }
    connectJob?.cancel()
    userInitiatedConnect = true
    fallbackInProgress = resolvedHost.hostId.isNotBlank()
    connectJob = viewModelScope.launch {
      try {
        _uiState.update {
          it.copy(
            selectedHost = resolvedHost,
            connectionState = ConnectionState.Connecting(resolvedHost),
            showPairingSheet = true,
            lastMessage = "Connecting to ${resolvedHost.name}...",
          )
        }
        if (resolvedHost.hostId.isNotBlank()) {
          connectHostUseCase(resolvedHost, suppressUnreachableError = true)
          if (connectionRepository.connectionState.value is ConnectionState.Disconnected) {
            _uiState.update {
              it.copy(lastMessage = "Looking up ${resolvedHost.name} on current Wi-Fi...")
            }
            val udpPort = _uiState.value.udpDiscoveryPort
            val discovered = runCatching { discoverHostsUseCase(udpPort) }
              .onFailure { err -> if (err is CancellationException) throw err }
              .getOrDefault(emptyList())
              .firstOrNull { it.hostId == resolvedHost.hostId }
            fallbackInProgress = false
            if (discovered != null) {
              _uiState.update { it.copy(selectedHost = discovered) }
              connectHostUseCase(discovered, suppressUnreachableError = false)
            } else {
              connectionRepository.promoteSuppressedError()
              if (connectionRepository.connectionState.value is ConnectionState.Disconnected) {
                userInitiatedConnect = false
                _uiState.update {
                  it.copy(
                    connectionState = ConnectionState.Disconnected,
                    showPairingSheet = false,
                  )
                }
              }
            }
          } else {
            fallbackInProgress = false
          }
        } else {
          connectHostUseCase(resolvedHost, suppressUnreachableError = false)
        }
      } finally {
        if (connectJob === coroutineContext[Job]) {
          fallbackInProgress = false
          connectJob = null
        }
      }
    }
  }

  fun connectManual(): Boolean {
    val raw = _uiState.value.manualAddress.trim()
    when (val parsed = parseManualHostAddress(raw, _uiState.value.defaultTcpPort)) {
      is ManualAddressParseResult.Invalid -> {
        _uiState.update { it.copy(lastMessage = parsed.errorMessage) }
        return false
      }
      is ManualAddressParseResult.Valid -> {
        viewModelScope.launch {
          preferencesRepository.setManualAddress(raw)
        }
        val expectedHostId = findSavedHostId(parsed.address, parsed.port, _uiState.value.savedHosts)
        connect(
          DiscoveredHost(
            hostId = expectedHostId,
            address = parsed.address,
            tcpPort = parsed.port,
            source = "manual",
            name = parsed.address,
          ),
        )
        return true
      }
    }
  }

  private fun findSavedHostId(
    address: String,
    tcpPort: Int,
    savedHosts: List<SavedHost>,
  ): String = savedHosts
    .firstOrNull { saved ->
      saved.address.equals(address, ignoreCase = true) && saved.tcpPort == tcpPort
    }
    ?.hostId
    ?.trim()
    .orEmpty()

  private fun enrichDiscoveredHostsWithSavedIds(
    discovered: List<DiscoveredHost>,
    savedHosts: List<SavedHost>,
  ): List<DiscoveredHost> {
    if (discovered.isEmpty() || savedHosts.isEmpty()) return discovered
    val savedByEndpoint = savedHosts
      .filter { it.hostId.isNotBlank() }
      .associateBy { "${it.address.lowercase()}:${it.tcpPort}" }
    if (savedByEndpoint.isEmpty()) return discovered
    return discovered.map { host ->
      if (host.hostId.isNotBlank()) {
        host
      } else {
        val savedId = savedByEndpoint["${host.address.lowercase()}:${host.tcpPort}"]?.hostId?.trim()
        if (!savedId.isNullOrEmpty()) host.copy(hostId = savedId) else host
      }
    }
  }

  fun retryLastConnection() {
    val host = _uiState.value.selectedHost ?: return
    connect(host)
  }

  fun dismissPairingSheet() {
    val current = _uiState.value.connectionState
    if (current is ConnectionState.Connecting || current is ConnectionState.PendingApproval || fallbackInProgress) {
      disconnect()
    } else {
      connectJob?.cancel()
      connectJob = null
      userInitiatedConnect = false
      fallbackInProgress = false
      _uiState.update { it.copy(showPairingSheet = false) }
    }
  }

  fun forgetSavedHost(address: String, tcpPort: Int) {
    val activeHost = when (val state = _uiState.value.connectionState) {
      is ConnectionState.Connected -> state.host
      is ConnectionState.Connecting -> state.host
      is ConnectionState.PendingApproval -> state.host
      else -> null
    }
    val matchesActive = activeHost != null &&
      activeHost.address.equals(address, ignoreCase = true) &&
      activeHost.tcpPort == tcpPort
    if (matchesActive) {
      connectionRepository.markManualDisconnect()
      connectJob?.cancel()
      connectJob = null
      userInitiatedConnect = false
      fallbackInProgress = false
    }
    viewModelScope.launch {
      if (matchesActive) {
        preferencesRepository.setManualDisconnect(true)
      }
      savedHostRepository.removeSavedHost(address, tcpPort)
      if (matchesActive) {
        disconnectHostUseCase()
        _uiState.update {
          it.copy(
            connectionState = ConnectionState.Disconnected,
            showPairingSheet = false,
            lastMessage = "Disconnected",
          )
        }
      }
    }
  }

  fun disconnect() {
    connectJob?.cancel()
    connectJob = null
    userInitiatedConnect = false
    fallbackInProgress = false
    viewModelScope.launch {
      disconnectHostUseCase()
      _uiState.update {
        it.copy(
          connectionState = ConnectionState.Disconnected,
          showPairingSheet = false,
          lastMessage = "Disconnected",
        )
      }
    }
  }

  private companion object {
    const val NETWORK_SWITCH_RESCAN_DEBOUNCE_MS = 400L
  }
}

internal sealed interface ManualAddressParseResult {
  data class Valid(val address: String, val port: Int) : ManualAddressParseResult
  data class Invalid(val errorMessage: String) : ManualAddressParseResult
}

internal const val MAX_MANUAL_ADDRESS_LENGTH = 253

internal fun parseManualHostAddress(raw: String, defaultPort: Int): ManualAddressParseResult {
  val trimmed = raw.trim()
  if (trimmed.isEmpty()) {
    return ManualAddressParseResult.Invalid("Enter host IP (or IP:port)")
  }
  if (trimmed.length > MAX_MANUAL_ADDRESS_LENGTH || trimmed.any { it.isWhitespace() || it.isISOControl() }) {
    return ManualAddressParseResult.Invalid("Enter a valid IP or hostname")
  }

  val address: String
  val explicitPortText: String?
  var isBracketedIpv6 = false

  if (trimmed.startsWith("[")) {
    isBracketedIpv6 = true
    val closeIdx = trimmed.indexOf(']')
    if (closeIdx <= 1) {
      return ManualAddressParseResult.Invalid("Invalid IPv6 address format")
    }
    address = trimmed.substring(1, closeIdx)
    val remainder = trimmed.substring(closeIdx + 1)
    explicitPortText = when {
      remainder.isEmpty() -> null
      remainder.startsWith(":") -> remainder.substring(1)
      else -> return ManualAddressParseResult.Invalid("Invalid host or port format")
    }
  } else {
    val colonCount = trimmed.count { it == ':' }
    when {
      colonCount == 0 -> {
        address = trimmed
        explicitPortText = null
      }
      colonCount == 1 -> {
        val idx = trimmed.indexOf(':')
        address = trimmed.substring(0, idx)
        explicitPortText = trimmed.substring(idx + 1)
      }
      else -> {
        address = trimmed
        explicitPortText = null
      }
    }
  }

  if (address.isBlank()) {
    return ManualAddressParseResult.Invalid("Enter host IP (or IP:port)")
  }
  if (!isValidHostAddress(address, isBracketedIpv6)) {
    return ManualAddressParseResult.Invalid("Enter a valid IP or hostname")
  }

  val port = if (explicitPortText == null) {
    defaultPort
  } else {
    val parsedPort = explicitPortText.toIntOrNull()
    if (parsedPort == null || parsedPort !in 1..65535) {
      return ManualAddressParseResult.Invalid("Port must be a number between 1 and 65535")
    }
    parsedPort
  }

  return ManualAddressParseResult.Valid(address = address, port = port)
}

private fun isValidHostAddress(address: String, isBracketedIpv6: Boolean): Boolean {
  if (address.length > MAX_MANUAL_ADDRESS_LENGTH) return false
  val isIpv6Candidate = isBracketedIpv6 || address.contains(':')
  if (isIpv6Candidate) {
    return address.contains(':') &&
      address.all { ch -> ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F' || ch == ':' || ch == '.' }
  }
  val labels = address.split('.')
  if (labels.any { it.isEmpty() || it.length > 63 }) return false
  return labels.all { label ->
    !label.startsWith('-') &&
      !label.endsWith('-') &&
      label.all { ch -> ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '-' }
  }
}
