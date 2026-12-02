package com.ucp.client.domain.usecase

import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.model.MacroResult
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.DiscoveryRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

class DiscoverHostsUseCase @Inject constructor(
  private val discoveryRepository: DiscoveryRepository,
) {
  suspend operator fun invoke(udpPort: Int): List<DiscoveredHost> =
    discoveryRepository.discoverHosts(udpPort = udpPort)
}

class ObserveHostWakeRequestsUseCase @Inject constructor(
  private val discoveryRepository: DiscoveryRepository,
) {
  operator fun invoke(udpPort: Int): Flow<DiscoveredHost> =
    discoveryRepository.observeHostWakeRequests(udpPort = udpPort)
}

class ConnectHostUseCase @Inject constructor(
  private val connectionRepository: ConnectionRepository,
) {
  suspend operator fun invoke(host: DiscoveredHost) =
    connectionRepository.connect(host)
}

class HandleHostWakeUseCase @Inject constructor(
  private val connectionRepository: ConnectionRepository,
) {
  suspend operator fun invoke(host: DiscoveredHost): Boolean =
    connectionRepository.handleHostWake(host)
}

class DisconnectHostUseCase @Inject constructor(
  private val connectionRepository: ConnectionRepository,
) {
  suspend operator fun invoke() =
    connectionRepository.disconnect()
}

class PingHostUseCase @Inject constructor(
  private val connectionRepository: ConnectionRepository,
) {
  suspend operator fun invoke(): Result<Long> =
    connectionRepository.ping()
}

class SendMacroUseCase @Inject constructor(
  private val connectionRepository: ConnectionRepository,
) {
  suspend operator fun invoke(macroId: String, action: String): MacroResult =
    connectionRepository.sendMacro(macroId = macroId, action = action)
}
