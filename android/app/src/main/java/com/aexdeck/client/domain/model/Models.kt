package com.aexdeck.client.domain.model

import com.aexdeck.client.BuildConfig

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
  val name: String = "AEXDeck",
)

sealed interface ConnectionState {
  data object Disconnected : ConnectionState
  data class Connecting(val host: DiscoveredHost) : ConnectionState
  data class PendingApproval(val host: DiscoveredHost, val hostId: String) : ConnectionState
  data class Connected(
    val host: DiscoveredHost,
    val hostId: String,
    val hostVersion: String = "",
  ) : ConnectionState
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

enum class BatteryPowerState {
  CHARGING,
  DISCHARGING,
  FULLY_CHARGED,
  EMPTY,
  PENDING_CHARGE,
  PENDING_DISCHARGE,
  UNKNOWN,
  ;

  fun displayLabel(): String = when (this) {
    CHARGING -> "Charging"
    DISCHARGING -> "Discharging"
    FULLY_CHARGED -> "Full"
    EMPTY -> "Empty"
    PENDING_CHARGE -> "Plugged in"
    PENDING_DISCHARGE -> "Discharging"
    UNKNOWN -> "Unknown"
  }

  companion object {
    fun fromWire(raw: String): BatteryPowerState = when (raw.trim().lowercase()) {
      "charging" -> CHARGING
      "discharging" -> DISCHARGING
      "fully_charged" -> FULLY_CHARGED
      "empty" -> EMPTY
      "pending_charge" -> PENDING_CHARGE
      "pending_discharge" -> PENDING_DISCHARGE
      else -> UNKNOWN
    }
  }
}

enum class BatteryWarningLevel {
  NONE,
  LOW,
  CRITICAL,
  ACTION,
  UNKNOWN,
  ;

  companion object {
    fun fromWire(raw: String): BatteryWarningLevel = when (raw.trim().lowercase()) {
      "none" -> NONE
      "low" -> LOW
      "critical" -> CRITICAL
      "action" -> ACTION
      else -> UNKNOWN
    }
  }
}

enum class BatterySeverity {
  NORMAL,
  CHARGING,
  LOW,
  CRITICAL,
}

data class BatteryComponent(
  val id: String,
  val label: String,
  val percentage: Int = 0,
  val available: Boolean = false,
  val charging: Boolean = false,
  val stale: Boolean = false,
  val placement: String = "",
  val updatedAtSec: Long = 0L,
) {
  val formattedPercentage: String
    get() = if (!available) "--" else "${percentage.coerceIn(0, 100)}%"

  val severity: BatterySeverity
    get() = when {
      !available -> BatterySeverity.NORMAL
      charging -> BatterySeverity.CHARGING
      percentage <= 10 -> BatterySeverity.CRITICAL
      percentage <= 20 -> BatterySeverity.LOW
      else -> BatterySeverity.NORMAL
    }
}

data class BatteryDevice(
  val id: String,
  val name: String,
  val category: String = "unknown",
  val connectionType: String = "unknown",
  val isHostBattery: Boolean = false,
  val percentage: Int = 0,
  val isCoarse: Boolean = false,
  val coarseLevel: String = "",
  val powerState: BatteryPowerState = BatteryPowerState.UNKNOWN,
  val warningLevel: BatteryWarningLevel = BatteryWarningLevel.NONE,
  val timeToEmptySec: Long = 0L,
  val timeToFullSec: Long = 0L,
  val capacityPercent: Int = 0,
  val updatedAtSec: Long = 0L,
  val source: String = "",
  val components: List<BatteryComponent> = emptyList(),
) {
  val isCharging: Boolean
    get() = powerState == BatteryPowerState.CHARGING

  val isFullyCharged: Boolean
    get() = powerState == BatteryPowerState.FULLY_CHARGED

  val formattedPercentage: String
    get() = if (isCoarse) "~${percentage.coerceIn(0, 100)}%" else "${percentage.coerceIn(0, 100)}%"

  val severity: BatterySeverity
    get() = when {
      isCharging || isFullyCharged -> BatterySeverity.CHARGING
      percentage <= 10 || warningLevel == BatteryWarningLevel.CRITICAL || warningLevel == BatteryWarningLevel.ACTION ->
        BatterySeverity.CRITICAL
      percentage <= 20 || warningLevel == BatteryWarningLevel.LOW ->
        BatterySeverity.LOW
      else -> BatterySeverity.NORMAL
    }

  val connectionLabel: String
    get() = when (connectionType.trim().lowercase()) {
      "internal" -> "Internal"
      "bluetooth" -> "Bluetooth"
      "wireless_hid" -> "Wireless HID"
      "usb" -> "USB"
      else -> "Peripheral"
    }
}

data class BlueZBatteryHint(
  val show: Boolean = false,
  val experimentalEnabled: Boolean = false,
  val missingDevices: List<String> = emptyList(),
)

data class BatteryState(
  val available: Boolean = true,
  val devices: List<BatteryDevice> = emptyList(),
  val bluezHint: BlueZBatteryHint = BlueZBatteryHint(),
  val synced: Boolean = false,
) {
  val hasCriticalDevice: Boolean
    get() = devices.any { it.severity == BatterySeverity.CRITICAL }

  val hasLowDevice: Boolean
    get() = devices.any { it.severity == BatterySeverity.LOW }
}

enum class PowerProfile(val wireValue: String, val label: String, val shortLabel: String) {
  POWER_SAVER("power-saver", "Power Saver", "Saver"),
  BALANCED("balanced", "Balanced", "Balanced"),
  PERFORMANCE("performance", "Performance", "Perf"),
  ;

