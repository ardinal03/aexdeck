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
