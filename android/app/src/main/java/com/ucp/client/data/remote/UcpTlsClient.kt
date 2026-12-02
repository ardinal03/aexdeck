package com.ucp.client.data.remote

import android.annotation.SuppressLint
import com.ucp.client.data.crypto.Ed25519Crypto
import com.ucp.client.data.crypto.Ed25519IdentityManager
import com.ucp.client.data.protocol.FrameCodec
import com.ucp.client.data.protocol.UcpProtocol
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.model.MacroResult
import java.io.IOException
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Singleton
class UcpTlsClient @Inject constructor(
  private val identityManager: Ed25519IdentityManager,
) {
  private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
  val state: StateFlow<ConnectionState> = _state.asStateFlow()

  private val ioMutex = Mutex()
  private val connectMutex = Mutex()
  @Volatile private var socket: SSLSocket? = null
  @Volatile private var lastConnectedAtMs: Long = 0L

  suspend fun connect(host: DiscoveredHost) = withContext(Dispatchers.IO) {
    connectMutex.withLock {
      connectLocked(host)
    }
  }

  suspend fun handleHostWake(host: DiscoveredHost): Boolean = withContext(Dispatchers.IO) {
    when (val current = _state.value) {
      is ConnectionState.Connecting, is ConnectionState.PendingApproval -> return@withContext false
      is ConnectionState.Connected -> {
        if (current.hostId != host.hostId) return@withContext false
        if (System.currentTimeMillis() - lastConnectedAtMs < WAKE_COOLDOWN_MS) {
          return@withContext false
        }
        // Probe existing socket: if host disconnected us, ping fails immediately and we reconnect.
        if (ping().isSuccess) {
          return@withContext false
        }
      }
      ConnectionState.Disconnected, is ConnectionState.Error -> Unit
    }

    if (!connectMutex.tryLock()) {
      return@withContext false
    }
    try {
      connectLocked(host)
      true
    } finally {
      connectMutex.unlock()
    }
  }

  private fun connectLocked(host: DiscoveredHost) {
    disconnectInternal()
    _state.value = ConnectionState.Connecting(host)

    try {
      val tlsSocket = openTlsSocket(host.address, host.tcpPort)
      socket = tlsSocket

      val identity = identityManager.getIdentity()
      val nowSec = System.currentTimeMillis() / 1_000L
      val reqSignPayload = UcpProtocol.handshakeRequestSigningPayload(
        deviceId = identity.deviceId,
        deviceName = identity.deviceName,
        publicKeyBase64 = identity.publicKeyBase64,
        timestamp = nowSec,
      )
      val reqSigB64 = Ed25519Crypto.encodeBase64(identityManager.sign(reqSignPayload))

      // 1. Send handshake_req
      val handshakeReq = UcpProtocol.buildHandshakeRequest(
        deviceId = identity.deviceId,
        deviceName = identity.deviceName,
        publicKeyBase64 = identity.publicKeyBase64,
        timestamp = nowSec,
        signatureBase64 = reqSigB64,
      )
      FrameCodec.writeFrame(tlsSocket.outputStream, handshakeReq)

      // 2. Read challenge_req
      val (chType, chPayload) = UcpProtocol.decodeEnvelope(FrameCodec.readFrame(tlsSocket.inputStream))
      if (chType != UcpProtocol.TYPE_CHALLENGE_REQ) {
        val err = chPayload.optString("error").ifBlank { "Expected challenge_req, got $chType" }
        throw IOException(err)
      }
      if (chPayload.optString("protocol_version") != UcpProtocol.VERSION) {
        throw IOException("Unsupported challenge protocol version")
      }
      val challengeHex = chPayload.optString("challenge_hex")
      val challengeTs = chPayload.optLong("timestamp", 0L)
      val challengeHostSig = chPayload.optString("host_signature")
      if (challengeHex.isBlank() || challengeHostSig.isBlank()) {
        throw IOException("Missing challenge nonce or host signature")
      }
      validateTimestamp(challengeTs, "challenge")

      // 3. Send challenge_resp
      val challengeRespSig = Ed25519Crypto.encodeBase64(
        identityManager.sign(challengeHex.toByteArray(Charsets.UTF_8)),
      )
      FrameCodec.writeFrame(tlsSocket.outputStream, UcpProtocol.buildChallengeResponse(challengeRespSig))

      // 4. Read handshake_resp (may be pending_approval followed by approved/rejected/error)
      val firstResp = readAndVerifyHandshakeResponse(
        socket = tlsSocket,
        challengeHex = challengeHex,
        challengeTs = challengeTs,
        challengeHostSig = challengeHostSig,
      )

      when (firstResp.status) {
        UcpProtocol.STATUS_APPROVED -> {
          identityManager.pinHostPublicKey(firstResp.hostId, firstResp.hostPublicKey)
          tlsSocket.soTimeout = SESSION_READ_TIMEOUT_MS
          lastConnectedAtMs = System.currentTimeMillis()
          _state.value = ConnectionState.Connected(host, firstResp.hostId)
        }
        UcpProtocol.STATUS_PENDING_APPROVAL -> {
          _state.value = ConnectionState.PendingApproval(host, firstResp.hostId)
          tlsSocket.soTimeout = PENDING_APPROVAL_TIMEOUT_MS
          val finalResp = readAndVerifyHandshakeResponse(
            socket = tlsSocket,
            challengeHex = challengeHex,
            challengeTs = challengeTs,
            challengeHostSig = challengeHostSig,
          )
          if (finalResp.status != UcpProtocol.STATUS_APPROVED) {
            throw IOException(finalResp.error.ifBlank { "Pairing ${finalResp.status}" })
          }
          identityManager.pinHostPublicKey(finalResp.hostId, finalResp.hostPublicKey)
          tlsSocket.soTimeout = SESSION_READ_TIMEOUT_MS
          lastConnectedAtMs = System.currentTimeMillis()
          _state.value = ConnectionState.Connected(host, finalResp.hostId)
        }
        else -> throw IOException(firstResp.error.ifBlank { "Handshake ${firstResp.status}" })
      }
    } catch (e: Exception) {
      disconnectInternal()
      _state.value = ConnectionState.Error(e.message ?: "Connection failed")
    }
  }

  suspend fun disconnect() = withContext(Dispatchers.IO) {
    disconnectInternal()
    _state.value = ConnectionState.Disconnected
  }

  suspend fun ping(): Result<Long> = withContext(Dispatchers.IO) {
    ioMutex.withLock {
      val s = socket ?: return@withLock Result.failure(IOException("Not connected"))
      runCatching {
        val startMs = System.currentTimeMillis()
        FrameCodec.writeFrame(s.outputStream, UcpProtocol.encodeEnvelope(UcpProtocol.TYPE_PING))
        val (type, _) = UcpProtocol.decodeEnvelope(FrameCodec.readFrame(s.inputStream))
        if (type != UcpProtocol.TYPE_PONG) {
          throw IOException("Expected pong, got $type")
        }
        System.currentTimeMillis() - startMs
      }.onFailure {
        disconnectInternal()
        _state.value = ConnectionState.Error(it.message ?: "Ping failed")
      }
    }
  }

  suspend fun sendMacro(macroId: String, action: String): MacroResult = withContext(Dispatchers.IO) {
    ioMutex.withLock {
      val s = socket ?: return@withLock MacroResult(success = false, error = "Not connected")
      try {
        val req = UcpProtocol.buildMacroCommand(macroId = macroId, action = action)
        FrameCodec.writeFrame(s.outputStream, req)
        val (type, payload) = UcpProtocol.decodeEnvelope(FrameCodec.readFrame(s.inputStream))
        if (type != UcpProtocol.TYPE_MACRO_RESP) {
          return@withLock MacroResult(success = false, error = "Unexpected response type: $type")
        }
        MacroResult(
          success = payload.optBoolean("success", false),
          output = payload.optString("output", ""),
          error = payload.optString("error", ""),
        )
      } catch (e: Exception) {
        disconnectInternal()
        _state.value = ConnectionState.Error(e.message ?: "Macro dispatch failed")
        MacroResult(success = false, error = e.message ?: "Macro dispatch failed")
      }
    }
  }

  private fun readAndVerifyHandshakeResponse(
    socket: SSLSocket,
    challengeHex: String,
    challengeTs: Long,
    challengeHostSig: String,
  ): VerifiedHandshakeResponse {
    val (type, payload) = UcpProtocol.decodeEnvelope(FrameCodec.readFrame(socket.inputStream))
    if (type != UcpProtocol.TYPE_HANDSHAKE_RESP) {
      throw IOException("Expected handshake_resp, got $type")
    }
    if (payload.optString("protocol_version") != UcpProtocol.VERSION) {
      throw IOException("Unsupported handshake response protocol version")
    }

    val status = payload.optString("status")
    val hostId = payload.optString("host_id")
    val hostPublicKeyB64 = payload.optString("host_public_key")
    val timestamp = payload.optLong("timestamp", 0L)
    val signatureB64 = payload.optString("signature")
    val error = payload.optString("error")

    validateTimestamp(timestamp, "handshake_resp")

    val hostPubKey = Ed25519Crypto.decodeBase64(hostPublicKeyB64)
    if (Ed25519Crypto.deviceId(hostPubKey) != hostId) {
      throw IOException("Host ID does not match host public key")
    }

    // Verify pinned host key if previously trusted
    val pinnedPubKey = identityManager.getPinnedHostPublicKey(hostId)
    if (pinnedPubKey != null && pinnedPubKey != hostPublicKeyB64) {
      throw IOException("Host public key changed from pinned identity")
    }

    // Verify handshake_resp signature
    val respPayloadBytes = UcpProtocol.handshakeResponseSigningPayload(
      status = status,
      hostId = hostId,
      hostPublicKeyBase64 = hostPublicKeyB64,
      timestamp = timestamp,
    )
    val respSigBytes = Ed25519Crypto.decodeBase64(signatureB64)
    if (!Ed25519Crypto.verify(hostPubKey, respPayloadBytes, respSigBytes)) {
      throw IOException("Invalid host handshake signature")
    }

    // Verify challenge host_signature against verified host public key
    val challengePayloadBytes = UcpProtocol.challengeSigningPayload(challengeHex, challengeTs)
    val challengeSigBytes = Ed25519Crypto.decodeBase64(challengeHostSig)
    if (!Ed25519Crypto.verify(hostPubKey, challengePayloadBytes, challengeSigBytes)) {
      throw IOException("Invalid host challenge signature")
    }

    return VerifiedHandshakeResponse(
      status = status,
      hostId = hostId,
      hostPublicKey = hostPublicKeyB64,
      error = error,
    )
  }

  private fun validateTimestamp(timestamp: Long, label: String) {
    val nowSec = System.currentTimeMillis() / 1_000L
    if (abs(nowSec - timestamp) > UcpProtocol.TIMESTAMP_WINDOW_SECONDS) {
      throw IOException("$label timestamp outside ±5m window")
    }
  }

  @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
  private fun openTlsSocket(address: String, port: Int): SSLSocket {
    // Per ucp-1 trust model: TLS provides confidentiality; identity is enforced by Ed25519 pinning.
    val trustManagers = arrayOf<TrustManager>(
      object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
      },
    )
    val sslContext = SSLContext.getInstance("TLS")
    sslContext.init(null, trustManagers, SecureRandom())
    val tlsSocket = sslContext.socketFactory.createSocket() as SSLSocket
    tlsSocket.enabledProtocols = tlsSocket.supportedProtocols
      .filter { it == "TLSv1.2" || it == "TLSv1.3" }
      .toTypedArray()
    tlsSocket.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT_MS)
    tlsSocket.soTimeout = HANDSHAKE_READ_TIMEOUT_MS
    tlsSocket.startHandshake()
    return tlsSocket
  }

  private fun disconnectInternal() {
    val active = socket
    socket = null
    runCatching { active?.close() }
  }

  private data class VerifiedHandshakeResponse(
    val status: String,
    val hostId: String,
    val hostPublicKey: String,
    val error: String,
  )

  private companion object {
    const val CONNECT_TIMEOUT_MS = 5_000
    const val HANDSHAKE_READ_TIMEOUT_MS = 15_000
    const val PENDING_APPROVAL_TIMEOUT_MS = 130_000
    const val SESSION_READ_TIMEOUT_MS = 15_000
    const val WAKE_COOLDOWN_MS = 3_000L
  }
}
