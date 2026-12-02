package com.ucp.client.data.repository

import com.ucp.client.data.crypto.Ed25519IdentityManager
import com.ucp.client.data.discovery.NsdDiscoveryDataSource
import com.ucp.client.data.discovery.UdpConnectRequestListener
import com.ucp.client.data.discovery.UdpDiscoveryDataSource
import com.ucp.client.data.remote.UcpTlsClient
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DeviceIdentity
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.model.MacroResult
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.DiscoveryRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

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
) : ConnectionRepository {
  override val connectionState: StateFlow<ConnectionState> = tlsClient.state

  override fun getDeviceIdentity(): DeviceIdentity = identityManager.getIdentity()

  override suspend fun connect(host: DiscoveredHost) = tlsClient.connect(host)

  override suspend fun handleHostWake(host: DiscoveredHost): Boolean = tlsClient.handleHostWake(host)

  override suspend fun disconnect() = tlsClient.disconnect()

  override suspend fun ping(): Result<Long> = tlsClient.ping()

  override suspend fun sendMacro(macroId: String, action: String): MacroResult =
    tlsClient.sendMacro(macroId, action)
}
