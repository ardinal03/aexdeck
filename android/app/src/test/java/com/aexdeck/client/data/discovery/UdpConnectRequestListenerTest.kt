package com.aexdeck.client.data.discovery

import android.content.Context
import com.aexdeck.client.data.crypto.Ed25519Crypto
import com.aexdeck.client.data.crypto.Ed25519IdentityManager
import com.aexdeck.client.data.protocol.AexDeckProtocol
import io.mockk.every
import io.mockk.mockk
import java.net.BindException
import java.net.DatagramSocket
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UdpConnectRequestListenerTest {

  private lateinit var context: Context
  private lateinit var identityManager: Ed25519IdentityManager
  private lateinit var listener: UdpConnectRequestListener

  private lateinit var hostSeed: ByteArray
  private lateinit var hostId: String
  private lateinit var hostPubB64: String

  private val myDeviceId = "65947ff7ccdd4da3f5b1549cb9761c7c47597f7961043d807c3467011619d09e"

  @Before
  fun setUp() {
    context = mockk(relaxed = true)
    identityManager = mockk(relaxed = true)
    hostSeed = Ed25519Crypto.generatePrivateKeySeed()
    val hostPub = Ed25519Crypto.publicKeyFromSeed(hostSeed)
    hostId = Ed25519Crypto.deviceId(hostPub)
    hostPubB64 = Ed25519Crypto.encodeBase64(hostPub)
    every { identityManager.getPinnedHostPublicKey(hostId) } returns hostPubB64
    listener = UdpConnectRequestListener(context, identityManager)
  }

  private fun signedPacket(
    timestampSec: Long,
    hostIp: String,
    signedHostIp: String = hostIp,
    tcpPort: Int = 18443,
  ): AexDeckProtocol.ConnectRequestPacket {
    val payload = AexDeckProtocol.connectRequestSigningPayload(
      hostId = hostId,
      targetDeviceId = myDeviceId,
      tcpPort = tcpPort,
      timestamp = timestampSec,
      hostIp = signedHostIp,
    )
    val sigB64 = Ed25519Crypto.encodeBase64(Ed25519Crypto.sign(hostSeed, payload))
    return AexDeckProtocol.ConnectRequestPacket(
      type = AexDeckProtocol.TYPE_CONNECT_REQ,
      protocolVersion = AexDeckProtocol.VERSION,
      hostId = hostId,
      hostName = "Ubuntu Host",
      targetDeviceId = myDeviceId,
      tcpPort = tcpPort,
      timestamp = timestampSec,
      hostIp = hostIp,
      signatureBase64 = sigB64,
    )
  }

  @Test
  fun acceptsValidIpBoundPacketAndRejectsReplay() {
    val nowMs = 1_700_000_000_000L
    val nowSec = nowMs / 1_000L
    val packet = signedPacket(timestampSec = nowSec, hostIp = "192.168.1.50")

    assertTrue(listener.verifyConnectRequest(packet, "192.168.1.50", myDeviceId, nowMs = nowMs))
    // Replayed identical wake packet must be ignored.
    assertFalse(listener.verifyConnectRequest(packet, "192.168.1.50", myDeviceId, nowMs = nowMs + 1_000L))

    // A fresh packet with a newer timestamp from the same host is accepted.
    val freshPacket = signedPacket(timestampSec = nowSec + 2L, hostIp = "192.168.1.50")
    assertTrue(listener.verifyConnectRequest(freshPacket, "192.168.1.50", myDeviceId, nowMs = nowMs + 2_000L))
  }

  @Test
  fun rejectsMismatchedOrBlankHostIp() {
    val nowMs = 1_700_000_000_000L
    val nowSec = nowMs / 1_000L

    val spoofedSourcePacket = signedPacket(timestampSec = nowSec, hostIp = "192.168.1.50")
    assertFalse(listener.verifyConnectRequest(spoofedSourcePacket, "192.168.1.99", myDeviceId, nowMs = nowMs))

    val blankIpPacket = signedPacket(timestampSec = nowSec, hostIp = "")
    assertFalse(listener.verifyConnectRequest(blankIpPacket, "192.168.1.50", myDeviceId, nowMs = nowMs))

    val legacySigPacket = signedPacket(
      timestampSec = nowSec,
      hostIp = "192.168.1.50",
      signedHostIp = "",
    )
    assertFalse(listener.verifyConnectRequest(legacySigPacket, "192.168.1.50", myDeviceId, nowMs = nowMs))
  }

  @Test
  fun rejectsPacketsOutside30SecondWindow() {
    val nowMs = 1_700_000_000_000L
    val nowSec = nowMs / 1_000L

    val stalePacket = signedPacket(timestampSec = nowSec - 31L, hostIp = "192.168.1.50")
    assertFalse(listener.verifyConnectRequest(stalePacket, "192.168.1.50", myDeviceId, nowMs = nowMs))

    val futurePacket = signedPacket(timestampSec = nowSec + 31L, hostIp = "192.168.1.50")
    assertFalse(listener.verifyConnectRequest(futurePacket, "192.168.1.50", myDeviceId, nowMs = nowMs))

    val boundaryPacket = signedPacket(timestampSec = nowSec - 30L, hostIp = "192.168.1.50")
    assertTrue(listener.verifyConnectRequest(boundaryPacket, "192.168.1.50", myDeviceId, nowMs = nowMs))
  }

  @Test
  fun listenExitsGracefullyOnBindExceptionAndSecurityException() = runTest {
    listener.bindRetryDelayMs = 1L

    var bindAttempts = 0
    listener.socketFactory = {
      bindAttempts++
      mockk<DatagramSocket>(relaxed = true).also { sock ->
        every { sock.bind(any()) } throws BindException("Address already in use")
      }
    }
    val bindResults = listener.listen(18444).toList()
    assertTrue(bindResults.isEmpty())
    assertEquals(UdpConnectRequestListener.MAX_BIND_ATTEMPTS, bindAttempts)

    var secAttempts = 0
    listener.socketFactory = {
      secAttempts++
      mockk<DatagramSocket>(relaxed = true).also { sock ->
        every { sock.bind(any()) } throws SecurityException("Permission denied")
      }
    }
    val secResults = listener.listen(18444).toList()
    assertTrue(secResults.isEmpty())
    assertEquals(1, secAttempts)
  }
}
