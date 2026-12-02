package com.ucp.client.data.repository

import com.ucp.client.data.crypto.Ed25519IdentityManager
import com.ucp.client.data.discovery.NsdDiscoveryDataSource
import com.ucp.client.data.discovery.UdpConnectRequestListener
import com.ucp.client.data.discovery.UdpDiscoveryDataSource
import com.ucp.client.data.local.MacroTileDao
import com.ucp.client.data.local.MacroTileEntity
import com.ucp.client.data.local.SavedHostDao
import com.ucp.client.data.local.SavedHostEntity
import com.ucp.client.data.local.UcpDatabase
import com.ucp.client.data.network.NetworkMonitor
import com.ucp.client.data.preferences.AppPreferencesDataSource
import com.ucp.client.data.protocol.UcpProtocol
import com.ucp.client.data.remote.UcpTlsClient
import com.ucp.client.di.IoDispatcher
import com.ucp.client.domain.model.AppPreferences
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DeviceIdentity
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.model.MacroResult
import com.ucp.client.domain.model.MacroTile
import com.ucp.client.domain.model.SavedHost
import com.ucp.client.domain.model.VolumeState
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.DiscoveryRepository
import com.ucp.client.domain.repository.MacroRepository
import com.ucp.client.domain.repository.PreferencesRepository
import com.ucp.client.domain.repository.SavedHostRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement

@Singleton
class DiscoveryRepositoryImpl @Inject constructor(
  private val nsdDataSource: NsdDiscoveryDataSource,
  private val udpDataSource: UdpDiscoveryDataSource,
  private val udpConnectRequestListener: UdpConnectRequestListener,
) : DiscoveryRepository {
  override suspend fun discoverHosts(udpPort: Int, timeoutMs: Long): List<DiscoveredHost> =
    coroutineScope {
      val mdnsJob = async { nsdDataSource.discover(timeoutMs) }
      val udpJob = async { udpDataSource.discover(udpPort, timeoutMs) }

      val merged = linkedMapOf<String, DiscoveredHost>()
      (mdnsJob.await() + udpJob.await()).forEach { host ->
        val key = "${host.address}:${host.tcpPort}"
        val existing = merged[key]
        if (existing == null || (existing.hostId.isBlank() && host.hostId.isNotBlank())) {
          merged[key] = host
        }
      }
      merged.values.toList()
    }

  override fun observeHostWakeRequests(udpPort: Int): Flow<DiscoveredHost> =
    udpConnectRequestListener.listen(udpPort)
}

@Singleton
class ConnectionRepositoryImpl @Inject constructor(
  private val tlsClient: UcpTlsClient,
  private val identityManager: Ed25519IdentityManager,
  private val networkMonitor: NetworkMonitor,
) : ConnectionRepository {
  override val connectionState: StateFlow<ConnectionState> = tlsClient.state
  override val isLocalNetworkAvailable: StateFlow<Boolean> = networkMonitor.isLocalNetworkAvailable

  override fun getDeviceIdentity(): DeviceIdentity = identityManager.getIdentity()

  override suspend fun connect(host: DiscoveredHost) = tlsClient.connect(host)

  override suspend fun handleHostWake(host: DiscoveredHost): Boolean = tlsClient.handleHostWake(host)

  override suspend fun disconnect() = tlsClient.disconnect()

  override suspend fun ping(): Result<Long> = tlsClient.ping()
}

@Singleton
class MacroRepositoryImpl @Inject constructor(
  private val tlsClient: UcpTlsClient,
  private val macroTileDao: MacroTileDao,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : MacroRepository {
  override val volumeState: StateFlow<VolumeState> = tlsClient.volumeState

  override fun observeMacroTiles(): Flow<List<MacroTile>> =
    macroTileDao.observeAll().map { list -> list.map { it.toDomain() } }

  override suspend fun ensureDefaultTiles() = withContext(ioDispatcher) {
    if (macroTileDao.count() == 0) {
      macroTileDao.upsertAll(UcpDatabase.DEFAULT_TILES)
    }
  }

  override suspend fun reorderMacroTiles(orderedIds: List<String>) = withContext(ioDispatcher) {
    macroTileDao.updateOrder(orderedIds)
  }

  override suspend fun sendMacro(
    macroId: String,
    action: String,
    params: JsonElement?,
  ): MacroResult = tlsClient.sendMacro(macroId = macroId, action = action, params = params)

  override suspend fun refreshVolume(): MacroResult =
    tlsClient.sendMacro(macroId = "volume-get", action = "volume_get")

  override suspend fun setVolume(volume: Int): MacroResult =
    tlsClient.sendMacro(
      macroId = "volume-set",
      action = "volume_set",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.VolumeSetParamsDto(volume.coerceIn(0, 100)),
      ),
    )

  override suspend fun toggleMute(): MacroResult =
    tlsClient.sendMacro(macroId = "volume-toggle-mute", action = "volume_toggle_mute")
}

@Singleton
class PreferencesRepositoryImpl @Inject constructor(
  private val dataSource: AppPreferencesDataSource,
) : PreferencesRepository {
  override val preferences: Flow<AppPreferences> = dataSource.preferencesFlow

  override suspend fun setDevMode(enabled: Boolean) = dataSource.setDevMode(enabled)

  override suspend fun setManualAddress(address: String) = dataSource.setManualAddress(address)
}

@Singleton
class SavedHostRepositoryImpl @Inject constructor(
  private val savedHostDao: SavedHostDao,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : SavedHostRepository {
  override fun observeSavedHosts(): Flow<List<SavedHost>> =
    savedHostDao.observeAll().map { entities -> entities.map { it.toDomain() } }

  override suspend fun getMostRecentHost(): SavedHost? = withContext(ioDispatcher) {
    savedHostDao.getMostRecent()?.toDomain()
  }

  override suspend fun saveConnectedHost(host: DiscoveredHost, hostId: String) = withContext(ioDispatcher) {
    val key = "${host.address}:${host.tcpPort}"
    savedHostDao.upsert(
      SavedHostEntity(
        hostKey = key,
        hostId = hostId.ifBlank { host.hostId },
        name = host.name.ifBlank { host.address },
        address = host.address,
        tcpPort = host.tcpPort,
        source = host.source,
        lastConnectedAtMs = System.currentTimeMillis(),
      ),
    )
  }

  override suspend fun removeSavedHost(address: String, tcpPort: Int) = withContext(ioDispatcher) {
    savedHostDao.deleteByKey("$address:$tcpPort")
  }
}

private fun MacroTileEntity.toDomain(): MacroTile = MacroTile(
  id = id,
  title = title,
  subtitle = subtitle,
  action = action,
  iconKey = iconKey,
  position = position,
  enabled = enabled,
)

private fun SavedHostEntity.toDomain(): SavedHost = SavedHost(
  hostId = hostId,
  name = name,
  address = address,
  tcpPort = tcpPort,
  source = source,
  lastConnectedAtMs = lastConnectedAtMs,
)
