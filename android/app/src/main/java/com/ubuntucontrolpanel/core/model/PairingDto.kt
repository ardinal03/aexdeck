package com.ubuntucontrolpanel.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class PairRequest(
    @SerialName("pin") val pin: String,
    @SerialName("client_name") val clientName: String = "Huawei MatePad 11.5",
    @SerialName("pairing_method") val pairingMethod: String = "PIN"
)

@Serializable
data class PairResponse(
    @SerialName("auth_token") val authToken: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("paired_at") val pairedAt: Long,
    @SerialName("tls_fingerprint") val tlsFingerprint: String = ""
)