  companion object {
    fun fromWire(raw: String): PowerProfile? =
      entries.firstOrNull { it.wireValue.equals(raw.trim(), ignoreCase = true) }
  }
}

enum class FanMode(val wireValue: String, val label: String) {
  AUTO("auto", "Auto"),
  MAX("max", "Max Boost"),
  MANUAL("manual", "Manual"),
  UNKNOWN("unknown", "Unknown"),
  ;

  companion object {
    fun fromWire(raw: String): FanMode =
      entries.firstOrNull { it.wireValue.equals(raw.trim(), ignoreCase = true) } ?: UNKNOWN
  }
}

enum class SystemPowerAction(val wireAction: String, val label: String) {
  SUSPEND("power_suspend", "Suspend"),
  RESTART("power_restart", "Restart"),
  SHUTDOWN("power_shutdown", "Shutdown"),
}

data class PowerActionsCapabilities(
  val canSuspend: Boolean = false,
  val canRestart: Boolean = false,
  val canShutdown: Boolean = false,
)

data class FanReading(
  val id: String,
  val label: String,
  val rpm: Int = 0,
)

data class FanState(
  val supported: Boolean = false,
  val controllable: Boolean = false,
  val setupRequired: Boolean = false,
  val mode: FanMode = FanMode.UNKNOWN,
  val driver: String = "",
  val fans: List<FanReading> = emptyList(),
) {
  val isMaxBoost: Boolean
    get() = mode == FanMode.MAX
}

data class ThermalSensor(
  val id: String,
  val label: String,
  val tempC: Double = 0.0,
  val source: String = "",
)

data class ThermalState(
  val available: Boolean = false,
  val sensors: List<ThermalSensor> = emptyList(),
)

data class DiskMountUsage(
  val mount: String,
  val usedBytes: Long = 0L,
  val totalBytes: Long = 0L,
  val percent: Double = 0.0,
)

data class SystemResourcesState(
  val available: Boolean = false,
  val cpuPercent: Double? = null,
  val memoryUsedBytes: Long = 0L,
  val memoryTotalBytes: Long = 0L,
  val memoryPercent: Double = 0.0,
  val swapUsedBytes: Long = 0L,
  val swapTotalBytes: Long = 0L,
  val diskUsedBytes: Long = 0L,
  val diskTotalBytes: Long = 0L,
  val diskPercent: Double = 0.0,
  val disks: List<DiskMountUsage> = emptyList(),
  val netRxBytesPerSec: Long? = null,
  val netTxBytesPerSec: Long? = null,
  val uptimeSec: Long = 0L,
) {
  val swapPercent: Double
    get() = if (swapTotalBytes > 0L) {
      ((swapUsedBytes.toDouble() / swapTotalBytes.toDouble()) * 100.0).coerceIn(0.0, 100.0)
    } else {
      0.0
    }
}

data class PowerState(
  val available: Boolean = false,
  val profileAvailable: Boolean = false,
  val activeProfile: PowerProfile? = null,
  val availableProfiles: List<PowerProfile> = emptyList(),
  val performanceDegraded: String = "",
  val actions: PowerActionsCapabilities = PowerActionsCapabilities(),
  val fan: FanState = FanState(),
  val thermal: ThermalState = ThermalState(),
  val resources: SystemResourcesState? = null,
  val synced: Boolean = false,
)

data class DesktopNotification(
  val id: String,
  val appName: String,
  val summary: String,
  val body: String = "",
  val replacesId: Long = 0L,
  val urgency: String = "normal",
  val timestampSec: Long = 0L,
)

data class AppPreferences(
  val devMode: Boolean = BuildConfig.DEBUG,
  val manualAddress: String = "",
  val linkDisplays: Boolean = true,
  val selectedChromeProfile: String = "",
  val lastWebOpenMode: String = "new_tab",
  val webLinksSeeded: Boolean = false,
  val manualDisconnect: Boolean = false,
  val keepScreenAwake: Boolean = KeepScreenAwakePolicy.DEFAULT_ENABLED,
  val keepScreenAwakeMinBatteryPercent: Int = KeepScreenAwakePolicy.DEFAULT_MIN_BATTERY_PERCENT,
  val notificationsEnabled: Boolean = true,
  val mutedNotificationApps: Set<String> = emptySet(),
) {
  val udpDiscoveryPort: Int get() = if (devMode) 18444 else 8444
  val defaultTcpPort: Int get() = if (devMode) 18443 else 8443
}

data class ReconnectingState(
  val active: Boolean = false,
  val hostName: String = "",
  val attempt: Int = 0,
  val maxAttempts: Int = 0,
)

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

enum class AppCategory(val wireKey: String, val displayLabel: String) {
  ALL("all", "All"),
  FAVORITES("favorites", "Favorites"),
  DEV("dev", "Dev"),
  INTERNET("internet", "Internet"),
  SYSTEM("system", "System"),
  UTILITIES("utilities", "Utilities"),
  ;

