package com.ucp.client.data.protocol

import org.json.JSONObject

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
  const val TYPE_CONNECT_REQ = "connect_req"

  const val STATUS_APPROVED = "approved"
  const val STATUS_PENDING_APPROVAL = "pending_approval"
  const val STATUS_REJECTED = "rejected"
  const val STATUS_ERROR = "error"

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

  data class ConnectRequestPacket(
    val protocolVersion: String,
    val hostId: String,
    val hostName: String,
    val targetDeviceId: String,
    val tcpPort: Int,
    val timestamp: Long,
    val signatureBase64: String,
  )

  fun parseConnectRequest(bytes: ByteArray): ConnectRequestPacket? = runCatching {
    val root = JSONObject(String(bytes, Charsets.UTF_8))
    if (root.optString("type") != TYPE_CONNECT_REQ) return null
    ConnectRequestPacket(
      protocolVersion = root.optString("protocol_version"),
      hostId = root.optString("host_id"),
      hostName = root.optString("host_name"),
      targetDeviceId = root.optString("target_device_id"),
      tcpPort = root.optInt("tcp_port", 0),
      timestamp = root.optLong("timestamp", 0L),
      signatureBase64 = root.optString("signature"),
    )
  }.getOrNull()

  fun encodeEnvelope(type: String, payload: JSONObject? = null): ByteArray {
    val root = JSONObject().put("type", type)
    if (payload != null) {
      root.put("payload", payload)
    }
    return root.toString().toByteArray(Charsets.UTF_8)
  }

  fun decodeEnvelope(bytes: ByteArray): Pair<String, JSONObject> {
    val root = JSONObject(String(bytes, Charsets.UTF_8))
    val type = root.optString("type", "")
    val payload = root.optJSONObject("payload") ?: JSONObject()
    return type to payload
  }

  fun buildHandshakeRequest(
    deviceId: String,
    deviceName: String,
    publicKeyBase64: String,
    timestamp: Long,
    signatureBase64: String,
  ): ByteArray {
    val payload = JSONObject()
      .put("protocol_version", VERSION)
      .put("device_id", deviceId)
      .put("device_name", deviceName)
      .put("public_key", publicKeyBase64)
      .put("timestamp", timestamp)
      .put("signature", signatureBase64)
    return encodeEnvelope(TYPE_HANDSHAKE_REQ, payload)
  }

  fun buildChallengeResponse(signatureBase64: String): ByteArray {
    val payload = JSONObject()
      .put("protocol_version", VERSION)
      .put("signature_base64", signatureBase64)
    return encodeEnvelope(TYPE_CHALLENGE_RESP, payload)
  }

  fun buildMacroCommand(macroId: String, action: String): ByteArray {
    val payload = JSONObject()
      .put("macro_id", macroId)
      .put("action", action)
    return encodeEnvelope(TYPE_MACRO_CMD, payload)
  }
}
