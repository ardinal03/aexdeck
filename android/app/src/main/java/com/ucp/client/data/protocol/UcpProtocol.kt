package com.ucp.client.data.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement

object UcpProtocol {
  const val VERSION = "ucp-1"
  const val TIMESTAMP_WINDOW_SECONDS = 300L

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
  const val TYPE_CONNECT_REQ = "connect_req"
  const val TYPE_DISCOVER_REQ = "discover_req"
  const val TYPE_DISCOVER_RESP = "discover_resp"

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
  data class ConnectRequestPacket(
    val type: String = "",
    @SerialName("protocol_version") val protocolVersion: String = "",
    @SerialName("host_id") val hostId: String = "",
    @SerialName("host_name") val hostName: String = "",
    @SerialName("target_device_id") val targetDeviceId: String = "",
    @SerialName("tcp_port") val tcpPort: Int = 0,
    val timestamp: Long = 0L,
    @SerialName("signature") val signatureBase64: String = "",
  )

  @Serializable
  data class DiscoverRequestDto(
    val type: String = TYPE_DISCOVER_REQ,
  )

  @Serializable
  data class DiscoverResponseDto(
    val type: String = "",
    @SerialName("host_id") val hostId: String = "",
    @SerialName("tcp_port") val tcpPort: Int = 0,
    @SerialName("host_name") val hostName: String = "",
  )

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
  ): ByteArray = "$VERSION\n$TYPE_CONNECT_REQ\n$hostId\n$targetDeviceId\n$tcpPort\n$timestamp"
    .toByteArray(Charsets.UTF_8)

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
      json.decodeFromJsonElement(MediaStateDto.serializer(), payload)
    }.getOrNull()
  }

  fun parseMediaStateJson(raw: String): MediaStateDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    parseMediaState(el)
  }.getOrNull()

  fun parseMediaArtworkJson(raw: String): MediaArtworkDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    if (el !is JsonObject || !el.containsKey("data_base64")) return@runCatching null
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
    json.decodeFromJsonElement(AppsCatalogDto.serializer(), el)
  }.getOrNull()

  fun parseAppIconJson(raw: String): AppIconDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    if (el !is JsonObject || !el.containsKey("data_base64")) return@runCatching null
    json.decodeFromJsonElement(AppIconDto.serializer(), el)
  }.getOrNull()

  fun parseAppLaunchResultJson(raw: String): AppLaunchResultDto? = runCatching {
    val el = json.parseToJsonElement(raw)
    if (el !is JsonObject || !el.containsKey("desktop_id")) return@runCatching null
    json.decodeFromJsonElement(AppLaunchResultDto.serializer(), el)
  }.getOrNull()

  fun parseConnectRequest(bytes: ByteArray): ConnectRequestPacket? = runCatching {
    val packet = json.decodeFromString(ConnectRequestPacket.serializer(), String(bytes, Charsets.UTF_8))
    if (packet.type != TYPE_CONNECT_REQ) null else packet
  }.getOrNull()

  fun encodeDiscoverRequest(): ByteArray =
    json.encodeToString(DiscoverRequestDto()).toByteArray(Charsets.UTF_8)

  fun parseDiscoverResponse(bytes: ByteArray): DiscoverResponseDto? = runCatching {
    val resp = json.decodeFromString(DiscoverResponseDto.serializer(), String(bytes, Charsets.UTF_8))
    if (resp.type != TYPE_DISCOVER_RESP) null else resp
  }.getOrNull()
}
