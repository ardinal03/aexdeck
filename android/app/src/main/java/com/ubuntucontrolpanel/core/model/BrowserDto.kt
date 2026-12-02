package com.ubuntucontrolpanel.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class BrowserStatusDto(
    @SerialName("active_tab_id") val activeTabId: String? = null,
    @SerialName("tabs") val tabs: List<ChromeTabDto> = emptyList()
)

@Serializable
data class ChromeTabDto(
    @SerialName("id") val id: String,
    @SerialName("index") val index: Int,
    @SerialName("title") val title: String,
    @SerialName("url") val url: String,
    @SerialName("favicon_url") val faviconUrl: String? = null,
    @SerialName("is_active") val isActive: Boolean = false
)

@Serializable
data class NewTabRequest(
    @SerialName("url") val url: String? = null
)

@Serializable
data class ActivateTabIndexDto(
    @SerialName("active_tab_id") val activeTabId: String? = null,
    @SerialName("index") val index: Int,
    @SerialName("message") val message: String? = null
)

