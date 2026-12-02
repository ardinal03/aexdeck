package com.ubuntucontrolpanel.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AppLaunchDto(
    @SerialName("app_id") val appId: String,
    @SerialName("status") val status: String,
    @SerialName("pid") val pid: Int
)
