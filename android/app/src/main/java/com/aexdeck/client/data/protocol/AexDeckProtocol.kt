package com.aexdeck.client.data.protocol

import com.aexdeck.client.domain.model.HostExtensionInfo
import com.aexdeck.client.domain.model.HostExtensionParamField
import com.aexdeck.client.domain.model.HostExtensionTileAction
import com.aexdeck.client.domain.model.HostExtensionVariable
import com.aexdeck.client.domain.model.HostExtensionsState
import java.net.URI
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement

object AexDeckProtocol {
  private val fallbackNotificationSeq = AtomicLong(0L)

  const val VERSION = "aexdeck-1"
  const val SERVICE_NAME = "aexdeck"
  const val TIMESTAMP_WINDOW_SECONDS = 300L
  const val MAX_ARTWORK_URL_LENGTH = 2048

  const val TYPE_HANDSHAKE_REQ = "handshake_req"
  const val TYPE_HANDSHAKE_RESP = "handshake_resp"
  const val TYPE_CHALLENGE_REQ = "challenge_req"
  const val TYPE_CHALLENGE_RESP = "challenge_resp"
  const val TYPE_PING = "ping"
  const val TYPE_PONG = "pong"
  const val TYPE_MACRO_CMD = "macro_cmd"
  const val TYPE_MACRO_RESP = "macro_resp"
  const val TYPE_VOLUME_STATE = "volume_state"
  const val TYPE_MEDIA_STATE = "media_state"
  const val TYPE_DISPLAY_STATE = "display_state"
  const val TYPE_BATTERY_STATE = "battery_state"
  const val TYPE_AUDIO_STATE = "audio_state"
  const val TYPE_POWER_STATE = "power_state"
  const val TYPE_NOTIFICATION_EVENT = "notification_event"
  const val TYPE_WINDOWS_STATE = "windows_state"
  const val TYPE_EXTENSIONS_STATE = "extensions_state"
  const val TYPE_EXTENSION_VARS_STATE = "extension_vars_state"
  const val TYPE_DISCONNECT = "disconnect"
  const val TYPE_CONNECT_REQ = "connect_req"
  const val TYPE_DISCOVER_REQ = "discover_req"
  const val TYPE_DISCOVER_RESP = "discover_resp"

  const val DISCONNECT_REASON_MANUAL = "manual_disconnect"
  const val DISCONNECT_REASON_HOST_SHUTDOWN = "host_shutdown"
  const val DISCONNECT_REASON_TRUST_REVOKED = "trust_revoked"

  const val STATUS_APPROVED = "approved"
  const val STATUS_PENDING_APPROVAL = "pending_approval"
  const val STATUS_REJECTED = "rejected"
  const val STATUS_ERROR = "error"

