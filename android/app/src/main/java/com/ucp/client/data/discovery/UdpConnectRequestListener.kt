package com.ucp.client.data.discovery

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import com.ucp.client.data.crypto.Ed25519Crypto
import com.ucp.client.data.crypto.Ed25519IdentityManager
import com.ucp.client.data.protocol.UcpProtocol
import com.ucp.client.domain.model.DiscoveredHost
import dagger.hilt.android.qualifiers.ApplicationContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive

@Singleton
class UdpConnectRequestListener @Inject constructor(
  @ApplicationContext private val context: Context,
  private val identityManager: Ed25519IdentityManager,
) {
  fun listen(udpPort: Int): Flow<DiscoveredHost> = flow {
    val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    val multicastLock = wifiManager?.createMulticastLock("ucp_wake_lock")?.apply {
      setReferenceCounted(false)
      runCatching { acquire() }
    }

    var socket: DatagramSocket? = null
    try {
      socket = DatagramSocket(null).apply {
        reuseAddress = true
        broadcast = true
        soTimeout = SOCKET_POLL_TIMEOUT_MS
        bind(InetSocketAddress(udpPort))
      }

      val buffer = ByteArray(2048)
      val myDeviceId = identityManager.getIdentity().deviceId

      while (currentCoroutineContext().isActive) {
        val packet = DatagramPacket(buffer, buffer.size)
        try {
          socket.receive(packet)
          val sourceAddress = packet.address?.hostAddress.orEmpty()
          if (sourceAddress.isBlank()) continue

          val data = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
          val req = UcpProtocol.parseConnectRequest(data) ?: continue

          if (!verifyConnectRequest(req, myDeviceId)) {
            Log.d(TAG, "Ignored connect_req from $sourceAddress (verification failed)")
            continue
          }

          Log.i(TAG, "Verified connect_req from $sourceAddress:${req.tcpPort} (host=${req.hostId.take(12)})")
          emit(
            DiscoveredHost(
              hostId = req.hostId,
              address = sourceAddress,
              tcpPort = req.tcpPort,
              source = "host_wake",
              name = req.hostName.ifBlank { "Ubuntu Control Panel" },
            ),
          )
        } catch (_: SocketTimeoutException) {
          // Poll loop to check coroutine cancellation
        } catch (_: Exception) {
          // Ignore malformed or transient receive errors
        }
      }
    } finally {
      runCatching { socket?.close() }
      runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
    }
  }.flowOn(Dispatchers.IO)

  private fun verifyConnectRequest(
    req: UcpProtocol.ConnectRequestPacket,
    myDeviceId: String,
  ): Boolean {
    if (req.protocolVersion != UcpProtocol.VERSION) return false
    if (req.targetDeviceId != myDeviceId) return false
    if (req.tcpPort !in 1..65535) return false
    if (req.hostId.isBlank() || req.signatureBase64.isBlank()) return false

    val nowSec = System.currentTimeMillis() / 1_000L
    if (abs(nowSec - req.timestamp) > UcpProtocol.TIMESTAMP_WINDOW_SECONDS) return false

    val pinnedPubB64 = identityManager.getPinnedHostPublicKey(req.hostId) ?: return false
    val pinnedPubBytes = runCatching { Ed25519Crypto.decodeBase64(pinnedPubB64) }.getOrNull() ?: return false
    val sigBytes = runCatching { Ed25519Crypto.decodeBase64(req.signatureBase64) }.getOrNull() ?: return false

    val payload = UcpProtocol.connectRequestSigningPayload(
      hostId = req.hostId,
      targetDeviceId = req.targetDeviceId,
      tcpPort = req.tcpPort,
      timestamp = req.timestamp,
    )
    return Ed25519Crypto.verify(pinnedPubBytes, payload, sigBytes)
  }

  private companion object {
    const val TAG = "UcpWake"
    const val SOCKET_POLL_TIMEOUT_MS = 1_000
  }
}
