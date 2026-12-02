package com.ucp.client.domain.model

data class DeviceIdentity(
  val deviceId: String,
  val publicKeyBase64: String,
  val deviceName: String,
)

data class DiscoveredHost(
  val hostId: String,
  val address: String,
  val tcpPort: Int,
  val source: String,
  val name: String = "Ubuntu Control Panel",
)

sealed interface ConnectionState {
  data object Disconnected : ConnectionState
  data class Connecting(val host: DiscoveredHost) : ConnectionState
  data class PendingApproval(val host: DiscoveredHost, val hostId: String) : ConnectionState
  data class Connected(val host: DiscoveredHost, val hostId: String) : ConnectionState
  data class Error(val message: String) : ConnectionState
}

data class MacroResult(
  val success: Boolean,
  val output: String = "",
  val error: String = "",
)

data class VolumeState(
  val volume: Int = 50,
  val muted: Boolean = false,
  val available: Boolean = true,
  val sinkName: String = "",
  val lastNonZeroVolume: Int = 50,
  val synced: Boolean = false,
) {
  val displayVolume: Int
    get() = if (muted) 0 else volume.coerceIn(0, 100)
}

data class AppPreferences(
  val devMode: Boolean = true,
  val manualAddress: String = "",
) {
  val udpDiscoveryPort: Int get() = if (devMode) 18444 else 8444
  val defaultTcpPort: Int get() = if (devMode) 18443 else 8443
}

data class SavedHost(
  val hostId: String,
  val name: String,
  val address: String,
  val tcpPort: Int,
  val source: String,
  val lastConnectedAtMs: Long,
) {
  fun toDiscoveredHost(): DiscoveredHost = DiscoveredHost(
    hostId = hostId,
    address = address,
    tcpPort = tcpPort,
    source = source,
    name = name,
  )
}

data class MacroTile(
  val id: String,
  val title: String,
  val subtitle: String,
  val action: String,
  val iconKey: String,
  val position: Int,
  val enabled: Boolean,
)
