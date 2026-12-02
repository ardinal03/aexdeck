package com.ubuntucontrolpanel.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class MacroDto(
    @SerialName("id") val id: String,
    @SerialName("name") val name: String,
    @SerialName("icon") val icon: String,
    @SerialName("description") val description: String,
    @SerialName("category") val category: String? = null
)

@Serializable
data class MacroExecuteResponse(
    @SerialName("macro_id") val macroId: String,
    @SerialName("executed") val executed: Boolean,
    @SerialName("pid") val pid: Int? = null
)