  val fallbackIconKey: String
    get() = when (this) {
      DEV -> "app_dev"
      INTERNET -> "app_internet"
      SYSTEM -> "app_system"
      else -> "app_utilities"
    }

  companion object {
    fun fromWire(raw: String): AppCategory = when (raw.trim().lowercase()) {
      "dev" -> DEV
      "internet" -> INTERNET
      "system" -> SYSTEM
      else -> UTILITIES
    }
  }
}

data class DesktopApp(
  val desktopId: String,
  val name: String,
  val comment: String = "",
  val category: AppCategory = AppCategory.UTILITIES,
  val isFavorite: Boolean = false,
  val favoriteOrder: Int = -1,
  val iconId: String = "",
  val source: String = "system",
)

data class AppsCatalogState(
  val available: Boolean = false,
  val updatedAtSec: Long = 0L,
  val apps: List<DesktopApp> = emptyList(),
  val synced: Boolean = false,
) {
  val favoriteCount: Int
    get() = apps.count { it.isFavorite }

  fun dashboardSubtitle(): String {
    if (!synced) return "Launch Ubuntu apps"
    if (!available && apps.isEmpty()) return "Unavailable"
    val favs = favoriteCount
    return when {
      apps.isEmpty() -> "No apps found"
      favs > 0 -> "$favs favorites · ${apps.size} apps"
      else -> "${apps.size} apps"
    }
  }
}

data class MacroTile(
  val id: String,
  val title: String,
  val subtitle: String,
  val action: String,
  val iconKey: String,
  val position: Int,
  val enabled: Boolean,
  val desktopId: String = "",
  val iconId: String = "",
  val extensionId: String = "",
  val paramsJson: String = "",
  val stateVar: String = "",
  val badgeVar: String = "",
  val accentKey: String = "",
  val requireConfirm: Boolean = false,
  val confirmTitle: String = "",
  val confirmBody: String = "",
) {
  val isPinnedApp: Boolean
    get() = action == "app_launch" && desktopId.isNotBlank()

  val isPinnedExtension: Boolean
    get() = extensionId.isNotBlank()

  val isDeckTile: Boolean
    get() = isPinnedApp || isPinnedExtension
}

data class AudioSink(
  val index: Int,
  val name: String,
  val description: String,
  val deviceType: String = "speaker",
  val volume: Int = 0,
  val muted: Boolean = false,
  val isDefault: Boolean = false,
  val state: String = "",
)

data class AudioSource(
  val index: Int,
  val name: String,
  val description: String,
  val deviceType: String = "mic",
  val volume: Int = 0,
  val muted: Boolean = false,
  val isDefault: Boolean = false,
)

data class AudioAppStream(
  val id: Int,
  val appName: String,
  val streamName: String = "",
  val binary: String = "",
  val sinkIndex: Int = 0,
  val sinkName: String = "",
  val volume: Int = 0,
  val muted: Boolean = false,
)

data class AudioState(
  val available: Boolean = false,
  val defaultSinkName: String = "",
  val defaultSourceName: String = "",
  val micVolume: Int = 0,
  val micMuted: Boolean = false,
  val micAvailable: Boolean = false,
  val micInUse: Boolean = false,
  val micActiveApps: List<String> = emptyList(),
  val sinks: List<AudioSink> = emptyList(),
  val sources: List<AudioSource> = emptyList(),
  val appStreams: List<AudioAppStream> = emptyList(),
  val synced: Boolean = false,
) {
  val activeSinkDescription: String
    get() = sinks.firstOrNull { it.isDefault }?.description
      ?: sinks.firstOrNull { it.name == defaultSinkName }?.description
      ?: ""

  val activeSourceDescription: String
    get() = sources.firstOrNull { it.isDefault }?.description
      ?: sources.firstOrNull { it.name == defaultSourceName }?.description
      ?: ""

  val effectiveMicVolume: Int
    get() = if (micMuted) 0 else micVolume.coerceIn(0, 100)
}

enum class WebCategory(val label: String) {
  ALL("All"),
  SOCIAL("Social"),
  VIDEO("Video"),
  WORK("Work"),
  AI("AI"),
  OTHER("Other"),
  ;

