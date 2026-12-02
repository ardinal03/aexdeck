package com.ucp.client.presentation.connection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DeviceIdentity
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.usecase.ConnectHostUseCase
import com.ucp.client.domain.usecase.DisconnectHostUseCase
import com.ucp.client.domain.usecase.DiscoverHostsUseCase
import com.ucp.client.domain.usecase.HandleHostWakeUseCase
import com.ucp.client.domain.usecase.ObserveHostWakeRequestsUseCase
import com.ucp.client.domain.usecase.PingHostUseCase
import com.ucp.client.domain.usecase.SendMacroUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ConnectionUiState(
  val identity: DeviceIdentity? = null,
  val devMode: Boolean = true,
  val isDiscovering: Boolean = false,
  val hosts: List<DiscoveredHost> = emptyList(),
  val connectionState: ConnectionState = ConnectionState.Disconnected,
  val manualAddress: String = "",
  val lastMessage: String = "Ready",
) {
  val udpDiscoveryPort: Int get() = if (devMode) 18444 else 8444
  val defaultTcpPort: Int get() = if (devMode) 18443 else 8443
}

@HiltViewModel
class ConnectionViewModel @Inject constructor(
  private val connectionRepository: ConnectionRepository,
  private val discoverHostsUseCase: DiscoverHostsUseCase,
  private val observeHostWakeRequestsUseCase: ObserveHostWakeRequestsUseCase,
  private val connectHostUseCase: ConnectHostUseCase,
  private val handleHostWakeUseCase: HandleHostWakeUseCase,
  private val disconnectHostUseCase: DisconnectHostUseCase,
  private val pingHostUseCase: PingHostUseCase,
  private val sendMacroUseCase: SendMacroUseCase,
) : ViewModel() {
  private val _uiState = MutableStateFlow(
    ConnectionUiState(identity = connectionRepository.getDeviceIdentity()),
  )
  val uiState: StateFlow<ConnectionUiState> = _uiState.asStateFlow()

  private var wakeListenerJob: Job? = null

  init {
    viewModelScope.launch {
      connectionRepository.connectionState.collect { state ->
        _uiState.update { it.copy(connectionState = state) }
      }
    }
    startWakeListener(_uiState.value.udpDiscoveryPort)
  }

  private fun startWakeListener(udpPort: Int) {
    wakeListenerJob?.cancel()
    wakeListenerJob = viewModelScope.launch {
      observeHostWakeRequestsUseCase(udpPort).collect { host ->
        val initiated = handleHostWakeUseCase(host)
        if (initiated) {
          _uiState.update {
            it.copy(lastMessage = "Host requested connection (${host.address}:${host.tcpPort})")
          }
        }
      }
    }
  }

  fun toggleDevMode(enabled: Boolean) {
    _uiState.update {
      it.copy(
        devMode = enabled,
        lastMessage = if (enabled) "Switched to Dev ports (18443/18444)" else "Switched to Prod ports (8443/8444)",
      )
    }
    startWakeListener(_uiState.value.udpDiscoveryPort)
  }

  fun updateManualAddress(value: String) {
    _uiState.update { it.copy(manualAddress = value) }
  }

  fun discoverHosts() {
    if (_uiState.value.isDiscovering) return
    val udpPort = _uiState.value.udpDiscoveryPort
    viewModelScope.launch {
      _uiState.update { it.copy(isDiscovering = true, lastMessage = "Discovering via mDNS + UDP:$udpPort...") }
      val hosts = runCatching { discoverHostsUseCase(udpPort) }.getOrDefault(emptyList())
      _uiState.update {
        it.copy(
          isDiscovering = false,
          hosts = hosts,
          lastMessage = if (hosts.isEmpty()) "No Ubuntu host found" else "Found ${hosts.size} host(s)",
        )
      }
    }
  }

  fun connect(host: DiscoveredHost) {
    viewModelScope.launch {
      _uiState.update { it.copy(lastMessage = "Connecting to ${host.address}:${host.tcpPort}...") }
      connectHostUseCase(host)
    }
  }

  fun connectManual() {
    val raw = _uiState.value.manualAddress.trim()
    if (raw.isBlank()) {
      _uiState.update { it.copy(lastMessage = "Enter host IP (or IP:port)") }
      return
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
      ),
    )
  }

  fun disconnect() {
    viewModelScope.launch {
      disconnectHostUseCase()
      _uiState.update { it.copy(lastMessage = "Disconnected") }
    }
  }

  fun ping() {
    viewModelScope.launch {
      val result = pingHostUseCase()
      _uiState.update {
        it.copy(
          lastMessage = result.fold(
            onSuccess = { rttMs -> "Pong received (${rttMs} ms)" },
            onFailure = { err -> "Ping failed: ${err.message}" },
          ),
        )
      }
    }
  }

  fun sendLockScreenMacro() {
    viewModelScope.launch {
      val res = sendMacroUseCase(macroId = "test-lock-1", action = "lock_screen")
      _uiState.update {
        it.copy(
          lastMessage = if (res.success) {
            "Macro OK: ${res.output.ifBlank { "lock_screen" }}"
          } else {
            "Macro failed: ${res.error}"
          },
        )
      }
    }
  }
}
