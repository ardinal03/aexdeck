package com.aexdeck.client.data.remote

import com.aexdeck.client.data.crypto.Ed25519Crypto
import com.aexdeck.client.data.crypto.Ed25519IdentityManager
import com.aexdeck.client.data.protocol.AexDeckProtocol
import com.aexdeck.client.domain.model.DesktopNotification
import com.aexdeck.client.domain.model.DiscoveredHost
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

  @Test
  fun staleSocketFramesCannotOverwriteActiveSessionStateOrDisconnectReason() {
    val staleSocket = mockk<SSLSocket>(relaxed = true)
    val activeSocket = mockk<SSLSocket>(relaxed = true)
    client.setActiveSocketForTest(activeSocket)

    // Active socket publishes volume=42 and synced extensions.
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_VOLUME_STATE,
        payload = Json.parseToJsonElement("""{"volume":42,"muted":false,"available":true}"""),
      ),
    )
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_EXTENSIONS_STATE,
        payload = Json.parseToJsonElement(
          """{"extensions":[{"id":"display","name":"Display","version":"2.2.0","status":"running"}]}""",
        ),
      ),
    )
    assertEquals(42, client.volumeState.value.volume)
    assertTrue(client.extensionsState.value.synced)

    // Stale socket attempts to overwrite volume, extensions, display, macro output, and disconnect reason.
    client.handleReaderEnvelope(
      staleSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_VOLUME_STATE,
        payload = Json.parseToJsonElement("""{"volume":99,"muted":true,"available":true}"""),
      ),
    )
    client.handleReaderEnvelope(
      staleSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_EXTENSIONS_STATE,
        payload = Json.parseToJsonElement("""{"extensions":[]}"""),
      ),
    )
    client.handleReaderEnvelope(
      staleSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_MACRO_RESP,
        payload = Json.parseToJsonElement(
          """{"success":true,"output":"{\"available\":true,\"displays\":[{\"id\":\"d1\",\"name\":\"Old\",\"brightness\":10,\"available\":true}]}"}""",
        ),
      ),
    )
    val shouldBreak = client.handleReaderEnvelope(
      staleSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_DISCONNECT,
        payload = Json.parseToJsonElement("""{"reason":"trust_revoked"}"""),
      ),
    )

    assertTrue(shouldBreak)
    assertEquals(42, client.volumeState.value.volume)
    assertTrue(client.extensionsState.value.isExtensionEnabled("display"))
    assertFalse(client.displayState.value.synced)
    assertNull(client.lastDisconnectReason.value)
  }

  @Test
  fun disabledExtensionsSuppressDirectStatePushesNotificationsAndMacroRespOutputs() = runTest {
    val activeSocket = mockk<SSLSocket>(relaxed = true)
    client.setActiveSocketForTest(activeSocket)

    val receivedNotifications = mutableListOf<DesktopNotification>()
    val collectJob = launch {
      client.notificationEvents.collect { receivedNotifications += it }
    }

    // Mark all optional extensions disabled.
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_EXTENSIONS_STATE,
        payload = Json.parseToJsonElement(
          """{"extensions":[
            {"id":"display","status":"disabled"},
            {"id":"battery","status":"disabled"},
            {"id":"power","status":"disabled"},
            {"id":"quickfocus","status":"disabled"},
            {"id":"notifications","status":"disabled"}
          ]}""",
        ),
      ),
    )

    // Direct pushes must be dropped.
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_DISPLAY_STATE,
        payload = Json.parseToJsonElement("""{"available":true,"displays":[{"id":"eDP-1","brightness":80,"available":true}]}"""),
      ),
    )
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_BATTERY_STATE,
        payload = Json.parseToJsonElement("""{"available":true,"devices":[{"id":"bat0","name":"Laptop","percentage":75}]}"""),
      ),
    )
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_POWER_STATE,
        payload = Json.parseToJsonElement("""{"available":true,"profile_available":true,"active_profile":"balanced"}"""),
      ),
    )
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_WINDOWS_STATE,
        payload = Json.parseToJsonElement("""{"available":true,"windows":[{"id":"1","title":"Code"}]}"""),
      ),
    )
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_NOTIFICATION_EVENT,
        payload = Json.parseToJsonElement("""{"id":"n1","app_name":"Slack","summary":"Suppressed"}"""),
      ),
    )

    // In-flight macro_resp outputs for disabled extensions must ALSO be dropped.
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_MACRO_RESP,
        payload = Json.parseToJsonElement(
          """{"success":true,"output":"{\"available\":true,\"displays\":[{\"id\":\"eDP-1\",\"brightness\":90,\"available\":true}]}"}""",
        ),
      ),
    )
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_MACRO_RESP,
        payload = Json.parseToJsonElement(
          """{"success":true,"output":"{\"available\":true,\"windows\":[{\"id\":\"1\",\"title\":\"Code\"}]}"}""",
        ),
      ),
    )

    assertFalse(client.displayState.value.synced)
    assertFalse(client.batteryState.value.synced)
    assertFalse(client.powerState.value.synced)
    assertFalse(client.windowsState.value.synced)
    assertTrue(receivedNotifications.isEmpty())

    // Re-enabling display allows subsequent display state to publish normally.
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_EXTENSIONS_STATE,
        payload = Json.parseToJsonElement("""{"extensions":[{"id":"display","status":"running"}]}"""),
      ),
    )
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_DISPLAY_STATE,
        payload = Json.parseToJsonElement("""{"available":true,"displays":[{"id":"eDP-1","brightness":80,"available":true}]}"""),
      ),
    )
    assertTrue(client.displayState.value.synced)
    assertEquals(80, client.displayState.value.displays.single().brightness)

    collectJob.cancel()
  }

  @Test
  fun extensionVarsStateEnforcesSocketOwnershipExtensionGatingPruningAndDisconnectClear() = runTest {
    val activeSocket = mockk<SSLSocket>(relaxed = true)
    val staleSocket = mockk<SSLSocket>(relaxed = true)
    client.setActiveSocketForTest(activeSocket)

    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_EXTENSIONS_STATE,
        payload = Json.parseToJsonElement(
          """{"extensions":[
            {"id":"pomodoro","name":"Pomodoro","version":"1.0.0","status":"running"},
            {"id":"obs","name":"OBS","version":"1.0.0","status":"disabled"}
          ]}""",
        ),
      ),
    )

    // Running extension variables publish cleanly on active socket.
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_EXTENSION_VARS_STATE,
        payload = Json.parseToJsonElement(
          """{"extension_id":"pomodoro","variables":{"running":"true","remaining":"24:59"},"updated_at":1765000040}""",
        ),
      ),
    )
    assertEquals(
      mapOf("running" to "true", "remaining" to "24:59"),
      client.extensionVars.value["pomodoro"],
    )

    // Stale socket cannot overwrite or inject variables.
    client.handleReaderEnvelope(
      staleSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_EXTENSION_VARS_STATE,
        payload = Json.parseToJsonElement(
          """{"extension_id":"pomodoro","variables":{"running":"false"},"updated_at":1765000041}""",
        ),
      ),
    )
    assertEquals("true", client.extensionVars.value["pomodoro"]?.get("running"))

    // Disabled extension variables are dropped.
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_EXTENSION_VARS_STATE,
        payload = Json.parseToJsonElement(
          """{"extension_id":"obs","variables":{"recording":"true"},"updated_at":1765000042}""",
        ),
      ),
    )
    assertNull(client.extensionVars.value["obs"])

    // Disabling a running extension via extensions_state prunes its cached variables.
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_EXTENSIONS_STATE,
        payload = Json.parseToJsonElement(
          """{"extensions":[{"id":"pomodoro","name":"Pomodoro","version":"1.0.0","status":"disabled"}]}""",
        ),
      ),
    )
    assertTrue(client.extensionVars.value.isEmpty())

    // Re-enabling allows updates again; empty variables map removes the extension entry.
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_EXTENSIONS_STATE,
        payload = Json.parseToJsonElement(
          """{"extensions":[{"id":"pomodoro","name":"Pomodoro","version":"1.0.0","status":"running"}]}""",
        ),
      ),
    )
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_EXTENSION_VARS_STATE,
        payload = Json.parseToJsonElement(
          """{"extension_id":"pomodoro","variables":{"remaining":"10:00"},"updated_at":1765000043}""",
        ),
      ),
    )
    assertEquals("10:00", client.extensionVars.value["pomodoro"]?.get("remaining"))

    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_EXTENSION_VARS_STATE,
        payload = Json.parseToJsonElement(
          """{"extension_id":"pomodoro","variables":{},"updated_at":1765000044}""",
        ),
      ),
    )
    assertNull(client.extensionVars.value["pomodoro"])

    // Disconnect clears all cached extension variables.
    client.handleReaderEnvelope(
      activeSocket,
      AexDeckProtocol.EnvelopeDto(
        type = AexDeckProtocol.TYPE_EXTENSION_VARS_STATE,
        payload = Json.parseToJsonElement(
          """{"extension_id":"pomodoro","variables":{"remaining":"05:00"},"updated_at":1765000045}""",
        ),
      ),
    )
    assertTrue(client.extensionVars.value.isNotEmpty())
    client.disconnect()
    assertTrue(client.extensionVars.value.isEmpty())
  }
}
