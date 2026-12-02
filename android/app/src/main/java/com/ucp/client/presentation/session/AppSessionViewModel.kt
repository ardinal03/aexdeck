package com.ucp.client.presentation.session

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.MacroRepository
import com.ucp.client.domain.repository.PreferencesRepository
import com.ucp.client.domain.repository.SavedHostRepository
import com.ucp.client.domain.usecase.ConnectHostUseCase
import com.ucp.client.domain.usecase.HandleHostWakeUseCase
import com.ucp.client.domain.usecase.ObserveHostWakeRequestsUseCase
import com.ucp.client.service.UcpConnectionService
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber

@HiltViewModel
class AppSessionViewModel @Inject constructor(
  @ApplicationContext private val appContext: Context,
  private val connectionRepository: ConnectionRepository,
  private val macroRepository: MacroRepository,
  private val preferencesRepository: PreferencesRepository,
  private val savedHostRepository: SavedHostRepository,
  private val observeHostWakeRequestsUseCase: ObserveHostWakeRequestsUseCase,
  private val handleHostWakeUseCase: HandleHostWakeUseCase,
  private val connectHostUseCase: ConnectHostUseCase,
) : ViewModel(), DefaultLifecycleObserver {

  val connectionState: StateFlow<ConnectionState> = connectionRepository.connectionState

  private val _isReady = MutableStateFlow(false)
  val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

  private var wakeListenerJob: Job? = null
  private var autoReconnectAllowed = false

  init {
    ProcessLifecycleOwner.get().lifecycle.addObserver(this)

    // Preload initial preferences & default Room tiles before releasing SplashScreen.
    viewModelScope.launch {
      runCatching {
        preferencesRepository.preferences.first()
        macroRepository.ensureDefaultTiles()
      }
      _isReady.value = true
    }

    // Bind Connected-only Foreground Service + SavedHost persistence to ConnectionState.
    viewModelScope.launch {
      connectionRepository.connectionState.collect { state ->
        when (state) {
          is ConnectionState.Connected -> {
            autoReconnectAllowed = true
            UcpConnectionService.start(appContext, state.host.name)
            savedHostRepository.saveConnectedHost(state.host, state.hostId)
            macroRepository.refreshVolume()
          }
          ConnectionState.Disconnected -> {
            UcpConnectionService.stop(appContext)
          }
          is ConnectionState.Error -> {
            UcpConnectionService.stop(appContext)
          }
          is ConnectionState.Connecting, is ConnectionState.PendingApproval -> Unit
        }
      }
    }

    // Keep UDP host-wake listener synced with dev/prod port preference.
    viewModelScope.launch {
      preferencesRepository.preferences
        .map { it.udpDiscoveryPort }
        .distinctUntilChanged()
        .collect { udpPort ->
          startWakeListener(udpPort)
        }
    }

    // Trigger lightweight smart auto-reconnect when Wi-Fi/LAN recovers after an unexpected drop.
    viewModelScope.launch {
      connectionRepository.isLocalNetworkAvailable.collect { available ->
        if (available && autoReconnectAllowed && connectionState.value is ConnectionState.Disconnected) {
          attemptSmartReconnect("network_recovered")
        }
      }
    }
  }

  override fun onStart(owner: LifecycleOwner) {
    // App returned to foreground: gently reconnect if previously connected and Wi-Fi is available.
    if (autoReconnectAllowed &&
      connectionState.value is ConnectionState.Disconnected &&
      connectionRepository.isLocalNetworkAvailable.value
    ) {
      attemptSmartReconnect("foreground_resume")
    }
  }

  fun markManualDisconnect() {
    autoReconnectAllowed = false
  }

  private fun attemptSmartReconnect(reason: String) {
    viewModelScope.launch {
      val recent = savedHostRepository.getMostRecentHost() ?: return@launch
      if (connectionState.value !is ConnectionState.Disconnected) return@launch
      Timber.d("Smart auto-reconnect (%s) -> %s:%d", reason, recent.address, recent.tcpPort)
      connectHostUseCase(recent.toDiscoveredHost())
    }
  }

  private fun startWakeListener(udpPort: Int) {
    wakeListenerJob?.cancel()
    wakeListenerJob = viewModelScope.launch {
      observeHostWakeRequestsUseCase(udpPort).collect { host ->
        Timber.d("Received host wake request from %s:%d", host.address, host.tcpPort)
        handleHostWakeUseCase(host)
      }
    }
  }

  override fun onCleared() {
    ProcessLifecycleOwner.get().lifecycle.removeObserver(this)
    super.onCleared()
  }
}
