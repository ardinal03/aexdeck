package com.aexdeck.client.presentation.session

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aexdeck.client.data.protocol.AexDeckProtocol
import com.aexdeck.client.domain.model.AppPreferences
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.model.ReconnectingState
import com.aexdeck.client.domain.repository.AppsRepository
import com.aexdeck.client.domain.repository.ConnectionRepository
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
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

@HiltViewModel
class AppSessionViewModel @Inject constructor(
  @ApplicationContext private val appContext: Context,
  private val connectionRepository: ConnectionRepository,
  private val macroRepository: MacroRepository,
  private val appsRepository: AppsRepository,
  private val webLinksRepository: WebLinksRepository,
  private val notificationMirrorRepository: NotificationMirrorRepository,
  private val preferencesRepository: PreferencesRepository,
  private val savedHostRepository: SavedHostRepository,
  private val observeHostWakeRequestsUseCase: ObserveHostWakeRequestsUseCase,
  private val handleHostWakeUseCase: HandleHostWakeUseCase,
  private val connectHostUseCase: ConnectHostUseCase,
  private val discoverHostsUseCase: DiscoverHostsUseCase,
) : ViewModel(), DefaultLifecycleObserver {

  val connectionState: StateFlow<ConnectionState> = connectionRepository.connectionState
  val extensionsState: StateFlow<HostExtensionsState> = connectionRepository.extensionsState

  val preferences: StateFlow<AppPreferences> = preferencesRepository.preferences
    .catch { emit(AppPreferences()) }
    .stateIn(
      scope = viewModelScope,
      started = SharingStarted.Eagerly,
      initialValue = AppPreferences(),
    )

  private val _isReady = MutableStateFlow(false)
  val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

  private val _reconnectingState = MutableStateFlow(ReconnectingState())
  val reconnectingState: StateFlow<ReconnectingState> = _reconnectingState.asStateFlow()

  private var wakeListenerJob: Job? = null
  private var smartReconnectJob: Job? = null
  private var lastConnectedHostId: String? = null

  @Volatile
  private var manualDisconnectFlag: Boolean = false
  private var previousConnectionState: ConnectionState = connectionRepository.connectionState.value

  init {
    ProcessLifecycleOwner.get().lifecycle.addObserver(this)

    // Preload initial preferences & default Room tiles before releasing SplashScreen.
    viewModelScope.launch {
      val initialPrefs = runCatching {
        val prefs = preferencesRepository.preferences.first()
        macroRepository.ensureDefaultTiles()
        prefs
      }.getOrNull()
      if (initialPrefs != null && connectionState.value !is ConnectionState.Connected) {
        manualDisconnectFlag = initialPrefs.manualDisconnect
      }
      _isReady.value = true
      if (initialPrefs != null &&
        !initialPrefs.manualDisconnect &&
        connectionRepository.isLocalNetworkAvailable.value &&
        connectionState.value is ConnectionState.Disconnected
      ) {
        startAutoReconnectLoop("app_launch")
      }
    }

    // Keep manualDisconnectFlag synced with external disconnect triggers (e.g., FGS notification).
    viewModelScope.launch {
      preferencesRepository.preferences
        .map { it.manualDisconnect }
        .distinctUntilChanged()
        .collect { manualDisconnect ->
          manualDisconnectFlag = manualDisconnect
          if (manualDisconnect) {
            smartReconnectJob?.cancel()
            smartReconnectJob = null
            _reconnectingState.value = ReconnectingState()
          }
        }
    }

    // Bind Connected-only Foreground Service, SavedHost persistence, and drop-recovery auto-reconnect.
    viewModelScope.launch {
      connectionRepository.connectionState.collect { state ->
        val wasConnected = previousConnectionState is ConnectionState.Connected
        previousConnectionState = state
        when (state) {
          is ConnectionState.Connected -> {
            smartReconnectJob?.cancel()
            smartReconnectJob = null
            _reconnectingState.value = ReconnectingState()
            val persistedManualDisconnect = runCatching {
              preferencesRepository.preferences.first().manualDisconnect
            }.onFailure { if (it is CancellationException) throw it }.getOrDefault(false)
            if (manualDisconnectFlag || preferences.value.manualDisconnect || persistedManualDisconnect) {
              manualDisconnectFlag = false
              try {
                preferencesRepository.setManualDisconnect(false)
              } catch (e: CancellationException) {
                throw e
              } catch (e: Exception) {
                Timber.w(e, "Failed to clear manualDisconnect preference")
              }
            }
            if (lastConnectedHostId != null && lastConnectedHostId != state.hostId) {
              appsRepository.clearSessionCache()
              webLinksRepository.clearSessionCache()
              notificationMirrorRepository.clearForHostChange()
            }
            lastConnectedHostId = state.hostId
            AexDeckConnectionService.start(appContext, state.host.name)
            try {
              savedHostRepository.saveConnectedHost(state.host, state.hostId)
            } catch (e: CancellationException) {
              throw e
            } catch (e: Exception) {
              Timber.w(e, "Failed to persist saved host %s", state.host.address)
            }
          }
          ConnectionState.Disconnected, is ConnectionState.Error -> {
            appsRepository.clearSessionCache()
            webLinksRepository.clearSessionCache()
            AexDeckConnectionService.stop(appContext)
            if (wasConnected) {
              val reason = connectionRepository.lastDisconnectReason.value
              if (reason == AexDeckProtocol.DISCONNECT_REASON_MANUAL ||
                reason == AexDeckProtocol.DISCONNECT_REASON_TRUST_REVOKED
              ) {
                markManualDisconnect()
              } else if (
                !manualDisconnectFlag &&
                connectionRepository.isAutoReconnectAllowed() &&
                connectionRepository.isLocalNetworkAvailable.value
              ) {
                startAutoReconnectLoop("unexpected_drop")
              }
            }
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

    // Clear cached Chrome profiles when the host disables the Web Links extension.
    viewModelScope.launch {
      connectionRepository.extensionsState.collect { extState ->
        if (extState.synced && !extState.isExtensionEnabled(HostExtensionsState.EXTENSION_WEB)) {
          webLinksRepository.clearSessionCache()
        }
      }
    }

    // Trigger lightweight smart auto-reconnect when Wi-Fi/LAN recovers after an unexpected drop.
    // Wait for initial preferences hydration so persisted manualDisconnect is respected on cold start.
    viewModelScope.launch {
      _isReady.first { it }
      connectionRepository.isLocalNetworkAvailable.collect { available ->
        val current = connectionState.value
        if (available && !manualDisconnectFlag &&
          (current is ConnectionState.Disconnected || current is ConnectionState.Error)
        ) {
          startAutoReconnectLoop("network_recovered")
        }
      }
    }

    // Handle direct Wi-Fi A -> Wi-Fi B handoffs or DHCP IP changes: debounce rapid Android
    // callback bursts, drop stale socket, restart UDP wake listener, and restart auto-reconnect.
    viewModelScope.launch {
      _isReady.first { it }
      connectionRepository.localNetworkChanges
        .drop(1)
        .collectLatest {
          delay(NETWORK_SWITCH_DEBOUNCE_MS)
          val udpPort = runCatching {
            preferencesRepository.preferences.first().udpDiscoveryPort
          }.onFailure { if (it is CancellationException) throw it }.getOrNull()
          if (udpPort != null) {
            startWakeListener(udpPort)
          }
          val current = connectionState.value
          if (current is ConnectionState.Connected || current is ConnectionState.Connecting) {
            connectionRepository.dropStaleConnectionForNetworkChange()
          }
          if (!manualDisconnectFlag && connectionRepository.isLocalNetworkAvailable.value) {
            startAutoReconnectLoop("network_switched", restartIfRunning = true)
          }
        }
    }
  }

  override fun onStart(owner: LifecycleOwner) {
    // App returned to foreground: gently reconnect if not manually disconnected and Wi-Fi is available.
    val current = connectionState.value
    if (_isReady.value &&
      !manualDisconnectFlag &&
      (current is ConnectionState.Disconnected || current is ConnectionState.Error) &&
      connectionRepository.isLocalNetworkAvailable.value
    ) {
      startAutoReconnectLoop("foreground_resume")
    }
  }

  fun markManualDisconnect() {
    manualDisconnectFlag = true
    smartReconnectJob?.cancel()
    smartReconnectJob = null
    _reconnectingState.value = ReconnectingState()
    connectionRepository.markManualDisconnect()
    viewModelScope.launch {
      preferencesRepository.setManualDisconnect(true)
    }
  }

  fun cancelReconnect() {
    markManualDisconnect()
  }

  private fun startAutoReconnectLoop(
    reason: String,
    restartIfRunning: Boolean = false,
  ) {
    if (smartReconnectJob?.isActive == true) {
      if (!restartIfRunning) return
      smartReconnectJob?.cancel()
      smartReconnectJob = null
    }
    smartReconnectJob = viewModelScope.launch {
      try {
        val expectedTcpPort = runCatching {
          preferencesRepository.preferences.first().defaultTcpPort
        }.onFailure { if (it is CancellationException) throw it }.getOrNull()
        val recent = runCatching {
          if (expectedTcpPort != null) {
            savedHostRepository.observeSavedHosts().first().firstOrNull { it.tcpPort == expectedTcpPort }
          } else {
            null
          }
        }.onFailure { if (it is CancellationException) throw it }.getOrNull() ?: savedHostRepository.getMostRecentHost() ?: return@launch
        if (recent.hostId.isBlank()) {
          Timber.w("Skipping smart auto-reconnect (%s): saved host %s:%d has blank hostId", reason, recent.address, recent.tcpPort)
          return@launch
        }
        val backoffDelaysMs = listOf(0L, 2_000L, 4_000L, 8_000L, 15_000L, 30_000L)
        for ((index, delayMs) in backoffDelaysMs.withIndex()) {
          if (delayMs > 0L) {
            delay(delayMs)
          }
          val stateBefore = connectionRepository.connectionState.value
          if (manualDisconnectFlag ||
            !connectionRepository.isLocalNetworkAvailable.value ||
            (stateBefore !is ConnectionState.Disconnected && stateBefore !is ConnectionState.Error)
          ) {
            return@launch
          }
          _reconnectingState.value = ReconnectingState(
            active = true,
            hostName = recent.name,
            attempt = index + 1,
            maxAttempts = backoffDelaysMs.size,
          )
          Timber.d(
            "Smart auto-reconnect (%s, attempt %d/%d) -> %s:%d",
            reason,
            index + 1,
            backoffDelaysMs.size,
            recent.address,
            recent.tcpPort,
          )
          connectHostUseCase(recent.toDiscoveredHost(), suppressUnreachableError = true)
          val stateAfterDirect = connectionRepository.connectionState.value
          if (stateAfterDirect is ConnectionState.Connected ||
            stateAfterDirect is ConnectionState.PendingApproval
          ) {
            return@launch
          }

          // Fallback: if the host's IP changed via DHCP, discover by pinned hostId.
          val udpPort = runCatching {
            preferencesRepository.preferences.first().udpDiscoveryPort
          }.onFailure { if (it is CancellationException) throw it }.getOrNull()
          if (udpPort != null && !manualDisconnectFlag && connectionRepository.isLocalNetworkAvailable.value) {
            val discovered = withTimeoutOrNull(4_000L) {
              runCatching { discoverHostsUseCase(udpPort) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrDefault(emptyList())
            }?.firstOrNull { it.hostId == recent.hostId }
            if (discovered != null &&
              (discovered.address != recent.address || discovered.tcpPort != recent.tcpPort) &&
              !manualDisconnectFlag &&
              connectionRepository.connectionState.value !is ConnectionState.Connected
            ) {
              Timber.d(
                "Smart auto-reconnect discovered updated endpoint %s:%d for %s",
                discovered.address,
                discovered.tcpPort,
                recent.name,
              )
              connectHostUseCase(discovered, suppressUnreachableError = true)
              val stateAfterDiscovered = connectionRepository.connectionState.value
              if (stateAfterDiscovered is ConnectionState.Connected ||
                stateAfterDiscovered is ConnectionState.PendingApproval
              ) {
                return@launch
              }
            }
          }
        }
      } finally {
        if (connectionRepository.connectionState.value is ConnectionState.Connecting) {
          connectionRepository.disconnect()
        }
        _reconnectingState.value = ReconnectingState()
        if (smartReconnectJob === coroutineContext[Job]) {
          smartReconnectJob = null
        }
      }
    }
  }

  private fun startWakeListener(udpPort: Int) {
    wakeListenerJob?.cancel()
    wakeListenerJob = viewModelScope.launch {
      observeHostWakeRequestsUseCase(udpPort)
        .catch { err -> Timber.w(err, "Wake listener stopped") }
        .collect { host ->
          Timber.d("Received host wake request from %s:%d", host.address, host.tcpPort)
          handleHostWakeUseCase(host)
        }
    }
  }

  override fun onCleared() {
    ProcessLifecycleOwner.get().lifecycle.removeObserver(this)
    super.onCleared()
  }

  private companion object {
    const val NETWORK_SWITCH_DEBOUNCE_MS = 500L
  }
}
