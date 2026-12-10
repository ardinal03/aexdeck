package com.aexdeck.client.data.remote

import com.aexdeck.client.data.crypto.Ed25519Crypto
import com.aexdeck.client.data.crypto.Ed25519IdentityManager
import com.aexdeck.client.data.protocol.AexDeckProtocol
import com.aexdeck.client.domain.model.DiscoveredHost
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class AexDeckTlsClientTest {

  private lateinit var identityManager: Ed25519IdentityManager
  private lateinit var client: AexDeckTlsClient

  @Before
  fun setUp() {
    identityManager = mockk(relaxed = true)
    every { identityManager.getPinnedHostPublicKey(any()) } returns null
    client = AexDeckTlsClient(identityManager)
  }

  private fun buildSignedResponse(
    hostSeed: ByteArray,
    challengeHex: String,
    nowSec: Long,
    status: String = AexDeckProtocol.STATUS_APPROVED,
  ): Triple<String, String, Pair<AexDeckProtocol.HandshakeResponseDto, String>> {
    val hostPub = Ed25519Crypto.publicKeyFromSeed(hostSeed)
    val hostId = Ed25519Crypto.deviceId(hostPub)
    val hostPubB64 = Ed25519Crypto.encodeBase64(hostPub)
    val respPayload = AexDeckProtocol.handshakeResponseSigningPayload(
      status = status,
      hostId = hostId,
      hostPublicKeyBase64 = hostPubB64,
      timestamp = nowSec,
    )
    val respSig = Ed25519Crypto.encodeBase64(Ed25519Crypto.sign(hostSeed, respPayload))
    val challengeSig = Ed25519Crypto.encodeBase64(
      Ed25519Crypto.sign(hostSeed, AexDeckProtocol.challengeSigningPayload(challengeHex, nowSec)),
    )
    val dto = AexDeckProtocol.HandshakeResponseDto(
      protocolVersion = AexDeckProtocol.VERSION,
      status = status,
      hostId = hostId,
      hostPublicKey = hostPubB64,
      timestamp = nowSec,
      signature = respSig,
    )
    return Triple(hostId, hostPubB64, dto to challengeSig)
  }

  @Test
  fun verifyHandshakeResponseRejectsMitmHostIdMismatch() {
    val nowSec = System.currentTimeMillis() / 1_000L
    val challengeHex = "abcdef0123456789"
    val legitSeed = Ed25519Crypto.generatePrivateKeySeed()
    val legitPub = Ed25519Crypto.publicKeyFromSeed(legitSeed)
    val expectedHostId = Ed25519Crypto.deviceId(legitPub)
    every { identityManager.getPinnedHostPublicKey(expectedHostId) } returns Ed25519Crypto.encodeBase64(legitPub)

    // Attacker presents its own self-consistent Ed25519 keypair and valid signatures.
    val attackerSeed = Ed25519Crypto.generatePrivateKeySeed()
    val (_, _, signedPair) = buildSignedResponse(attackerSeed, challengeHex, nowSec)
    val (attackerDto, attackerChallengeSig) = signedPair

    try {
      client.verifyHandshakeResponse(
        dto = attackerDto,
        challengeHex = challengeHex,
        challengeTs = nowSec,
        challengeHostSig = attackerChallengeSig,
        expectedHostId = expectedHostId,
      )
      fail("Expected IOException for MITM host ID mismatch")
    } catch (e: IOException) {
      assertTrue(e.message.orEmpty().contains("Host ID mismatch"))
    }
  }

  @Test
  fun verifyHandshakeResponseRejectsPinnedKeyMismatchForExpectedHostId() {
    val nowSec = System.currentTimeMillis() / 1_000L
    val challengeHex = "1122334455667788"
    val hostSeed = Ed25519Crypto.generatePrivateKeySeed()
    val otherSeed = Ed25519Crypto.generatePrivateKeySeed()
    val otherPubB64 = Ed25519Crypto.encodeBase64(Ed25519Crypto.publicKeyFromSeed(otherSeed))

    val (hostId, _, signedPair) = buildSignedResponse(hostSeed, challengeHex, nowSec)
    val (dto, challengeSig) = signedPair

    every { identityManager.getPinnedHostPublicKey(hostId) } returns otherPubB64

    try {
      client.verifyHandshakeResponse(
        dto = dto,
        challengeHex = challengeHex,
        challengeTs = nowSec,
        challengeHostSig = challengeSig,
        expectedHostId = hostId,
      )
      fail("Expected IOException when pinned key differs from presented host public key")
    } catch (e: IOException) {
      assertTrue(e.message.orEmpty().contains("pinned identity"))
    }
  }

  @Test
  fun verifyHandshakeResponseAcceptsMatchingExpectedHostIdAndPinnedKey() {
    val nowSec = System.currentTimeMillis() / 1_000L
    val challengeHex = "99aabbccddeeff00"
    val hostSeed = Ed25519Crypto.generatePrivateKeySeed()
    val (hostId, hostPubB64, signedPair) = buildSignedResponse(hostSeed, challengeHex, nowSec)
    val (dto, challengeSig) = signedPair

    every { identityManager.getPinnedHostPublicKey(hostId) } returns hostPubB64

    val verified = client.verifyHandshakeResponse(
      dto = dto,
      challengeHex = challengeHex,
      challengeTs = nowSec,
      challengeHostSig = challengeSig,
      expectedHostId = hostId,
    )
    assertEquals(AexDeckProtocol.STATUS_APPROVED, verified.status)
    assertEquals(hostId, verified.hostId)
    assertEquals(hostPubB64, verified.hostPublicKey)
  }

  @Test
  fun handleHostWakeRejectsBlankHostId() = runTest {
    val accepted = client.handleHostWake(
      DiscoveredHost(
        hostId = "   ",
        address = "192.168.1.10",
        tcpPort = 18443,
        source = "host_wake",
      ),
    )
    assertFalse(accepted)
  }

  @Test
  fun validateChallengeRequestAcceptsStrict64CharHexAndRejectsOraclePayloads() {
    val nowSec = System.currentTimeMillis() / 1_000L
    val validHex = "0123456789abcdefABCDEF01234567890123456789abcdefABCDEF0123456789"
    client.validateChallengeRequest(
      AexDeckProtocol.ChallengeRequestDto(
        protocolVersion = AexDeckProtocol.VERSION,
        challengeHex = validHex,
        timestamp = nowSec,
        hostSignature = "dGVzdHNpZw==",
      ),
    )

    val invalidChallenges = listOf(
      "",
      "abcdef0123456789", // too short (16 chars)
      validHex.dropLast(1), // 63 chars
      validHex + "a", // 65 chars
      "g".repeat(64), // non-hex character
      "aexdeck-1\nconnect_req\nhost\ndev\n8443\n1700000000\n192.168.1.5".padEnd(64, 'a'), // newline oracle payload
      " ".repeat(64),
    )
    for (bad in invalidChallenges) {
      try {
        client.validateChallengeRequest(
          AexDeckProtocol.ChallengeRequestDto(
            protocolVersion = AexDeckProtocol.VERSION,
            challengeHex = bad,
            timestamp = nowSec,
            hostSignature = "dGVzdHNpZw==",
          ),
        )
        fail("Expected IOException for invalid challenge_hex: '$bad'")
      } catch (e: IOException) {
        assertTrue(e.message.orEmpty().contains("Invalid challenge nonce"))
      }
    }
  }

  @Test
  fun commandTimeoutExceedsHostMacroTimeout() {
    assertEquals(20_000L, AexDeckTlsClient.COMMAND_TIMEOUT_MS)
  }

  @Test
  fun formatsReachabilityErrorsIntoHumanFriendlyMessages() {
    val unreach = IOException("failed to connect to /192.168.1.10 (port 8443): ENETUNREACH (Network is unreachable)")
    assertTrue(client.isReachabilityError(unreach))
    assertTrue(client.formatConnectError(unreach).contains("Can't reach Ubuntu host"))

    val refused = java.net.ConnectException("ECONNREFUSED")
    assertTrue(client.isReachabilityError(refused))
    assertTrue(client.formatConnectError(refused).contains("refused the connection"))

    val timeout = java.net.SocketTimeoutException("connect timed out")
    assertTrue(client.isReachabilityError(timeout))
    assertTrue(client.formatConnectError(timeout).contains("timed out"))

    val authErr = IOException("Invalid host handshake signature")
    assertFalse(client.isReachabilityError(authErr))
    assertEquals("Invalid host handshake signature", client.formatConnectError(authErr))
  }
}