  val json: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
  }

  @Serializable
  data class EnvelopeDto(
    val type: String,
    val payload: JsonElement? = null,
  )

  @Serializable
  data class HandshakeRequestDto(
    @SerialName("protocol_version") val protocolVersion: String = VERSION,
    @SerialName("device_id") val deviceId: String,
    @SerialName("device_name") val deviceName: String,
    @SerialName("public_key") val publicKeyBase64: String,
    val timestamp: Long,
    val signature: String,
  )

  @Serializable
  data class ChallengeRequestDto(
    @SerialName("protocol_version") val protocolVersion: String = "",
    @SerialName("challenge_hex") val challengeHex: String = "",
    val timestamp: Long = 0L,
    @SerialName("host_signature") val hostSignature: String = "",
    val error: String = "",
  )

  @Serializable
  data class ChallengeResponseDto(
    @SerialName("protocol_version") val protocolVersion: String = VERSION,
    @SerialName("signature_base64") val signatureBase64: String,
  )

  @Serializable
  data class HandshakeResponseDto(
    @SerialName("protocol_version") val protocolVersion: String = "",
    val status: String = "",
    @SerialName("host_id") val hostId: String = "",
    @SerialName("host_public_key") val hostPublicKey: String = "",
    @SerialName("host_version") val hostVersion: String = "",
    val timestamp: Long = 0L,
    val signature: String = "",
    val error: String = "",
  )

  @Serializable
  data class MacroCommandRequestDto(
    @SerialName("macro_id") val macroId: String,
    val action: String,
    val params: JsonElement? = null,
  )

  @Serializable
  data class MacroCommandResponseDto(
    val success: Boolean = false,
    val error: String = "",
    val output: String = "",
  )

  @Serializable
  data class DisconnectPayloadDto(
    val reason: String = "",
  )

  @Serializable
  data class VolumeSetParamsDto(
    val volume: Int,
  )

  @Serializable
  data class VolumeStateDto(
    val volume: Int = 0,
    val muted: Boolean = false,
    val available: Boolean = true,
    @SerialName("sink_name") val sinkName: String = "",
    @SerialName("last_non_zero_volume") val lastNonZeroVolume: Int = 50,
  )

  @Serializable
  data class MediaPlayerSummaryDto(
    @SerialName("player_id") val playerId: String = "",
    @SerialName("player_name") val playerName: String = "",
    @SerialName("playback_status") val playbackStatus: String = "",
  )

  @Serializable
  data class MediaStateDto(
    val available: Boolean = true,
    @SerialName("has_active_player") val hasActivePlayer: Boolean = false,
    @SerialName("player_id") val playerId: String = "",
    @SerialName("player_name") val playerName: String = "",
    @SerialName("desktop_entry") val desktopEntry: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    @SerialName("playback_status") val playbackStatus: String = "Stopped",
    @SerialName("can_play") val canPlay: Boolean = false,
    @SerialName("can_pause") val canPause: Boolean = false,
    @SerialName("can_go_next") val canGoNext: Boolean = false,
    @SerialName("can_go_previous") val canGoPrevious: Boolean = false,
    @SerialName("can_seek") val canSeek: Boolean = false,
    @SerialName("artwork_id") val artworkId: String = "",
    @SerialName("artwork_url") val artworkUrl: String = "",
    @SerialName("artwork_inline") val artworkInline: Boolean = false,
    val players: List<MediaPlayerSummaryDto> = emptyList(),
  )

  @Serializable
  data class MediaArtworkDto(
    @SerialName("artwork_id") val artworkId: String = "",
    @SerialName("mime_type") val mimeType: String = "",
    @SerialName("data_base64") val dataBase64: String = "",
  )

  @Serializable
  data class MediaSeekRelativeParamsDto(
    @SerialName("offset_us") val offsetUs: Long,
  )

  @Serializable
  data class MediaSelectPlayerParamsDto(
    @SerialName("player_id") val playerId: String,
  )

  @Serializable
  data class MediaGetArtworkParamsDto(
    @SerialName("artwork_id") val artworkId: String,
  )

  @Serializable
  data class DisplayInfoDto(
    val id: String = "",
    val name: String = "",
    val connector: String = "",
    @SerialName("is_builtin") val isBuiltin: Boolean = false,
    val brightness: Int = 0,
    val available: Boolean = false,
    val backend: String = "",
    @SerialName("unavailable_reason") val unavailableReason: String = "",
  )

  @Serializable
  data class NightLightStateDto(
    val supported: Boolean = false,
    val enabled: Boolean = false,
    val active: Boolean = false,
    val temperature: Int = 2700,
    @SerialName("min_temperature") val minTemperature: Int = 1700,
    @SerialName("max_temperature") val maxTemperature: Int = 6500,
  )

  @Serializable
  data class DisplayStateDto(
    val available: Boolean = false,
    val displays: List<DisplayInfoDto> = emptyList(),
    @SerialName("night_light") val nightLight: NightLightStateDto = NightLightStateDto(),
  )

  @Serializable
  data class DisplaySetBrightnessParamsDto(
    @SerialName("display_id") val displayId: String = "",
    val target: String = "",
    val brightness: Int,
  )

  @Serializable
  data class DisplaySetNightLightParamsDto(
    val enabled: Boolean? = null,
    val temperature: Int? = null,
  )

  @Serializable
  data class BatteryComponentDto(
    val id: String = "",
    val label: String = "",
    val percentage: Int = 0,
    val available: Boolean = false,
    val charging: Boolean = false,
    val stale: Boolean = false,
    val placement: String = "",
    @SerialName("updated_at") val updatedAt: Long = 0L,
  )

  @Serializable
  data class BatteryDeviceDto(
    val id: String = "",
    val name: String = "",
    val category: String = "unknown",
    @SerialName("connection_type") val connectionType: String = "unknown",
    @SerialName("is_host_battery") val isHostBattery: Boolean = false,
    val percentage: Int = 0,
    @SerialName("is_coarse") val isCoarse: Boolean = false,
    @SerialName("coarse_level") val coarseLevel: String = "",
    val state: String = "unknown",
    @SerialName("warning_level") val warningLevel: String = "none",
    @SerialName("time_to_empty_sec") val timeToEmptySec: Long = 0L,
    @SerialName("time_to_full_sec") val timeToFullSec: Long = 0L,
    @SerialName("capacity_percent") val capacityPercent: Int = 0,
    @SerialName("updated_at") val updatedAt: Long = 0L,
    val source: String = "",
    val components: List<BatteryComponentDto> = emptyList(),
  )

  @Serializable
  data class BlueZBatteryHintDto(
    val show: Boolean = false,
    @SerialName("experimental_enabled") val experimentalEnabled: Boolean = false,
    @SerialName("missing_devices") val missingDevices: List<String> = emptyList(),
  )

  @Serializable
  data class BatteryStateDto(
    val available: Boolean = false,
    val devices: List<BatteryDeviceDto> = emptyList(),
    @SerialName("bluez_hint") val bluezHint: BlueZBatteryHintDto = BlueZBatteryHintDto(),
  )

  @Serializable
  data class AppEntryDto(
    @SerialName("desktop_id") val desktopId: String = "",
    val name: String = "",
    val comment: String = "",
    val category: String = "utilities",
    @SerialName("is_favorite") val isFavorite: Boolean = false,
    @SerialName("favorite_order") val favoriteOrder: Int = -1,
    @SerialName("icon_id") val iconId: String = "",
    val source: String = "system",
  )

  @Serializable
  data class AppsCatalogDto(
    val available: Boolean = false,
    @SerialName("updated_at") val updatedAt: Long = 0L,
    val apps: List<AppEntryDto> = emptyList(),
  )

  @Serializable
  data class AppIconDto(
    @SerialName("icon_id") val iconId: String = "",
    @SerialName("mime_type") val mimeType: String = "image/png",
    @SerialName("data_base64") val dataBase64: String = "",
  )

  @Serializable
  data class AppLaunchResultDto(
    @SerialName("desktop_id") val desktopId: String = "",
    val name: String = "",
    val launched: Boolean = false,
  )

  @Serializable
  data class AppGetIconParamsDto(
    @SerialName("icon_id") val iconId: String,
  )

  @Serializable
  data class AppLaunchParamsDto(
    @SerialName("desktop_id") val desktopId: String,
  )

  @Serializable
  data class WindowFocusParamsDto(
    @SerialName("window_id") val windowId: String,
  )

  @Serializable
  data class DesktopWindowDto(
    val id: String = "",
    val title: String = "",
    @SerialName("app_name") val appName: String = "",
    @SerialName("desktop_id") val desktopId: String = "",
    @SerialName("icon_id") val iconId: String = "",
    @SerialName("workspace_index") val workspaceIndex: Int = 0,
    @SerialName("monitor_index") val monitorIndex: Int = 0,
    @SerialName("monitor_name") val monitorName: String = "",
    val focused: Boolean = false,
    val minimized: Boolean = false,
    @SerialName("demands_attention") val demandsAttention: Boolean = false,
  )

  @Serializable
  data class WindowsStateDto(
    val available: Boolean = false,
    @SerialName("setup_required") val setupRequired: Boolean = false,
    @SerialName("setup_hint") val setupHint: String = "",
    @SerialName("bridge_version") val bridgeVersion: String = "",
    @SerialName("active_workspace") val activeWorkspace: Int = 0,
    @SerialName("workspace_count") val workspaceCount: Int = 1,
    @SerialName("focused_window_id") val focusedWindowId: String = "",
    val windows: List<DesktopWindowDto> = emptyList(),
  )

  @Serializable
  data class ExtensionParamFieldDto(
    val key: String = "",
    val label: String = "",
    val type: String = "",
    val required: Boolean = false,
    @SerialName("default") val defaultValue: String = "",
    val placeholder: String = "",
    val min: Int? = null,
    val max: Int? = null,
    @SerialName("max_length") val maxLength: Int = 0,
    val options: List<String> = emptyList(),
  )

  @Serializable
  data class ExtensionTileActionDto(
    val action: String = "",
    val label: String = "",
    val description: String = "",
    val icon: String = "",
    val kind: String = "",
    @SerialName("state_var") val stateVar: String = "",
    @SerialName("badge_var") val badgeVar: String = "",
    val accent: String = "",
    val confirm: Boolean = false,
    @SerialName("confirm_title") val confirmTitle: String = "",
    @SerialName("confirm_body") val confirmBody: String = "",
    @SerialName("params_schema") val paramsSchema: List<ExtensionParamFieldDto> = emptyList(),
  )

  @Serializable
  data class ExtensionVariableDto(
    val key: String = "",
    val label: String = "",
    val type: String = "",
    val unit: String = "",
  )

  @Serializable
  data class ExtensionInfoDto(
    val id: String = "",
    val name: String = "",
    val version: String = "",
    val status: String = "",
    @SerialName("icon_id") val iconId: String = "",
    val actions: List<String> = emptyList(),
    @SerialName("state_types") val stateTypes: List<String> = emptyList(),
    @SerialName("tile_actions") val tileActions: List<ExtensionTileActionDto> = emptyList(),
    val variables: List<ExtensionVariableDto> = emptyList(),
    val error: String = "",
  )

  @Serializable
  data class ExtensionsStateDto(
    val extensions: List<ExtensionInfoDto> = emptyList(),
  )

  @Serializable
  data class ExtensionVarsStateDto(
    @SerialName("extension_id") val extensionId: String = "",
    val variables: Map<String, String> = emptyMap(),
    @SerialName("updated_at") val updatedAt: Long = 0L,
  )

  @Serializable
  data class AudioSinkDto(
    val index: Int = 0,
    val name: String = "",
    val description: String = "",
    @SerialName("device_type") val deviceType: String = "speaker",
    val volume: Int = 0,
    val muted: Boolean = false,
    @SerialName("is_default") val isDefault: Boolean = false,
    val state: String = "",
  )

  @Serializable
  data class AudioSourceDto(
    val index: Int = 0,
    val name: String = "",
    val description: String = "",
    @SerialName("device_type") val deviceType: String = "mic",
    val volume: Int = 0,
    val muted: Boolean = false,
    @SerialName("is_default") val isDefault: Boolean = false,
  )

  @Serializable
  data class AudioAppStreamDto(
    val id: Int = 0,
    @SerialName("app_name") val appName: String = "",
    @SerialName("stream_name") val streamName: String = "",
    val binary: String = "",
    @SerialName("sink_index") val sinkIndex: Int = 0,
    @SerialName("sink_name") val sinkName: String = "",
    val volume: Int = 0,
    val muted: Boolean = false,
  )

  @Serializable
  data class AudioStateDto(
    val available: Boolean = false,
    @SerialName("default_sink_name") val defaultSinkName: String = "",
    @SerialName("default_source_name") val defaultSourceName: String = "",
    @SerialName("mic_volume") val micVolume: Int = 0,
    @SerialName("mic_muted") val micMuted: Boolean = false,
    @SerialName("mic_available") val micAvailable: Boolean = false,
    @SerialName("mic_in_use") val micInUse: Boolean = false,
    @SerialName("mic_active_apps") val micActiveApps: List<String> = emptyList(),
    val sinks: List<AudioSinkDto> = emptyList(),
    val sources: List<AudioSourceDto> = emptyList(),
    @SerialName("app_streams") val appStreams: List<AudioAppStreamDto> = emptyList(),
  )

  @Serializable
  data class AudioSetDefaultSinkParamsDto(
    @SerialName("sink_name") val sinkName: String,
    @SerialName("move_streams") val moveStreams: Boolean = true,
  )

  @Serializable
  data class AudioSetDefaultSourceParamsDto(
    @SerialName("source_name") val sourceName: String,
    @SerialName("move_streams") val moveStreams: Boolean = true,
  )

  @Serializable
  data class AudioSetMicVolumeParamsDto(
    val volume: Int,
  )

  @Serializable
  data class PowerActionsDto(
    @SerialName("can_suspend") val canSuspend: Boolean = false,
    @SerialName("can_restart") val canRestart: Boolean = false,
    @SerialName("can_shutdown") val canShutdown: Boolean = false,
  )

  @Serializable
  data class FanReadingDto(
    val id: String = "",
    val label: String = "",
    val rpm: Int = 0,
  )

  @Serializable
  data class FanStateDto(
    val supported: Boolean = false,
    val controllable: Boolean = false,
    @SerialName("setup_required") val setupRequired: Boolean = false,
    val mode: String = "unknown",
    val driver: String = "",
    val fans: List<FanReadingDto> = emptyList(),
  )

  @Serializable
  data class ThermalSensorDto(
    val id: String = "",
    val label: String = "",
    @SerialName("temp_c") val tempC: Double = 0.0,
    val source: String = "",
  )

  @Serializable
  data class ThermalStateDto(
    val available: Boolean = false,
    val sensors: List<ThermalSensorDto> = emptyList(),
  )

  @Serializable
  data class DiskUsageDto(
    val mount: String = "/",
    @SerialName("used_bytes") val usedBytes: Long = 0L,
    @SerialName("total_bytes") val totalBytes: Long = 0L,
    val percent: Double = 0.0,
  )

  @Serializable
  data class SystemResourcesDto(
    val available: Boolean = false,
    @SerialName("cpu_percent") val cpuPercent: Double? = null,
    @SerialName("memory_used_bytes") val memoryUsedBytes: Long = 0L,
    @SerialName("memory_total_bytes") val memoryTotalBytes: Long = 0L,
    @SerialName("memory_percent") val memoryPercent: Double = 0.0,
    @SerialName("swap_used_bytes") val swapUsedBytes: Long = 0L,
    @SerialName("swap_total_bytes") val swapTotalBytes: Long = 0L,
    @SerialName("disk_used_bytes") val diskUsedBytes: Long = 0L,
    @SerialName("disk_total_bytes") val diskTotalBytes: Long = 0L,
    @SerialName("disk_percent") val diskPercent: Double = 0.0,
    val disks: List<DiskUsageDto> = emptyList(),
    @SerialName("net_rx_bytes_per_sec") val netRxBytesPerSec: Long? = null,
    @SerialName("net_tx_bytes_per_sec") val netTxBytesPerSec: Long? = null,
    @SerialName("uptime_sec") val uptimeSec: Long = 0L,
  )

  @Serializable
  data class PowerStateDto(
    val available: Boolean = false,
    @SerialName("profile_available") val profileAvailable: Boolean = false,
    @SerialName("active_profile") val activeProfile: String = "",
    @SerialName("available_profiles") val availableProfiles: List<String> = emptyList(),
    @SerialName("performance_degraded") val performanceDegraded: String = "",
    val actions: PowerActionsDto = PowerActionsDto(),
    val fan: FanStateDto = FanStateDto(),
    val thermal: ThermalStateDto = ThermalStateDto(),
    val resources: SystemResourcesDto? = null,
  )

  @Serializable
  data class NotificationEventDto(
    val id: String = "",
    @SerialName("app_name") val appName: String = "",
    val summary: String = "",
    val body: String = "",
    @SerialName("replaces_id") val replacesId: Long = 0L,
    val urgency: String = "normal",
    val timestamp: Long = 0L,
  )

  @Serializable
  data class PowerSetProfileParamsDto(
    val profile: String,
  )

  @Serializable
  data class FanSetModeParamsDto(
    val mode: String,
  )

  @Serializable
  data class AudioSetMicMuteParamsDto(
    val muted: Boolean,
  )

  @Serializable
  data class AudioSetAppVolumeParamsDto(
    @SerialName("stream_id") val streamId: Int,
    val volume: Int,
  )

  @Serializable
  data class AudioSetAppMuteParamsDto(
    @SerialName("stream_id") val streamId: Int,
    val muted: Boolean,
  )

  @Serializable
  data class AudioMoveAppSinkParamsDto(
    @SerialName("stream_id") val streamId: Int,
    @SerialName("sink_name") val sinkName: String,
  )

  @Serializable
  data class ChromeProfileDto(
    @SerialName("profile_dir") val profileDir: String = "",
    val name: String = "",
    @SerialName("gaia_name") val gaiaName: String = "",
    @SerialName("user_name") val userName: String = "",
    @SerialName("is_last_used") val isLastUsed: Boolean = false,
  )

  @Serializable
  data class WebProfilesDto(
    @SerialName("chrome_available") val chromeAvailable: Boolean = false,
    @SerialName("default_browser_fallback") val defaultBrowserFallback: Boolean = true,
    val profiles: List<ChromeProfileDto> = emptyList(),
  )

  @Serializable
  data class WebOpenUrlParamsDto(
    val url: String,
    @SerialName("profile_dir") val profileDir: String = "",
    @SerialName("open_mode") val openMode: String = "new_tab",
  )

  @Serializable
  data class WebOpenUrlResultDto(
    val opened: Boolean = false,
    val browser: String = "",
    @SerialName("profile_dir") val profileDir: String = "",
    @SerialName("open_mode") val openMode: String = "new_tab",
  )

  @Serializable
  data class ConnectRequestPacket(
    val type: String = "",
    @SerialName("protocol_version") val protocolVersion: String = "",
    @SerialName("host_id") val hostId: String = "",
    @SerialName("host_name") val hostName: String = "",
    @SerialName("target_device_id") val targetDeviceId: String = "",
    @SerialName("tcp_port") val tcpPort: Int = 0,
    val timestamp: Long = 0L,
    @SerialName("host_ip") val hostIp: String = "",
    @SerialName("signature") val signatureBase64: String = "",
  )

  @Serializable
  data class DiscoverRequestDto(
    val type: String = TYPE_DISCOVER_REQ,
  )

  @Serializable
  data class DiscoverResponseDto(
    val type: String = "",
    val service: String = "",
    @SerialName("protocol_version") val protocolVersion: String = "",
    @SerialName("host_id") val hostId: String = "",
    @SerialName("tcp_port") val tcpPort: Int = 0,
    @SerialName("host_name") val hostName: String = "",
  )

  fun isValidChallengeHex(value: String): Boolean =
    value.length == 64 && value.all { ch ->
      ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'
    }

  fun sanitizeArtworkUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.length > MAX_ARTWORK_URL_LENGTH) return ""
    if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return ""
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return ""
    if (!uri.scheme.equals("https", ignoreCase = true)) return ""
    val host = uri.host?.trim().orEmpty()
    if (host.isEmpty()) return ""
    return trimmed
  }

  fun handshakeRequestSigningPayload(
    deviceId: String,
    deviceName: String,
    publicKeyBase64: String,
    timestamp: Long,
  ): ByteArray = "$VERSION\n$deviceId\n$deviceName\n$publicKeyBase64\n$timestamp"
    .toByteArray(Charsets.UTF_8)

  fun handshakeResponseSigningPayload(
    status: String,
    hostId: String,
    hostPublicKeyBase64: String,
    timestamp: Long,
  ): ByteArray = "$VERSION\n$status\n$hostId\n$hostPublicKeyBase64\n$timestamp"
    .toByteArray(Charsets.UTF_8)

  fun challengeSigningPayload(
    challengeHex: String,
    timestamp: Long,
  ): ByteArray = "$VERSION\n$challengeHex\n$timestamp"
    .toByteArray(Charsets.UTF_8)

  fun connectRequestSigningPayload(
    hostId: String,
    targetDeviceId: String,
    tcpPort: Int,
    timestamp: Long,
    hostIp: String = "",
  ): ByteArray {
    val base = "$VERSION\n$TYPE_CONNECT_REQ\n$hostId\n$targetDeviceId\n$tcpPort\n$timestamp"
    val canonical = if (hostIp.isNotBlank()) "$base\n$hostIp" else base
    return canonical.toByteArray(Charsets.UTF_8)
  }

  fun encodeEnvelope(type: String, payload: JsonElement? = null): ByteArray =
    json.encodeToString(EnvelopeDto(type = type, payload = payload)).toByteArray(Charsets.UTF_8)

  fun decodeEnvelope(bytes: ByteArray): EnvelopeDto =
    json.decodeFromString(String(bytes, Charsets.UTF_8))

  inline fun <reified T> decodePayload(payload: JsonElement?): T? = runCatching {
    if (payload == null) return null
    json.decodeFromJsonElement(kotlinx.serialization.serializer<T>(), payload)
  }.getOrNull()

  fun buildHandshakeRequest(
    deviceId: String,
    deviceName: String,
    publicKeyBase64: String,
    timestamp: Long,
    signatureBase64: String,
  ): ByteArray {
    val dto = HandshakeRequestDto(
      protocolVersion = VERSION,
      deviceId = deviceId,
      deviceName = deviceName,
      publicKeyBase64 = publicKeyBase64,
      timestamp = timestamp,
      signature = signatureBase64,
    )
    return encodeEnvelope(TYPE_HANDSHAKE_REQ, json.encodeToJsonElement(dto))
  }

  fun buildChallengeResponse(signatureBase64: String): ByteArray {
    val dto = ChallengeResponseDto(
      protocolVersion = VERSION,
      signatureBase64 = signatureBase64,
    )
    return encodeEnvelope(TYPE_CHALLENGE_RESP, json.encodeToJsonElement(dto))
  }

  fun buildMacroCommand(
    macroId: String,
    action: String,
    params: JsonElement? = null,
  ): ByteArray {
    val dto = MacroCommandRequestDto(
      macroId = macroId,
      action = action,
      params = params,
    )
    return encodeEnvelope(TYPE_MACRO_CMD, json.encodeToJsonElement(dto))
  }

  fun buildVolumeSetCommand(macroId: String, volume: Int): ByteArray =
    buildMacroCommand(
      macroId = macroId,
      action = "volume_set",
      params = json.encodeToJsonElement(VolumeSetParamsDto(volume.coerceIn(0, 100))),
    )

  fun parseVolumeState(payload: JsonElement?): VolumeStateDto? {
    if (payload == null || payload !is JsonObject) return null
    if (!payload.containsKey("volume") || payload.containsKey("has_active_player")) return null
    return runCatching {
      val raw = json.decodeFromJsonElement(VolumeStateDto.serializer(), payload)
      val clamped = raw.volume.coerceIn(0, 100)
      raw.copy(
        volume = clamped,
        muted = raw.muted || clamped == 0,
        lastNonZeroVolume = raw.lastNonZeroVolume.coerceIn(0, 100),
      )
    }.getOrNull()
  }

  fun parseVolumeStateJson(raw: String): VolumeStateDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    parseVolumeState(el)
  }.getOrNull()

  fun parseMediaState(payload: JsonElement?): MediaStateDto? {
    if (payload == null || payload !is JsonObject) return null
    if (!payload.containsKey("has_active_player")) return null
    return runCatching {
      val raw = json.decodeFromJsonElement(MediaStateDto.serializer(), payload)
      raw.copy(artworkUrl = sanitizeArtworkUrl(raw.artworkUrl))
    }.getOrNull()
  }

  fun parseMediaStateJson(raw: String): MediaStateDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    parseMediaState(el)
  }.getOrNull()

  fun parseMediaArtworkJson(raw: String): MediaArtworkDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    if (el !is JsonObject || !el.containsKey("artwork_id") || !el.containsKey("data_base64")) {
      return@runCatching null
    }
    json.decodeFromJsonElement(MediaArtworkDto.serializer(), el)
  }.getOrNull()

  fun parseDisplayState(payload: JsonElement?): DisplayStateDto? {
    if (payload == null || payload !is JsonObject) return null
    if (!payload.containsKey("displays") && !payload.containsKey("night_light")) return null
    return runCatching {
      val raw = json.decodeFromJsonElement(DisplayStateDto.serializer(), payload)
      raw.copy(
        displays = raw.displays.map { d ->
          d.copy(brightness = d.brightness.coerceIn(0, 100))
        },
        nightLight = raw.nightLight.copy(
          minTemperature = raw.nightLight.minTemperature.coerceAtLeast(1000),
          maxTemperature = raw.nightLight.maxTemperature.coerceAtLeast(raw.nightLight.minTemperature),
          temperature = raw.nightLight.temperature.coerceIn(
            raw.nightLight.minTemperature.coerceAtLeast(1000),
            raw.nightLight.maxTemperature.coerceAtLeast(raw.nightLight.minTemperature.coerceAtLeast(1000)),
          ),
        ),
      )
    }.getOrNull()
  }

  fun parseDisplayStateJson(raw: String): DisplayStateDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    parseDisplayState(el)
  }.getOrNull()

  fun parseBatteryState(payload: JsonElement?): BatteryStateDto? {
    if (payload == null || payload !is JsonObject) return null
    if (!payload.containsKey("devices") && !payload.containsKey("bluez_hint")) return null
    if (payload.containsKey("displays") || payload.containsKey("has_active_player")) return null
    return runCatching {
      val raw = json.decodeFromJsonElement(BatteryStateDto.serializer(), payload)
      raw.copy(
        devices = raw.devices.map { d ->
          d.copy(
            percentage = d.percentage.coerceIn(0, 100),
            timeToEmptySec = d.timeToEmptySec.coerceAtLeast(0L),
            timeToFullSec = d.timeToFullSec.coerceAtLeast(0L),
            capacityPercent = d.capacityPercent.coerceIn(0, 100),
            updatedAt = d.updatedAt.coerceAtLeast(0L),
            components = d.components.map { c ->
              c.copy(
                percentage = c.percentage.coerceIn(0, 100),
                updatedAt = c.updatedAt.coerceAtLeast(0L),
              )
            },
          )
        },
      )
    }.getOrNull()
  }

  fun parseBatteryStateJson(raw: String): BatteryStateDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    parseBatteryState(el)
  }.getOrNull()

  fun parseAppsCatalogJson(raw: String): AppsCatalogDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    if (el !is JsonObject || !el.containsKey("apps")) return@runCatching null
    val normalized = if (el["apps"] is JsonNull) {
      JsonObject(el + ("apps" to JsonArray(emptyList())))
    } else {
      el
    }
    json.decodeFromJsonElement(AppsCatalogDto.serializer(), normalized)
  }.getOrNull()

  fun parseAppIconJson(raw: String): AppIconDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    if (el !is JsonObject || !el.containsKey("icon_id") || !el.containsKey("data_base64")) {
      return@runCatching null
    }
    json.decodeFromJsonElement(AppIconDto.serializer(), el)
  }.getOrNull()

  fun parseAppLaunchResultJson(raw: String): AppLaunchResultDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    if (el !is JsonObject || !el.containsKey("desktop_id")) return@runCatching null
    json.decodeFromJsonElement(AppLaunchResultDto.serializer(), el)
  }.getOrNull()

  fun parseAudioState(payload: JsonElement?): AudioStateDto? {
    if (payload == null || payload !is JsonObject) return null
    if (!payload.containsKey("sinks") && !payload.containsKey("app_streams")) return null
    if (payload.containsKey("displays") || payload.containsKey("devices") || payload.containsKey("has_active_player")) {
      return null
    }
    return runCatching {
      val raw = json.decodeFromJsonElement(AudioStateDto.serializer(), payload)
      raw.copy(
        micVolume = raw.micVolume.coerceIn(0, 100),
        sinks = raw.sinks.map { it.copy(volume = it.volume.coerceIn(0, 100)) },
        sources = raw.sources.map { it.copy(volume = it.volume.coerceIn(0, 100)) },
        appStreams = raw.appStreams.map { it.copy(volume = it.volume.coerceIn(0, 100)) },
      )
    }.getOrNull()
  }

  fun parseAudioStateJson(raw: String): AudioStateDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    parseAudioState(el)
  }.getOrNull()

  fun parsePowerState(payload: JsonElement?): PowerStateDto? {
    if (payload == null || payload !is JsonObject) return null
    if (!payload.containsKey("profile_available") && !payload.containsKey("fan") && !payload.containsKey("actions")) {
      return null
    }
    if (payload.containsKey("displays") || payload.containsKey("devices") || payload.containsKey("sinks") || payload.containsKey("has_active_player")) {
      return null
    }
    return runCatching {
      val raw = json.decodeFromJsonElement(PowerStateDto.serializer(), payload)
      raw.copy(
        fan = raw.fan.copy(
          fans = raw.fan.fans.map { f -> f.copy(rpm = f.rpm.coerceAtLeast(0)) },
        ),
        resources = raw.resources?.let { r ->
          r.copy(
            cpuPercent = r.cpuPercent?.coerceIn(0.0, 100.0),
            memoryUsedBytes = r.memoryUsedBytes.coerceAtLeast(0L),
            memoryTotalBytes = r.memoryTotalBytes.coerceAtLeast(0L),
            memoryPercent = r.memoryPercent.coerceIn(0.0, 100.0),
            swapUsedBytes = r.swapUsedBytes.coerceAtLeast(0L),
            swapTotalBytes = r.swapTotalBytes.coerceAtLeast(0L),
            diskUsedBytes = r.diskUsedBytes.coerceAtLeast(0L),
            diskTotalBytes = r.diskTotalBytes.coerceAtLeast(0L),
            diskPercent = r.diskPercent.coerceIn(0.0, 100.0),
            disks = r.disks.map { d ->
              d.copy(
                mount = d.mount.trim().ifBlank { "/" },
                usedBytes = d.usedBytes.coerceAtLeast(0L),
                totalBytes = d.totalBytes.coerceAtLeast(0L),
                percent = d.percent.coerceIn(0.0, 100.0),
              )
            },
            netRxBytesPerSec = r.netRxBytesPerSec?.coerceAtLeast(0L),
            netTxBytesPerSec = r.netTxBytesPerSec?.coerceAtLeast(0L),
            uptimeSec = r.uptimeSec.coerceAtLeast(0L),
          )
        },
      )
    }.getOrNull()
  }

  fun parsePowerStateJson(raw: String): PowerStateDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    parsePowerState(el)
  }.getOrNull()

  fun parseNotificationEvent(payload: JsonElement?): NotificationEventDto? {
    if (payload == null || payload !is JsonObject) return null
    if (!payload.containsKey("summary") && !payload.containsKey("body") && !payload.containsKey("app_name")) {
      return null
    }
    return runCatching {
      val raw = json.decodeFromJsonElement(NotificationEventDto.serializer(), payload)
      val appName = raw.appName.trim().ifBlank { "Ubuntu" }.take(64)
      val summary = raw.summary.trim().take(160)
      val body = raw.body.trim().take(400)
      if (summary.isEmpty() && body.isEmpty()) return@runCatching null
      val urgency = when (raw.urgency.trim().lowercase()) {
        "low" -> "low"
        "critical" -> "critical"
        else -> "normal"
      }
      raw.copy(
        id = raw.id.trim().ifBlank { "notif-${System.currentTimeMillis()}-${fallbackNotificationSeq.incrementAndGet()}" },
        appName = appName,
        summary = summary,
        body = body,
        replacesId = raw.replacesId.coerceAtLeast(0L),
        urgency = urgency,
        timestamp = raw.timestamp.coerceAtLeast(0L),
      )
    }.getOrNull()
  }

  fun parseNotificationEventJson(raw: String): NotificationEventDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    parseNotificationEvent(el)
  }.getOrNull()

  fun parseWindowsState(payload: JsonElement?): WindowsStateDto? {
    if (payload == null || payload !is JsonObject) return null
    if (!payload.containsKey("windows") && !(payload.containsKey("setup_required") && payload.containsKey("bridge_version"))) {
      return null
    }
    if (
      payload.containsKey("displays") ||
      payload.containsKey("devices") ||
      payload.containsKey("sinks") ||
      payload.containsKey("has_active_player") ||
      payload.containsKey("profile_available") ||
      payload.containsKey("apps") ||
      payload.containsKey("profiles")
    ) {
      return null
    }
    return runCatching {
      val normalized = if (payload["windows"] is JsonNull) {
        JsonObject(payload + ("windows" to JsonArray(emptyList())))
      } else {
        payload
      }
      val raw = json.decodeFromJsonElement(WindowsStateDto.serializer(), normalized)
      val boundedWorkspaceCount = raw.workspaceCount.coerceIn(1, 32)
      val boundedWindows = raw.windows
        .asSequence()
        .mapNotNull { w ->
          val cleanId = w.id.trim().take(128)
          if (cleanId.isEmpty()) return@mapNotNull null
          w.copy(
            id = cleanId,
            title = w.title.trim().take(160),
            appName = w.appName.trim().take(80),
            desktopId = w.desktopId.trim().take(128),
            iconId = w.iconId.trim().take(128),
            workspaceIndex = w.workspaceIndex.coerceAtLeast(-1),
            monitorIndex = w.monitorIndex.coerceAtLeast(0),
            monitorName = w.monitorName.trim().take(64),
          )
        }
        .distinctBy { it.id }
        .take(64)
        .toList()
      raw.copy(
        setupHint = raw.setupHint.trim().take(240),
        bridgeVersion = raw.bridgeVersion.trim().take(32),
        activeWorkspace = raw.activeWorkspace.coerceIn(0, boundedWorkspaceCount - 1),
        workspaceCount = boundedWorkspaceCount,
        focusedWindowId = raw.focusedWindowId.trim().take(128),
        windows = boundedWindows,
      )
    }.getOrNull()
  }

  fun parseWindowsStateJson(raw: String): WindowsStateDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    parseWindowsState(el)
  }.getOrNull()

  internal fun sanitizeExtensionText(raw: String, maxLen: Int): String {
    if (raw.isEmpty() || maxLen <= 0) return ""
    val sb = StringBuilder(raw.length.coerceAtMost(maxLen * 2))
    var pendingSpace = false
    for (ch in raw) {
      val code = ch.code
      when {
        ch == '\r' || ch == '\n' || ch == '\t' -> {
          if (sb.isNotEmpty()) pendingSpace = true
        }
        code in 0x0000..0x001F || code in 0x007F..0x009F -> Unit
        Character.getType(ch).toByte() == Character.FORMAT -> Unit
        ch.isWhitespace() -> {
          if (sb.isNotEmpty()) pendingSpace = true
        }
        else -> {
          if (pendingSpace) {
            if (sb.length < maxLen) {
              sb.append(' ')
            }
            pendingSpace = false
          }
          if (sb.length < maxLen) {
            sb.append(ch)
          } else {
            break
          }
        }
      }
    }
    return sb.toString().trim().take(maxLen)
  }

  private fun JsonObject.optionalStringField(key: String): String =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""

  private fun JsonObject.optionalBooleanField(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull() ?: false

  private fun JsonObject.optionalIntField(key: String): Int? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull()

  private fun JsonObject.optionalLongField(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()

  internal const val MAX_EXTENSIONS_COUNT = 32
  private const val MAX_RAW_EXTENSIONS_SCAN = 128
  private const val MAX_EXTENSION_TILE_ACTIONS = 32
  private const val MAX_EXTENSION_PARAM_FIELDS = 16
  private const val MAX_EXTENSION_VARS_COUNT = 32
  private const val MAX_EXTENSION_VARS_SCAN = 128
  private const val MAX_EXTENSION_VAR_TEXT_LEN = 120

  private fun JsonObject.optionalStringListField(
    key: String,
    itemMaxLen: Int,
    maxItems: Int,
  ): List<String> {
    if (maxItems <= 0) return emptyList()
    val array = this[key] as? JsonArray ?: return emptyList()
    val scanCap = maxItems * 4
    return array
      .asSequence()
      .take(scanCap)
      .mapNotNull { el -> (el as? JsonPrimitive)?.takeIf { it.isString }?.content }
      .map { sanitizeExtensionText(it, itemMaxLen) }
      .filter { it.isNotEmpty() }
      .distinct()
      .take(maxItems)
      .toList()
  }

  private fun parseExtensionParamFields(rawArray: JsonElement?): List<HostExtensionParamField> {
    val array = rawArray as? JsonArray ?: return emptyList()
    val seenKeys = HashSet<String>(MAX_EXTENSION_PARAM_FIELDS)
    return array
      .asSequence()
      .take(MAX_EXTENSION_PARAM_FIELDS * 4)
      .mapNotNull { elem ->
        val obj = elem as? JsonObject ?: return@mapNotNull null
        val key = sanitizeExtensionText(obj.optionalStringField("key"), 64)
        if (key.isEmpty() || !seenKeys.add(key)) return@mapNotNull null
        val label = sanitizeExtensionText(obj.optionalStringField("label"), 80).ifBlank { key }
        val rawType = sanitizeExtensionText(obj.optionalStringField("type"), 16).lowercase()
        val type = when (rawType) {
          HostExtensionParamField.TYPE_STRING,
          HostExtensionParamField.TYPE_INT,
          HostExtensionParamField.TYPE_BOOL,
          HostExtensionParamField.TYPE_ENUM,
          -> rawType
          else -> HostExtensionParamField.TYPE_STRING
        }
        val min = obj.optionalIntField("min")
        val max = obj.optionalIntField("max")
        val maxLength = (obj.optionalIntField("max_length") ?: 0).coerceIn(0, 1024)
        val options = obj.optionalStringListField("options", itemMaxLen = 64, maxItems = 32)
        HostExtensionParamField(
          key = key,
          label = label,
          type = type,
          required = obj.optionalBooleanField("required"),
          defaultValue = sanitizeExtensionText(obj.optionalStringField("default"), 120),
          placeholder = sanitizeExtensionText(obj.optionalStringField("placeholder"), 80),
          min = min,
          max = if (min != null && max != null && max < min) min else max,
          maxLength = maxLength,
          options = options,
        )
      }
      .take(MAX_EXTENSION_PARAM_FIELDS)
      .toList()
  }

  private fun parseExtensionTileActions(rawArray: JsonElement?): List<HostExtensionTileAction> {
    val array = rawArray as? JsonArray ?: return emptyList()
    val seenActions = HashSet<String>(MAX_EXTENSION_TILE_ACTIONS)
    return array
      .asSequence()
      .take(MAX_EXTENSION_TILE_ACTIONS * 4)
      .mapNotNull { elem ->
        val obj = elem as? JsonObject ?: return@mapNotNull null
        val action = sanitizeExtensionText(obj.optionalStringField("action"), 64)
        if (action.isEmpty() || !seenActions.add(action)) return@mapNotNull null
        val label = sanitizeExtensionText(obj.optionalStringField("label"), 80).ifBlank { action }
        val rawKind = sanitizeExtensionText(obj.optionalStringField("kind"), 16).lowercase()
        val kind = if (rawKind == HostExtensionTileAction.KIND_TOGGLE) {
          HostExtensionTileAction.KIND_TOGGLE
        } else {
          HostExtensionTileAction.KIND_TRIGGER
        }
        HostExtensionTileAction(
          action = action,
          label = label,
          description = sanitizeExtensionText(obj.optionalStringField("description"), 160),
          icon = sanitizeExtensionText(obj.optionalStringField("icon"), 32).lowercase(),
          kind = kind,
          stateVar = sanitizeExtensionText(obj.optionalStringField("state_var"), 64),
          badgeVar = sanitizeExtensionText(obj.optionalStringField("badge_var"), 64),
          accent = sanitizeExtensionText(obj.optionalStringField("accent"), 24).lowercase(),
          confirm = obj.optionalBooleanField("confirm"),
          confirmTitle = sanitizeExtensionText(obj.optionalStringField("confirm_title"), 80),
          confirmBody = sanitizeExtensionText(obj.optionalStringField("confirm_body"), 200),
          paramsSchema = parseExtensionParamFields(obj["params_schema"]),
        )
      }
      .take(MAX_EXTENSION_TILE_ACTIONS)
      .toList()
  }

  private fun parseExtensionVariables(rawArray: JsonElement?): List<HostExtensionVariable> {
    val array = rawArray as? JsonArray ?: return emptyList()
    val seenKeys = HashSet<String>(MAX_EXTENSION_VARS_COUNT)
    return array
      .asSequence()
      .take(MAX_EXTENSION_VARS_COUNT * 4)
      .mapNotNull { elem ->
        val obj = elem as? JsonObject ?: return@mapNotNull null
        val key = sanitizeExtensionText(obj.optionalStringField("key"), 64)
        if (key.isEmpty() || !seenKeys.add(key)) return@mapNotNull null
        val label = sanitizeExtensionText(obj.optionalStringField("label"), 80).ifBlank { key }
        val type = sanitizeExtensionText(obj.optionalStringField("type"), 32).lowercase().ifBlank { "string" }
        val unit = sanitizeExtensionText(obj.optionalStringField("unit"), 16)
        HostExtensionVariable(
          key = key,
          label = label,
          type = type,
          unit = unit,
        )
      }
      .take(MAX_EXTENSION_VARS_COUNT)
      .toList()
  }

  fun parseExtensionsState(payload: JsonElement?): HostExtensionsState {
    if (payload == null || payload !is JsonObject) {
      return HostExtensionsState(synced = true, extensions = emptyList())
    }
    val rawExtensions = payload["extensions"] as? JsonArray
      ?: return HostExtensionsState(synced = true, extensions = emptyList())

    val seenIds = HashSet<String>(MAX_EXTENSIONS_COUNT)
    val bounded = rawExtensions
      .asSequence()
      .take(MAX_RAW_EXTENSIONS_SCAN)
      .mapNotNull { elem ->
        val obj = elem as? JsonObject ?: return@mapNotNull null
        val cleanId = sanitizeExtensionText(obj.optionalStringField("id"), 64)
        if (cleanId.isEmpty() || !seenIds.add(cleanId)) return@mapNotNull null
        val cleanName = sanitizeExtensionText(obj.optionalStringField("name"), 80).ifBlank { cleanId }
        val cleanVersion = sanitizeExtensionText(obj.optionalStringField("version"), 32)
        val cleanError = sanitizeExtensionText(obj.optionalStringField("error"), 200)
        val cleanIconId = sanitizeExtensionText(obj.optionalStringField("icon_id"), 64)
        val rawStatus = sanitizeExtensionText(obj.optionalStringField("status"), 32).lowercase()
        val normalizedStatus = when (rawStatus) {
          HostExtensionInfo.STATUS_RUNNING -> HostExtensionInfo.STATUS_RUNNING
          HostExtensionInfo.STATUS_DISABLED -> HostExtensionInfo.STATUS_DISABLED
          HostExtensionInfo.STATUS_PENDING_APPROVAL -> HostExtensionInfo.STATUS_PENDING_APPROVAL
          HostExtensionInfo.STATUS_ERROR -> HostExtensionInfo.STATUS_ERROR
          else -> if (cleanError.isNotEmpty()) HostExtensionInfo.STATUS_ERROR else HostExtensionInfo.STATUS_DISABLED
        }
        HostExtensionInfo(
          id = cleanId,
          name = cleanName,
          version = cleanVersion,
          status = normalizedStatus,
          actions = obj.optionalStringListField("actions", itemMaxLen = 64, maxItems = 32),
          stateTypes = obj.optionalStringListField("state_types", itemMaxLen = 64, maxItems = 16),
          error = cleanError,
          iconId = cleanIconId,
          tileActions = parseExtensionTileActions(obj["tile_actions"]),
          variables = parseExtensionVariables(obj["variables"]),
        )
      }
      .take(MAX_EXTENSIONS_COUNT)
      .toList()

    return HostExtensionsState(
      synced = true,
      extensions = bounded,
    )
  }

  fun parseExtensionsStateJson(raw: String): HostExtensionsState = runCatching {
    val el = json.parseToJsonElement(raw)
    parseExtensionsState(el)
  }.getOrDefault(HostExtensionsState(synced = true, extensions = emptyList()))

  fun parseExtensionVarsState(payload: JsonElement?): ExtensionVarsStateDto? {
    if (payload == null || payload !is JsonObject) return null
    val extensionId = sanitizeExtensionText(payload.optionalStringField("extension_id"), 64)
    if (extensionId.isEmpty()) return null
    val rawVars = payload["variables"]
    val varsObj = when (rawVars) {
      null, is JsonNull -> null
      is JsonObject -> rawVars
      else -> return null
    }
    val cleanedVars = LinkedHashMap<String, String>()
    if (varsObj != null) {
      var scanned = 0
      for ((rawKey, rawVal) in varsObj) {
        if (scanned >= MAX_EXTENSION_VARS_SCAN || cleanedVars.size >= MAX_EXTENSION_VARS_COUNT) break
        scanned++
        val key = sanitizeExtensionText(rawKey, MAX_EXTENSION_VAR_TEXT_LEN)
        if (key.isEmpty() || cleanedVars.containsKey(key)) continue
        val prim = rawVal as? JsonPrimitive ?: continue
        if (!prim.isString) continue
        val value = sanitizeExtensionText(prim.content, MAX_EXTENSION_VAR_TEXT_LEN)
        cleanedVars[key] = value
      }
    }
    val updatedAt = (payload.optionalLongField("updated_at") ?: 0L).coerceAtLeast(0L)
    return ExtensionVarsStateDto(
      extensionId = extensionId,
      variables = cleanedVars,
      updatedAt = updatedAt,
    )
  }

  fun parseExtensionVarsStateJson(raw: String): ExtensionVarsStateDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    parseExtensionVarsState(el)
  }.getOrNull()

  fun parseWebProfilesJson(raw: String): WebProfilesDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    if (el !is JsonObject || !el.containsKey("profiles")) return@runCatching null
    json.decodeFromJsonElement(WebProfilesDto.serializer(), el)
  }.getOrNull()

  fun parseWebOpenUrlResultJson(raw: String): WebOpenUrlResultDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    if (el !is JsonObject || !el.containsKey("opened")) return@runCatching null
    json.decodeFromJsonElement(WebOpenUrlResultDto.serializer(), el)
  }.getOrNull()

  fun parseConnectRequest(bytes: ByteArray): ConnectRequestPacket? = runCatching {
    val packet = json.decodeFromString(ConnectRequestPacket.serializer(), String(bytes, Charsets.UTF_8))
    if (packet.type != TYPE_CONNECT_REQ) null else packet
  }.getOrNull()

  fun encodeDiscoverRequest(): ByteArray =
    json.encodeToString(DiscoverRequestDto()).toByteArray(Charsets.UTF_8)

  fun parseDiscoverResponse(bytes: ByteArray): DiscoverResponseDto? = runCatching {
    val resp = json.decodeFromString(DiscoverResponseDto.serializer(), String(bytes, Charsets.UTF_8))
    val validType = resp.type == TYPE_DISCOVER_RESP
    val validService = resp.service.isBlank() || resp.service == SERVICE_NAME
    val validProtocol = resp.protocolVersion.isBlank() || resp.protocolVersion == VERSION
    if (validType && validService && validProtocol) resp else null
  }.getOrNull()

  fun encodeDisconnect(reason: String): ByteArray =
    encodeEnvelope(TYPE_DISCONNECT, json.encodeToJsonElement(DisconnectPayloadDto(reason = reason)))

  fun parseDisconnectPayload(payload: JsonElement?): DisconnectPayloadDto? {
    if (payload == null || payload !is JsonObject) return null
    return runCatching {
      json.decodeFromJsonElement(DisconnectPayloadDto.serializer(), payload)
    }.getOrNull()
  }
}