  companion object {
    val editableCategories: List<WebCategory> = listOf(SOCIAL, VIDEO, WORK, AI, OTHER)

    fun fromStored(raw: String): WebCategory =
      entries.firstOrNull { it != ALL && it.label.equals(raw.trim(), ignoreCase = true) } ?: OTHER
  }
}

enum class WebOpenMode(val wireValue: String, val label: String) {
  NEW_TAB("new_tab", "New Tab"),
  NEW_WINDOW("new_window", "New Window"),
  INCOGNITO("incognito", "Incognito"),
  APP("app", "App Window"),
  ;

  companion object {
    fun fromWire(raw: String): WebOpenMode =
      entries.firstOrNull { it.wireValue.equals(raw.trim(), ignoreCase = true) } ?: NEW_TAB
  }
}

data class WebLink(
  val id: String,
  val title: String,
  val url: String,
  val category: WebCategory = WebCategory.OTHER,
  val badgeText: String = "",
  val badgeColorHex: Long = 0xFF4F8CFFL,
  val position: Int = 0,
  val createdAtMs: Long = 0L,
) {
  val displayHost: String
    get() = WebLinkUtils.extractDisplayHost(url)

  val resolvedBadgeText: String
    get() = badgeText.trim().take(2).uppercase().ifBlank { WebLinkUtils.deriveMonogram(title, url) }
}

data class ChromeProfile(
  val profileDir: String,
  val name: String,
  val gaiaName: String = "",
  val userName: String = "",
  val isLastUsed: Boolean = false,
) {
  val displayLabel: String
    get() = name.ifBlank { profileDir }
}

data class WebProfilesCatalog(
  val chromeAvailable: Boolean = false,
  val defaultBrowserFallback: Boolean = true,
  val profiles: List<ChromeProfile> = emptyList(),
  val synced: Boolean = false,
)

object WebLinkUtils {
  private const val MAX_URL_LENGTH = 2048

