package com.aexdeck.client.data.discovery

import com.aexdeck.client.data.network.NetworkMonitor
import com.aexdeck.client.data.protocol.AexDeckProtocol
import com.aexdeck.client.domain.model.DiscoveredHost
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

@Singleton
class UdpDiscoveryDataSource internal constructor() {
  @Volatile private var networkMonitor: NetworkMonitor? = null

  @Inject
  constructor(networkMonitor: NetworkMonitor) : this() {
    this.networkMonitor = networkMonitor
  }

  suspend fun discover(udpPort: Int, timeoutMs: Long): List<DiscoveredHost> =
    withContext(Dispatchers.IO) {
      val found = linkedMapOf<String, DiscoveredHost>()
      val requestBytes = AexDeckProtocol.encodeDiscoverRequest()
      val targets = broadcastTargets()

      DatagramSocket().use { socket ->
        runCatching { networkMonitor?.getActiveLocalNetwork()?.bindSocket(socket) }
        socket.broadcast = true
        socket.soTimeout = 400

        fun sendProbeBurst() {
          targets.forEach { addr ->
            runCatching {
              socket.send(DatagramPacket(requestBytes, requestBytes.size, addr, udpPort))
            }
          }
        }

        sendProbeBurst()

        val startMs = System.currentTimeMillis()
        val deadline = startMs + timeoutMs
        val retryAtMs = startMs + (timeoutMs / 2L).coerceAtLeast(350L)
        var sentRetryBurst = false
        val buffer = ByteArray(2048)
        while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
          if (!sentRetryBurst && System.currentTimeMillis() >= retryAtMs) {
            sentRetryBurst = true
            sendProbeBurst()
          }
          val packet = DatagramPacket(buffer, buffer.size)
          try {
            socket.receive(packet)
            val resp = AexDeckProtocol.parseDiscoverResponse(packet.data.copyOf(packet.length)) ?: continue
            val address = packet.address?.hostAddress.orEmpty()
            if (address.isNotEmpty() && resp.tcpPort in 1..65535) {
              found["$address:${resp.tcpPort}"] = DiscoveredHost(
                hostId = resp.hostId,
                address = address,
                tcpPort = resp.tcpPort,
                source = "udp",
                name = resp.hostName.ifBlank { "AEXDeck" },
              )
            }
          } catch (_: SocketTimeoutException) {
            // Keep waiting until overall deadline
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            // Ignore malformed packets
          }
        }
      }
      found.values.toList()
    }

  private fun broadcastTargets(): List<InetAddress> {
    val targets = linkedSetOf(InetAddress.getByName("255.255.255.255"))
    runCatching {
      val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
      while (interfaces.hasMoreElements()) {
        val iface = interfaces.nextElement()
        if (!iface.isUp || iface.isLoopback) continue
        iface.interfaceAddresses.forEach { ifaceAddr ->
          val broadcast = ifaceAddr.broadcast
          if (broadcast is Inet4Address) {
            targets.add(broadcast)
          }
        }
      }
    }
    return targets.toList()
  }
}
