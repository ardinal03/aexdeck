package com.ucp.client.data.discovery

import com.ucp.client.data.protocol.UcpProtocol
import com.ucp.client.domain.model.DiscoveredHost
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
class UdpDiscoveryDataSource @Inject constructor() {
  suspend fun discover(udpPort: Int, timeoutMs: Long): List<DiscoveredHost> =
    withContext(Dispatchers.IO) {
      val found = linkedMapOf<String, DiscoveredHost>()
      val requestBytes = UcpProtocol.encodeDiscoverRequest()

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
        while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
          val packet = DatagramPacket(buffer, buffer.size)
          try {
            socket.receive(packet)
            val resp = UcpProtocol.parseDiscoverResponse(packet.data.copyOf(packet.length)) ?: continue
            val address = packet.address?.hostAddress.orEmpty()
            if (address.isNotEmpty() && resp.tcpPort in 1..65535) {
              found["$address:${resp.tcpPort}"] = DiscoveredHost(
                hostId = resp.hostId,
                address = address,
                tcpPort = resp.tcpPort,
                source = "udp",
                name = resp.hostName.ifBlank { "Ubuntu Control Panel" },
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
