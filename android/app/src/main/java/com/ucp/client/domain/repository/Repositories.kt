package com.ucp.client.domain.repository

import com.ucp.client.domain.model.AppPreferences
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DeviceIdentity
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.model.MacroResult
import com.ucp.client.domain.model.MacroTile
import com.ucp.client.domain.model.SavedHost
import com.ucp.client.domain.model.VolumeState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonElement

interface DiscoveryRepository {
  suspend fun discoverHosts(udpPort: Int, timeoutMs: Long = 2_500L): List<DiscoveredHost>
  fun observeHostWakeRequests(udpPort: Int): Flow<DiscoveredHost>
}

interface ConnectionRepository {
  val connectionState: StateFlow<ConnectionState>
  val isLocalNetworkAvailable: StateFlow<Boolean>
  fun getDeviceIdentity(): DeviceIdentity
  suspend fun connect(host: DiscoveredHost)
  suspend fun handleHostWake(host: DiscoveredHost): Boolean
  suspend fun disconnect()
  suspend fun ping(): Result<Long>
}

interface MacroRepository {
  val volumeState: StateFlow<VolumeState>
  fun observeMacroTiles(): Flow<List<MacroTile>>
  suspend fun ensureDefaultTiles()
  suspend fun reorderMacroTiles(orderedIds: List<String>)
  suspend fun sendMacro(macroId: String, action: String, params: JsonElement? = null): MacroResult
  suspend fun refreshVolume(): MacroResult
  suspend fun setVolume(volume: Int): MacroResult
  suspend fun toggleMute(): MacroResult
}

interface PreferencesRepository {
  val preferences: Flow<AppPreferences>
  suspend fun setDevMode(enabled: Boolean)
  suspend fun setManualAddress(address: String)
}

interface SavedHostRepository {
  fun observeSavedHosts(): Flow<List<SavedHost>>
  suspend fun getMostRecentHost(): SavedHost?
  suspend fun saveConnectedHost(host: DiscoveredHost, hostId: String)
  suspend fun removeSavedHost(address: String, tcpPort: Int)
}