  val badgeColorSwatches: List<Long> = listOf(
    0xFF4F8CFFL,
    0xFFFF0000L,
    0xFF1877F2L,
    0xFFE1306CL,
    0xFF10A37FL,
    0xFFEA4335L,
    0xFF334155L,
    0xFF111827L,
    0xFF7C3AEDL,
    0xFFF59E0BL,
  )

  /**
   * Auto-prefixes `https://` when scheme is omitted and validates strictly
   * against `http://` and `https://` URLs with a non-empty host.
   */
  fun normalizeAndValidateUrl(raw: String): Result<String> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) {
      return Result.failure(IllegalArgumentException("URL is required"))
    }
    if (trimmed.any { it.code < 0x20 || it.code == 0x7f || it.isWhitespace() }) {
      return Result.failure(IllegalArgumentException("URL must not contain spaces or control characters"))
    }
    val withScheme = if (trimmed.contains("://")) {
      trimmed
    } else if (trimmed.contains(':') && !trimmed.substringBefore(':').contains('.') && !trimmed.startsWith("localhost", ignoreCase = true)) {
      trimmed
    } else {
      "https://$trimmed"
    }
    if (withScheme.length > MAX_URL_LENGTH) {
      return Result.failure(IllegalArgumentException("URL is too long"))
    }
    val uri = runCatching { java.net.URI(withScheme) }.getOrNull()
      ?: return Result.failure(IllegalArgumentException("Enter a valid http:// or https:// URL"))
    val scheme = uri.scheme?.lowercase().orEmpty()
    if (scheme != "http" && scheme != "https") {
      return Result.failure(IllegalArgumentException("Only http:// and https:// URLs are supported"))
    }
    val host = uri.host?.trim().orEmpty()
    if (host.isEmpty()) {
      return Result.failure(IllegalArgumentException("URL must include a valid domain or host"))
    }
    return Result.success(withScheme)
  }

  fun extractDisplayHost(url: String): String {
    val host = runCatching { java.net.URI(url).host }.getOrNull()?.trim().orEmpty()
    if (host.isEmpty()) return url
    return host.removePrefix("www.")
  }

  fun deriveMonogram(title: String, url: String = ""): String {
    val words = title.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    val fromTitle = when {
      words.size >= 2 -> "${words[0].first()}${words[1].first()}"
      words.size == 1 -> words[0].take(2)
      else -> ""
    }.filter { it.isLetterOrDigit() }.uppercase()
    if (fromTitle.isNotEmpty()) return fromTitle.take(2)

    val host = extractDisplayHost(url).filter { it.isLetterOrDigit() }.uppercase()
    return host.take(2).ifEmpty { "WB" }
  }
}

data class DesktopWindow(
  val id: String,
  val title: String,
  val appName: String,
  val desktopId: String = "",
  val iconId: String = "",
  val workspaceIndex: Int = 0,
  val monitorIndex: Int = 0,
  val monitorName: String = "",
  val focused: Boolean = false,
  val minimized: Boolean = false,
  val demandsAttention: Boolean = false,
)

