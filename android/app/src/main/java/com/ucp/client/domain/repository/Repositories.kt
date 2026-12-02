package com.ucp.client.domain.repository

import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DeviceIdentity
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.model.MacroResult
import kotlinx.coroutines.flow.StateFlow

interface DiscoveryRepository {
  suspend fun discoverHosts(udpPort: Int, timeoutMs: Long = 2_500L): List<DiscoveredHost>
}

interface ConnectionRepository {
  val connectionState: StateFlow<ConnectionState>
  fun getDeviceIdentity(): DeviceIdentity
  suspend fun connect(host: DiscoveredHost)
  suspend fun disconnect()
  suspend fun ping(): Result<Long>
  suspend fun sendMacro(macroId: String, action: String): MacroResult
}
