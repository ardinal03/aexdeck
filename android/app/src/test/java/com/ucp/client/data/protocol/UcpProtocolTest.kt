package com.ucp.client.data.protocol

import com.ucp.client.data.crypto.Ed25519Crypto
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UcpProtocolTest {
  @Test
  fun ed25519KeySignVerifyAndDeviceIdMatchUcp1() {
    val seed = Ed25519Crypto.generatePrivateKeySeed()
    val pub = Ed25519Crypto.publicKeyFromSeed(seed)
    assertEquals(32, pub.size)

    val deviceId = Ed25519Crypto.deviceId(pub)
    assertEquals(64, deviceId.length)

    val pubB64 = Ed25519Crypto.encodeBase64(pub)
    val payload = UcpProtocol.handshakeRequestSigningPayload(
      deviceId = deviceId,
      deviceName = "Huawei P40",
      publicKeyBase64 = pubB64,
      timestamp = 1_700_000_000L,
    )
    val expectedCanonical = "ucp-1\n$deviceId\nHuawei P40\n$pubB64\n1700000000"
    assertEquals(expectedCanonical, String(payload, Charsets.UTF_8))

    val sig = Ed25519Crypto.sign(seed, payload)
    assertEquals(64, sig.size)
    assertTrue(Ed25519Crypto.verify(pub, payload, sig))
    assertFalse(Ed25519Crypto.verify(pub, "tampered".toByteArray(), sig))
  }

  @Test
  fun frameCodecRoundTripMatches4ByteBigEndian() {
    val original = UcpProtocol.buildMacroCommand("macro-1", "lock_screen")
    val out = ByteArrayOutputStream()
    FrameCodec.writeFrame(out, original)

    val wire = out.toByteArray()
    assertEquals(4 + original.size, wire.size)

    val decoded = FrameCodec.readFrame(ByteArrayInputStream(wire))
    assertArrayEquals(original, decoded)

    val (type, payload) = UcpProtocol.decodeEnvelope(decoded)
    assertEquals(UcpProtocol.TYPE_MACRO_CMD, type)
    assertEquals("macro-1", payload.getString("macro_id"))
    assertEquals("lock_screen", payload.getString("action"))
  }

  @Test
  fun connectRequestParsingAndSignatureMatchUcp1() {
    val hostSeed = Ed25519Crypto.generatePrivateKeySeed()
    val hostPub = Ed25519Crypto.publicKeyFromSeed(hostSeed)
    val hostId = Ed25519Crypto.deviceId(hostPub)
    val targetDeviceId = "65947ff7ccdd4da3f5b1549cb9761c7c47597f7961043d807c3467011619d09e"
    val ts = 1_700_000_000L

    val signPayload = UcpProtocol.connectRequestSigningPayload(
      hostId = hostId,
      targetDeviceId = targetDeviceId,
      tcpPort = 18443,
      timestamp = ts,
    )
    assertEquals(
      "ucp-1\nconnect_req\n$hostId\n$targetDeviceId\n18443\n1700000000",
      String(signPayload, Charsets.UTF_8),
    )

    val sigB64 = Ed25519Crypto.encodeBase64(Ed25519Crypto.sign(hostSeed, signPayload))
    val wireJson = """
      {
        "type": "connect_req",
        "protocol_version": "ucp-1",
        "host_id": "$hostId",
        "host_name": "Ubuntu Control Panel",
        "target_device_id": "$targetDeviceId",
        "tcp_port": 18443,
        "timestamp": $ts,
        "signature": "$sigB64"
      }
    """.trimIndent().toByteArray(Charsets.UTF_8)

    val parsed = UcpProtocol.parseConnectRequest(wireJson)
    assertTrue(parsed != null)
    assertEquals("ucp-1", parsed!!.protocolVersion)
    assertEquals(hostId, parsed.hostId)
    assertEquals(targetDeviceId, parsed.targetDeviceId)
    assertEquals(18443, parsed.tcpPort)
    assertEquals(ts, parsed.timestamp)
    assertTrue(
      Ed25519Crypto.verify(
        hostPub,
        UcpProtocol.connectRequestSigningPayload(parsed.hostId, parsed.targetDeviceId, parsed.tcpPort, parsed.timestamp),
        Ed25519Crypto.decodeBase64(parsed.signatureBase64),
      ),
    )
  }
}
