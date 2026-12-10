package com.aexdeck.client.data.discovery

import android.content.Context
import android.net.wifi.WifiManager
import com.aexdeck.client.data.crypto.Ed25519Crypto
import com.aexdeck.client.data.crypto.Ed25519IdentityManager
import com.aexdeck.client.data.protocol.AexDeckProtocol
import com.aexdeck.client.domain.model.DiscoveredHost
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import timber.log.Timber

@Singleton
class UdpConnectRequestListener @Inject constructor(
  @ApplicationContext private val context: Context,
  private val identityManager: Ed25519IdentityManager,
) {
  private val seenLock = Any()
  private val seenWakePackets = LinkedHashMap<String, Long>(MAX_SEEN_WAKE_ENTRIES + 1, 0.75f, false)
  internal var socketFactory: () -> DatagramSocket = { DatagramSocket(null) }
  internal var bindRetryDelayMs: Long = BIND_RETRY_BASE_DELAY_MS

  fun listen(udpPort: Int): Flow<DiscoveredHost> = flow {
    val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    val multicastLock = wifiManager?.createMulticastLock("aexdeck_wake_lock")?.apply {
      setReferenceCounted(false)
      runCatching { acquire() }
    }

    var socket: DatagramSocket? = null
    try {
      socket = bindSocketWithRetry(udpPort) ?: return@flow

      val buffer = ByteArray(2048)
      val myDeviceId = identityManager.getIdentity().deviceId

      while (currentCoroutineContext().isActive) {
        val packet = DatagramPacket(buffer, buffer.size)
        try {
          socket.receive(packet)
          val sourceAddress = packet.address?.hostAddress.orEmpty()
          if (sourceAddress.isBlank()) continue

          val data = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
          val req = AexDeckProtocol.parseConnectRequest(data) ?: continue

          if (!verifyConnectRequest(req, sourceAddress, myDeviceId)) {
            Timber.d("Ignored connect_req from %s (verification failed)", sourceAddress)
            continue
          }

          Timber.i(
            "Verified connect_req from %s:%d (host=%s)",
            sourceAddress,
            req.tcpPort,
            req.hostId.take(12),
          )
          emit(
            DiscoveredHost(
              hostId = req.hostId,
              address = sourceAddress,
              tcpPort = req.tcpPort,
              source = "host_wake",
              name = req.hostName.ifBlank { "AEXDeck" },
            ),
          )
        } catch (_: SocketTimeoutException) {
          // Poll loop to check coroutine cancellation
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Timber.d(e, "Ignored malformed or transient wake packet error")
        }
      }
    } finally {
      runCatching { socket?.close() }
      runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
    }
  }.flowOn(Dispatchers.IO)

  private suspend fun bindSocketWithRetry(udpPort: Int): DatagramSocket? {
    var delayMs = bindRetryDelayMs
    repeat(MAX_BIND_ATTEMPTS) { attempt ->
      if (!currentCoroutineContext().isActive) return null
      var candidate: DatagramSocket? = null
      try {
        candidate = socketFactory().apply {
          reuseAddress = true
          broadcast = true
          soTimeout = SOCKET_POLL_TIMEOUT_MS
          bind(InetSocketAddress(udpPort))
        }
        return candidate
      } catch (e: CancellationException) {
        runCatching { candidate?.close() }
        throw e
      } catch (e: IOException) {
        runCatching { candidate?.close() }
        Timber.w(
          e,
          "UDP wake listener bind failed on port %d (attempt %d/%d)",
          udpPort,
          attempt + 1,
          MAX_BIND_ATTEMPTS,
        )
      } catch (e: SecurityException) {
        runCatching { candidate?.close() }
        Timber.w(e, "UDP wake listener bind denied on port %d", udpPort)
        return null
      }
      if (attempt + 1 < MAX_BIND_ATTEMPTS) {
        delay(delayMs)
        delayMs = (delayMs * 2L).coerceAtMost(BIND_RETRY_MAX_DELAY_MS)
      }
    }
    Timber.w("UDP wake listener giving up after %d failed bind attempts on port %d", MAX_BIND_ATTEMPTS, udpPort)
    return null
  }

  internal fun verifyConnectRequest(
    req: AexDeckProtocol.ConnectRequestPacket,
    sourceAddress: String,
    myDeviceId: String,
    nowMs: Long = System.currentTimeMillis(),
  ): Boolean {
    if (req.protocolVersion != AexDeckProtocol.VERSION) return false
    if (req.targetDeviceId != myDeviceId) return false
    if (req.tcpPort !in 1..65535) return false
    if (req.hostId.isBlank() || req.signatureBase64.isBlank()) return false
    val claimedHostIp = req.hostIp.trim()
    if (claimedHostIp.isBlank() || claimedHostIp != sourceAddress.trim()) return false

    val nowSec = nowMs / 1_000L
    if (abs(nowSec - req.timestamp) > WAKE_TIMESTAMP_WINDOW_SECONDS) return false

    val pinnedPubB64 = identityManager.getPinnedHostPublicKey(req.hostId) ?: return false
    val pinnedPubBytes = runCatching { Ed25519Crypto.decodeBase64(pinnedPubB64) }.getOrNull() ?: return false
    val sigBytes = runCatching { Ed25519Crypto.decodeBase64(req.signatureBase64) }.getOrNull() ?: return false

    val payload = AexDeckProtocol.connectRequestSigningPayload(
      hostId = req.hostId,
      targetDeviceId = req.targetDeviceId,
      tcpPort = req.tcpPort,
      timestamp = req.timestamp,
      hostIp = claimedHostIp,
    )
    if (!Ed25519Crypto.verify(pinnedPubBytes, payload, sigBytes)) return false

    val replayKey = "${req.hostId}:${req.timestamp}:${req.signatureBase64}"
    synchronized(seenLock) {
      val iter = seenWakePackets.entries.iterator()
      while (iter.hasNext()) {
        val entry = iter.next()
        if (nowMs - entry.value > REPLAY_CACHE_TTL_MS) {
          iter.remove()
        }
      }
      if (seenWakePackets.containsKey(replayKey)) {
        return false
      }
      seenWakePackets[replayKey] = nowMs
      while (seenWakePackets.size > MAX_SEEN_WAKE_ENTRIES) {
        val eldest = seenWakePackets.entries.firstOrNull()?.key ?: break
        seenWakePackets.remove(eldest)
      }
    }
    return true
  }

  internal companion object {
    const val SOCKET_POLL_TIMEOUT_MS = 1_000
    const val WAKE_TIMESTAMP_WINDOW_SECONDS = 30L
    const val REPLAY_CACHE_TTL_MS = 120_000L
    const val MAX_SEEN_WAKE_ENTRIES = 64
    const val MAX_BIND_ATTEMPTS = 5
    const val BIND_RETRY_BASE_DELAY_MS = 250L
    const val BIND_RETRY_MAX_DELAY_MS = 2_000L
  }
}
