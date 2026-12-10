package com.aexdeck.client.domain.usecase

import com.aexdeck.client.domain.model.DiscoveredHost
import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.repository.ConnectionRepository
import com.aexdeck.client.domain.repository.DiscoveryRepository
import com.aexdeck.client.domain.repository.MacroRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonElement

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
  suspend operator fun invoke(
    host: DiscoveredHost,
    suppressUnreachableError: Boolean = false,
  ) = connectionRepository.connect(host, suppressUnreachableError)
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
  private val macroRepository: MacroRepository,
) {
  suspend operator fun invoke(
    macroId: String,
    action: String,
    params: JsonElement? = null,
  ): MacroResult = macroRepository.sendMacro(
    macroId = macroId,
    action = action,
    params = params,
  )
}

class RefreshVolumeUseCase @Inject constructor(
  private val macroRepository: MacroRepository,
) {
  suspend operator fun invoke(): MacroResult = macroRepository.refreshVolume()
}

class SetVolumeUseCase @Inject constructor(
  private val macroRepository: MacroRepository,
) {
  suspend operator fun invoke(volume: Int): MacroResult = macroRepository.setVolume(volume)
}

class ToggleMuteUseCase @Inject constructor(
  private val macroRepository: MacroRepository,
) {
  suspend operator fun invoke(): MacroResult = macroRepository.toggleMute()
}
