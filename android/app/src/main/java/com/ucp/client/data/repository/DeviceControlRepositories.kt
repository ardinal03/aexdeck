package com.ucp.client.data.repository

import com.ucp.client.data.protocol.UcpProtocol
import com.ucp.client.data.remote.UcpTlsClient
import com.ucp.client.domain.model.AudioState
import com.ucp.client.domain.model.BatteryState
import com.ucp.client.domain.model.DisplayState
import com.ucp.client.domain.model.FanMode
import com.ucp.client.domain.model.MacroResult
import com.ucp.client.domain.model.PowerProfile
import com.ucp.client.domain.model.PowerState
import com.ucp.client.domain.model.SystemPowerAction
import com.ucp.client.domain.repository.AudioRepository
import com.ucp.client.domain.repository.BatteryRepository
import com.ucp.client.domain.repository.DisplayRepository
import com.ucp.client.domain.repository.PowerRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.encodeToJsonElement

@Singleton
class DisplayRepositoryImpl @Inject constructor(
  private val tlsClient: UcpTlsClient,
) : DisplayRepository {
  override val displayState: StateFlow<DisplayState> = tlsClient.displayState

  override suspend fun getDisplay(): MacroResult =
    tlsClient.sendMacro(macroId = "display-get", action = "display_get")

  override suspend fun refreshDisplay(): MacroResult =
    tlsClient.sendMacro(macroId = "display-refresh", action = "display_refresh")

  override suspend fun setDisplayBrightness(displayId: String, brightness: Int): MacroResult =
    tlsClient.sendMacro(
      macroId = "display-set-brightness",
      action = "display_set_brightness",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.DisplaySetBrightnessParamsDto(
          displayId = displayId,
          brightness = brightness.coerceIn(0, 100),
        ),
      ),
    )

  override suspend fun setAllBrightness(brightness: Int): MacroResult =
    tlsClient.sendMacro(
      macroId = "display-set-brightness-all",
      action = "display_set_brightness",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.DisplaySetBrightnessParamsDto(
          target = "all",
          brightness = brightness.coerceIn(0, 100),
        ),
      ),
    )

  override suspend fun setNightLight(enabled: Boolean?, temperature: Int?): MacroResult =
    tlsClient.sendMacro(
      macroId = "display-set-night-light",
      action = "display_set_night_light",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.DisplaySetNightLightParamsDto(
          enabled = enabled,
          temperature = temperature,
        ),
      ),
    )
}

@Singleton
class BatteryRepositoryImpl @Inject constructor(
  private val tlsClient: UcpTlsClient,
) : BatteryRepository {
  override val batteryState: StateFlow<BatteryState> = tlsClient.batteryState

  override suspend fun getBattery(): MacroResult =
    tlsClient.sendMacro(macroId = "battery-get", action = "battery_get")

  override suspend fun refreshBattery(): MacroResult =
    tlsClient.sendMacro(macroId = "battery-refresh", action = "battery_refresh")
}

@Singleton
class PowerRepositoryImpl @Inject constructor(
  private val tlsClient: UcpTlsClient,
) : PowerRepository {
  override val powerState: StateFlow<PowerState> = tlsClient.powerState

  override suspend fun getPower(): MacroResult =
    tlsClient.sendMacro(macroId = "power-get", action = "power_get")

  override suspend fun refreshPower(): MacroResult =
    tlsClient.sendMacro(macroId = "power-refresh", action = "power_refresh")

  override suspend fun setPowerProfile(profile: PowerProfile): MacroResult =
    tlsClient.sendMacro(
      macroId = "power-set-profile-${profile.wireValue}",
      action = "power_set_profile",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.PowerSetProfileParamsDto(profile = profile.wireValue),
      ),
    )

  override suspend fun setFanMode(mode: FanMode): MacroResult =
    tlsClient.sendMacro(
      macroId = "fan-set-mode-${mode.wireValue}",
      action = "fan_set_mode",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.FanSetModeParamsDto(mode = mode.wireValue),
      ),
    )

  override suspend fun executePowerAction(action: SystemPowerAction): MacroResult =
    tlsClient.sendMacro(
      macroId = "power-action-${action.wireAction}",
      action = action.wireAction,
    )
}

@Singleton
class AudioRepositoryImpl @Inject constructor(
  private val tlsClient: UcpTlsClient,
) : AudioRepository {
  override val audioState: StateFlow<AudioState> = tlsClient.audioState

  override suspend fun getAudio(): MacroResult =
    tlsClient.sendMacro(macroId = "audio-get", action = "audio_get")

  override suspend fun refreshAudio(): MacroResult =
    tlsClient.sendMacro(macroId = "audio-refresh", action = "audio_refresh")

  override suspend fun setDefaultSink(sinkName: String, moveStreams: Boolean): MacroResult =
    tlsClient.sendMacro(
      macroId = "audio-set-default-sink",
      action = "audio_set_default_sink",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.AudioSetDefaultSinkParamsDto(sinkName = sinkName, moveStreams = moveStreams),
      ),
    )

  override suspend fun setDefaultSource(sourceName: String, moveStreams: Boolean): MacroResult =
    tlsClient.sendMacro(
      macroId = "audio-set-default-source",
      action = "audio_set_default_source",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.AudioSetDefaultSourceParamsDto(sourceName = sourceName, moveStreams = moveStreams),
      ),
    )

  override suspend fun setMicVolume(volume: Int): MacroResult =
    tlsClient.sendMacro(
      macroId = "audio-set-mic-volume",
      action = "audio_set_mic_volume",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.AudioSetMicVolumeParamsDto(volume = volume.coerceIn(0, 100)),
      ),
    )

  override suspend fun toggleMicMute(): MacroResult =
    tlsClient.sendMacro(macroId = "audio-toggle-mic-mute", action = "audio_toggle_mic_mute")

  override suspend fun setMicMute(muted: Boolean): MacroResult =
    tlsClient.sendMacro(
      macroId = "audio-set-mic-mute",
      action = "audio_set_mic_mute",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.AudioSetMicMuteParamsDto(muted = muted),
      ),
    )

  override suspend fun setAppVolume(streamId: Int, volume: Int): MacroResult =
    tlsClient.sendMacro(
      macroId = "audio-set-app-volume-$streamId",
      action = "audio_set_app_volume",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.AudioSetAppVolumeParamsDto(streamId = streamId, volume = volume.coerceIn(0, 100)),
      ),
    )

  override suspend fun setAppMute(streamId: Int, muted: Boolean): MacroResult =
    tlsClient.sendMacro(
      macroId = "audio-set-app-mute-$streamId",
      action = "audio_set_app_mute",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.AudioSetAppMuteParamsDto(streamId = streamId, muted = muted),
      ),
    )

  override suspend fun moveAppSink(streamId: Int, sinkName: String): MacroResult =
    tlsClient.sendMacro(
      macroId = "audio-move-app-sink-$streamId",
      action = "audio_move_app_sink",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.AudioMoveAppSinkParamsDto(streamId = streamId, sinkName = sinkName),
      ),
    )
}
