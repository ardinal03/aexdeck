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

enum class MediaPlaybackStatus {
  PLAYING,
  PAUSED,
  STOPPED,
  ;

  companion object {
    fun fromWire(raw: String): MediaPlaybackStatus = when (raw.trim().lowercase()) {
      "playing" -> PLAYING
      "paused" -> PAUSED
      else -> STOPPED
    }
  }
}

data class MediaPlayerSummary(
  val playerId: String,
  val playerName: String,
  val playbackStatus: MediaPlaybackStatus = MediaPlaybackStatus.STOPPED,
)

data class MediaState(
  val available: Boolean = true,
  val hasActivePlayer: Boolean = false,
  val playerId: String = "",
  val playerName: String = "",
  val desktopEntry: String = "",
  val title: String = "",
  val artist: String = "",
  val album: String = "",
  val playbackStatus: MediaPlaybackStatus = MediaPlaybackStatus.STOPPED,
  val canPlay: Boolean = false,
  val canPause: Boolean = false,
  val canGoNext: Boolean = false,
  val canGoPrevious: Boolean = false,
  val canSeek: Boolean = false,
  val artworkId: String = "",
  val artworkUrl: String = "",
  val artworkInline: Boolean = false,
  val players: List<MediaPlayerSummary> = emptyList(),
  val synced: Boolean = false,
) {
  val isPlaying: Boolean
    get() = playbackStatus == MediaPlaybackStatus.PLAYING

  val canTogglePlayPause: Boolean
    get() = if (isPlaying) canPause else canPlay
}

data class MediaArtwork(
  val artworkId: String,
  val mimeType: String,
  val bytes: ByteArray,
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is MediaArtwork) return false
    return artworkId == other.artworkId && mimeType == other.mimeType && bytes.contentEquals(other.bytes)
  }

  override fun hashCode(): Int {
    var result = artworkId.hashCode()
    result = 31 * result + mimeType.hashCode()
    result = 31 * result + bytes.contentHashCode()
    return result
  }
}

data class DisplayInfo(
  val id: String,
  val name: String,
  val connector: String = "",
  val isBuiltin: Boolean = false,
  val brightness: Int = 50,
  val available: Boolean = true,
  val backend: String = "",
  val unavailableReason: String = "",
)

data class NightLightState(
  val supported: Boolean = false,
  val enabled: Boolean = false,
  val active: Boolean = false,
  val temperature: Int = 2700,
  val minTemperature: Int = 1700,
  val maxTemperature: Int = 6500,
)

data class DisplayState(
  val available: Boolean = false,
  val displays: List<DisplayInfo> = emptyList(),
  val nightLight: NightLightState = NightLightState(),
  val synced: Boolean = false,
) {
  val controllableDisplays: List<DisplayInfo>
    get() = displays.filter { it.available }

  val hasMultipleDisplays: Boolean
    get() = displays.size >= 2

  val masterBrightness: Int
    get() {
      val list = controllableDisplays
      if (list.isEmpty()) return 0
      return (list.sumOf { it.brightness.coerceIn(0, 100) }.toFloat() / list.size).toInt().coerceIn(0, 100)
    }

  fun dashboardSubtitle(): String {
    if (!synced) return "Brightness & Night Light"
    if (!available && displays.isEmpty()) return "Unavailable"

    val controllable = controllableDisplays
    val nightSuffix = if (nightLight.enabled || nightLight.active) " · Night" else ""

    return when {
      displays.size >= 2 -> {
        val levelPart = if (controllable.isNotEmpty()) " · ${masterBrightness}%" else ""
        "${displays.size} displays$levelPart$nightSuffix"
      }
      displays.size == 1 -> {
        val single = displays.first()
        val label = if (single.isBuiltin) "Laptop" else single.name.ifBlank { "External" }
        val levelPart = if (single.available) " · ${single.brightness}%" else " · Unavailable"
        "$label$levelPart$nightSuffix"
      }
      nightLight.supported -> {
        if (nightLight.enabled || nightLight.active) "Night Light · ${nightLight.temperature}K" else "Night Light"
      }
      else -> "Unavailable"
    }
  }
}

data class AppPreferences(
  val devMode: Boolean = true,
  val manualAddress: String = "",
  val linkDisplays: Boolean = true,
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
