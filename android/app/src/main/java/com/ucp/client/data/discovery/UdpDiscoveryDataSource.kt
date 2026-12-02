package com.ucp.client.data.discovery

import com.ucp.client.domain.model.DiscoveredHost
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Singleton
class UdpDiscoveryDataSource @Inject constructor() {
  suspend fun discover(udpPort: Int, timeoutMs: Long): List<DiscoveredHost> =
    withContext(Dispatchers.IO) {
      val found = linkedMapOf<String, DiscoveredHost>()
      val requestBytes = JSONObject().put("type", "discover_req").toString().toByteArray(Charsets.UTF_8)

      DatagramSocket().use { socket ->
        socket.broadcast = true
        socket.soTimeout = 400

        broadcastTargets().forEach { addr ->
          runCatching {
            socket.send(DatagramPacket(requestBytes, requestBytes.size, addr, udpPort))
          }
        }

        val deadline = System.currentTimeMillis() + timeoutMs
        val buffer = ByteArray(2048)
        while (System.currentTimeMillis() < deadline) {
          val packet = DatagramPacket(buffer, buffer.size)
          try {
            socket.receive(packet)
            val json = JSONObject(String(packet.data, 0, packet.length, Charsets.UTF_8))
            if (json.optString("type") != "discover_resp") continue
            val hostId = json.optString("host_id")
            val tcpPort = json.optInt("tcp_port", 0)
            val address = packet.address?.hostAddress.orEmpty()
            if (address.isNotEmpty() && tcpPort > 0) {
              found["$address:$tcpPort"] = DiscoveredHost(
                hostId = hostId,
                address = address,
                tcpPort = tcpPort,
                source = "udp",
              )
            }
          } catch (_: SocketTimeoutException) {
            // Keep waiting until overall deadline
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
