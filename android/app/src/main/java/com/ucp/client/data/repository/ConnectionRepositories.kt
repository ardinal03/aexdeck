package com.ucp.client.data.repository

import com.ucp.client.data.crypto.Ed25519IdentityManager
import com.ucp.client.data.discovery.NsdDiscoveryDataSource
import com.ucp.client.data.discovery.UdpConnectRequestListener
import com.ucp.client.data.discovery.UdpDiscoveryDataSource
import com.ucp.client.data.local.SavedHostDao
import com.ucp.client.data.local.SavedHostEntity
import com.ucp.client.data.network.NetworkMonitor
import com.ucp.client.data.remote.UcpTlsClient
import com.ucp.client.di.IoDispatcher
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DeviceIdentity
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.model.SavedHost
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.DiscoveryRepository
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
  override val localNetworkChanges: StateFlow<Long> = networkMonitor.networkEpoch
  override val lastDisconnectReason: StateFlow<String?> = tlsClient.lastDisconnectReason

  @Volatile
  private var autoReconnectAllowed: Boolean = false

  override fun getDeviceIdentity(): DeviceIdentity = identityManager.getIdentity()

  override fun markManualDisconnect() {
    autoReconnectAllowed = false
  }

  override fun isAutoReconnectAllowed(): Boolean = autoReconnectAllowed

  override suspend fun connect(host: DiscoveredHost, suppressUnreachableError: Boolean) {
    autoReconnectAllowed = true
    tlsClient.connect(host, suppressUnreachableError)
  }

  override suspend fun handleHostWake(host: DiscoveredHost): Boolean {
    if (host.hostId.isBlank()) return false
    autoReconnectAllowed = true
    return tlsClient.handleHostWake(host)
  }

  override suspend fun dropStaleConnectionForNetworkChange() =
    tlsClient.dropStaleConnectionForNetworkChange()

  override fun promoteSuppressedError() =
    tlsClient.promoteSuppressedError()

  override suspend fun disconnect() = tlsClient.disconnect()

  override suspend fun ping(): Result<Long> = tlsClient.ping()
}

@Singleton
class SavedHostRepositoryImpl @Inject constructor(
  private val savedHostDao: SavedHostDao,
  private val identityManager: Ed25519IdentityManager,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : SavedHostRepository {
  override fun observeSavedHosts(): Flow<List<SavedHost>> =
    savedHostDao.observeAll().map { entities -> entities.map { it.toDomain() } }

  override suspend fun getMostRecentHost(): SavedHost? = withContext(ioDispatcher) {
    savedHostDao.getMostRecent()?.toDomain()
  }

  override suspend fun saveConnectedHost(host: DiscoveredHost, hostId: String) = withContext(ioDispatcher) {
    val key = "${host.address}:${host.tcpPort}"
    val resolvedHostId = hostId.ifBlank { host.hostId }.trim()
    savedHostDao.upsertAndDeduplicate(
      SavedHostEntity(
        hostKey = key,
        hostId = resolvedHostId,
        name = host.name.ifBlank { host.address },
        address = host.address,
        tcpPort = host.tcpPort,
        source = host.source,
        lastConnectedAtMs = System.currentTimeMillis(),
      ),
    )
  }

  override suspend fun removeSavedHost(address: String, tcpPort: Int) = withContext(ioDispatcher) {
    val key = "$address:$tcpPort"
    val existing = savedHostDao.getByKey(key)
    savedHostDao.deleteByKey(key)
    val hostId = existing?.hostId?.trim().orEmpty()
    if (hostId.isNotEmpty() && savedHostDao.countByHostId(hostId) == 0) {
      identityManager.unpinHostPublicKey(hostId)
    }
  }
}

private fun SavedHostEntity.toDomain(): SavedHost = SavedHost(
  hostId = hostId,
  name = name,
  address = address,
  tcpPort = tcpPort,
  source = source,
  lastConnectedAtMs = lastConnectedAtMs,
)
