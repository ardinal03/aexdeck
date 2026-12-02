package com.ucp.client.presentation.pairing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DeviceIdentity
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.model.SavedHost
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.PreferencesRepository
import com.ucp.client.domain.repository.SavedHostRepository
import com.ucp.client.domain.usecase.ConnectHostUseCase
import com.ucp.client.domain.usecase.DisconnectHostUseCase
import com.ucp.client.domain.usecase.DiscoverHostsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PairingUiState(
  val identity: DeviceIdentity? = null,
  val devMode: Boolean = true,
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

  init {
    viewModelScope.launch {
      preferencesRepository.preferences.collect { prefs ->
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
        _uiState.update { it.copy(savedHosts = saved.toImmutableList()) }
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
      connectionRepository.connectionState.collect { state ->
        _uiState.update { current ->
          val nextSelected = when (state) {
            is ConnectionState.Connecting -> state.host
            is ConnectionState.PendingApproval -> state.host
            is ConnectionState.Connected -> state.host
            else -> current.selectedHost
          }
          val nextShowSheet = when (state) {
            is ConnectionState.Connecting,
            is ConnectionState.PendingApproval,
            is ConnectionState.Error,
            -> true
            ConnectionState.Disconnected -> false
            is ConnectionState.Connected -> current.showPairingSheet
          }
          val nextMsg = when (state) {
            is ConnectionState.Connected -> "Connected to ${state.host.name}"
            is ConnectionState.PendingApproval -> "Waiting for approval on Ubuntu"
            is ConnectionState.Error -> state.message
            else -> current.lastMessage
          }
          current.copy(
            connectionState = state,
            selectedHost = nextSelected,
            showPairingSheet = nextShowSheet,
            lastMessage = nextMsg,
          )
        }
      }
    }
  }

  fun toggleDevMode(enabled: Boolean) {
    viewModelScope.launch {
      preferencesRepository.setDevMode(enabled)
      _uiState.update {
        it.copy(
          devMode = enabled,
          lastMessage = if (enabled) {
            "Switched to Dev ports (18443/18444)"
          } else {
            "Switched to Prod ports (8443/8444)"
          },
        )
      }
      discoverHosts()
    }
  }

  fun updateManualAddress(value: String) {
    _uiState.update { it.copy(manualAddress = value) }
  }

  fun discoverHosts() {
    if (_uiState.value.isDiscovering) return
    if (!_uiState.value.isLocalNetworkAvailable) {
      _uiState.update { it.copy(lastMessage = "Connect to Wi-Fi or local LAN to scan") }
      return
    }
    val udpPort = _uiState.value.udpDiscoveryPort
    viewModelScope.launch {
      _uiState.update {
        it.copy(
          isDiscovering = true,
          lastMessage = "Scanning nearby Ubuntu hosts...",
        )
      }
      val hosts = runCatching { discoverHostsUseCase(udpPort) }.getOrDefault(emptyList())
      _uiState.update {
        it.copy(
          isDiscovering = false,
          hosts = hosts.toImmutableList(),
          lastMessage = if (hosts.isEmpty()) {
            "No Ubuntu hosts found on local network"
          } else {
            "${hosts.size} Ubuntu host${if (hosts.size == 1) "" else "s"} nearby"
          },
        )
      }
    }
  }

  fun connect(host: DiscoveredHost) {
    viewModelScope.launch {
      _uiState.update {
        it.copy(
          selectedHost = host,
          showPairingSheet = true,
          lastMessage = "Connecting to ${host.name}...",
        )
      }
      connectHostUseCase(host)
    }
  }

  fun connectManual(): Boolean {
    val raw = _uiState.value.manualAddress.trim()
    if (raw.isBlank()) {
      _uiState.update { it.copy(lastMessage = "Enter host IP (or IP:port)") }
      return false
    }
    viewModelScope.launch {
      preferencesRepository.setManualAddress(raw)
    }
    val parts = raw.split(":")
    val address = parts[0].trim()
    val port = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: _uiState.value.defaultTcpPort
    connect(
      DiscoveredHost(
        hostId = "",
        address = address,
        tcpPort = port,
        source = "manual",
        name = address,
      ),
    )
    return true
  }

  fun retryLastConnection() {
    val host = _uiState.value.selectedHost ?: return
    connect(host)
  }

  fun dismissPairingSheet() {
    val current = _uiState.value.connectionState
    if (current is ConnectionState.Connecting || current is ConnectionState.PendingApproval) {
      disconnect()
    } else {
      _uiState.update { it.copy(showPairingSheet = false) }
    }
  }

  fun disconnect() {
    viewModelScope.launch {
      disconnectHostUseCase()
      _uiState.update {
        it.copy(
          showPairingSheet = false,
          lastMessage = "Disconnected",
        )
      }
    }
  }
}
