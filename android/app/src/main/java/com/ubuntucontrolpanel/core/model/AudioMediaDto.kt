package com.ubuntucontrolpanel.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AudioStatusDto(
    @SerialName("volume_percent") val volumePercent: Int,
    @SerialName("is_muted") val isMuted: Boolean,
    @SerialName("active_sink") val activeSink: String? = null
)

@Serializable
data class SetVolumeRequest(
    @SerialName("volume_percent") val volumePercent: Int
)

@Serializable
data class SetMuteRequest(
    @SerialName("mute") val mute: Boolean
)

@Serializable
data class MediaStatusDto(
    @SerialName("player_name") val playerName: String,
    @SerialName("playback_status") val playbackStatus: String,
    @SerialName("track") val track: TrackDto? = null
)

@Serializable
data class TrackDto(
    @SerialName("title") val title: String,
    @SerialName("artist") val artist: String,
    @SerialName("album") val album: String? = null
)