data class WindowsState(
  val available: Boolean = false,
  val setupRequired: Boolean = false,
  val setupHint: String = "",
  val bridgeVersion: String = "",
  val activeWorkspace: Int = 0,
  val workspaceCount: Int = 1,
  val focusedWindowId: String = "",
  val windows: List<DesktopWindow> = emptyList(),
  val synced: Boolean = false,
) {
  val focusedWindow: DesktopWindow?
    get() = windows.firstOrNull { it.focused }
      ?: windows.firstOrNull { it.id == focusedWindowId && focusedWindowId.isNotBlank() }

  val hasMultipleWorkspaces: Boolean
    get() = workspaceCount > 1

  val distinctMonitors: List<Pair<Int, String>>
    get() = windows
      .map { w -> w.monitorIndex to w.monitorName.ifBlank { "Monitor ${w.monitorIndex + 1}" } }
      .distinctBy { it.first }
      .sortedBy { it.first }
}

data class HostExtensionParamField(
  val key: String,
  val label: String,
  val type: String = TYPE_STRING,
  val required: Boolean = false,
  val defaultValue: String = "",
  val placeholder: String = "",
  val min: Int? = null,
  val max: Int? = null,
  val maxLength: Int = 0,
  val options: List<String> = emptyList(),
) {
  companion object {
    const val TYPE_STRING = "string"
    const val TYPE_INT = "int"
    const val TYPE_BOOL = "bool"
    const val TYPE_ENUM = "enum"
  }
}

data class HostExtensionTileAction(
  val action: String,
  val label: String,
  val description: String = "",
  val icon: String = "",
  val kind: String = KIND_TRIGGER,
  val stateVar: String = "",
  val badgeVar: String = "",
  val accent: String = "",
  val confirm: Boolean = false,
  val confirmTitle: String = "",
  val confirmBody: String = "",
  val paramsSchema: List<HostExtensionParamField> = emptyList(),
) {
  val isToggle: Boolean
    get() = kind == KIND_TOGGLE

  companion object {
    const val KIND_TRIGGER = "trigger"
    const val KIND_TOGGLE = "toggle"
  }
}

data class HostExtensionVariable(
  val key: String,
  val label: String,
  val type: String = "string",
  val unit: String = "",
)

data class HostExtensionInfo(
  val id: String,
  val name: String,
  val version: String,
  val status: String,
  val actions: List<String> = emptyList(),
  val stateTypes: List<String> = emptyList(),
  val error: String = "",
  val iconId: String = "",
  val tileActions: List<HostExtensionTileAction> = emptyList(),
  val variables: List<HostExtensionVariable> = emptyList(),
) {
  val isRunning: Boolean
    get() = status == STATUS_RUNNING

  companion object {
    const val STATUS_RUNNING = "running"
    const val STATUS_DISABLED = "disabled"
    const val STATUS_PENDING_APPROVAL = "pending_approval"
    const val STATUS_ERROR = "error"
  }
}

data class HostExtensionsState(
  val synced: Boolean = false,
  val extensions: List<HostExtensionInfo> = emptyList(),
) {
  /**
   * Legacy compatibility: when connected to an older host that never sends `extensions_state`
   * (`synced == false`), all built-in legacy surfaces remain enabled. Once `extensions_state`
   * is received (`synced == true`), an extension is enabled strictly when reported `running`.
   */
  fun isExtensionEnabled(id: String): Boolean {
    if (!synced) return true
    return extensions.any { it.id == id && it.isRunning }
  }

  companion object {
    const val EXTENSION_QUICK_FOCUS = "quickfocus"
    const val EXTENSION_NOTIFICATIONS = "notifications"
    const val EXTENSION_DISPLAY = "display"
    const val EXTENSION_POWER = "power"
    const val EXTENSION_BATTERY = "battery"
    const val EXTENSION_WEB = "web"
  }
}
