package com.ucp.client.data.protocol

import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cross-stack contract test verifying that the Android Kotlin protocol layer parses the exact
 * same golden aexdeck-1 JSON fixtures validated by Go's internal/transport/contract_test.go.
 */
class ProtocolContractTest {

  private fun loadFixtures(): JsonObject {
    val candidates = listOf(
      File("../../testdata/protocol_golden/fixtures.json"),
      File("../testdata/protocol_golden/fixtures.json"),
      File("testdata/protocol_golden/fixtures.json"),
    )
    val file = candidates.firstOrNull { it.isFile }
      ?: error("Could not locate testdata/protocol_golden/fixtures.json from ${File(".").absolutePath}")
    return UcpProtocol.json.parseToJsonElement(file.readText()).jsonObject
  }

  @Test
  fun `android parses all shared aexdeck-1 golden contract fixtures`() {
    val fixtures = loadFixtures()

    val hsReqEnv = UcpProtocol.decodeEnvelope(fixtures.getValue("handshake_req").toString().toByteArray())
    assertNotNull(hsReqEnv)
    assertEquals(UcpProtocol.TYPE_HANDSHAKE_REQ, hsReqEnv!!.type)
    val hsReq = UcpProtocol.json.decodeFromJsonElement(
      UcpProtocol.HandshakeRequestDto.serializer(),
      hsReqEnv.payload!!,
    )
    assertEquals(UcpProtocol.VERSION, hsReq.protocolVersion)
    assertEquals("Pixel 9", hsReq.deviceName)
    assertEquals(1765000000L, hsReq.timestamp)

    val hsRespEnv = UcpProtocol.decodeEnvelope(fixtures.getValue("handshake_resp").toString().toByteArray())
    assertEquals(UcpProtocol.TYPE_HANDSHAKE_RESP, hsRespEnv!!.type)
    val hsResp = UcpProtocol.json.decodeFromJsonElement(
      UcpProtocol.HandshakeResponseDto.serializer(),
      hsRespEnv.payload!!,
    )
    assertEquals(UcpProtocol.STATUS_APPROVED, hsResp.status)
    assertEquals("1.2.0", hsResp.hostVersion)

    val chReqEnv = UcpProtocol.decodeEnvelope(fixtures.getValue("challenge_req").toString().toByteArray())
    assertEquals(UcpProtocol.TYPE_CHALLENGE_REQ, chReqEnv!!.type)
    val chReq = UcpProtocol.json.decodeFromJsonElement(
      UcpProtocol.ChallengeRequestDto.serializer(),
      chReqEnv.payload!!,
    )
    assertEquals("deadbeef01020304", chReq.challengeHex)
    assertTrue(chReq.hostSignature.isNotBlank())

    val chRespEnv = UcpProtocol.decodeEnvelope(fixtures.getValue("challenge_resp").toString().toByteArray())
    assertEquals(UcpProtocol.TYPE_CHALLENGE_RESP, chRespEnv!!.type)
    val chResp = UcpProtocol.json.decodeFromJsonElement(
      UcpProtocol.ChallengeResponseDto.serializer(),
      chRespEnv.payload!!,
    )
    assertEquals(UcpProtocol.VERSION, chResp.protocolVersion)
    assertTrue(chResp.signatureBase64.isNotBlank())

    val macroCmdEnv = UcpProtocol.decodeEnvelope(fixtures.getValue("macro_cmd").toString().toByteArray())
    assertEquals(UcpProtocol.TYPE_MACRO_CMD, macroCmdEnv!!.type)
    val macroCmd = UcpProtocol.json.decodeFromJsonElement(
      UcpProtocol.MacroCommandRequestDto.serializer(),
      macroCmdEnv.payload!!,
    )
    assertEquals("volume-set", macroCmd.macroId)
    assertEquals("volume_set", macroCmd.action)

    val macroRespEnv = UcpProtocol.decodeEnvelope(fixtures.getValue("macro_resp").toString().toByteArray())
    assertEquals(UcpProtocol.TYPE_MACRO_RESP, macroRespEnv!!.type)
    val macroResp = UcpProtocol.json.decodeFromJsonElement(
      UcpProtocol.MacroCommandResponseDto.serializer(),
      macroRespEnv.payload!!,
    )
    assertTrue(macroResp.success)
    assertEquals("ok", macroResp.output)

    val vol = UcpProtocol.parseVolumeState(
      UcpProtocol.decodeEnvelope(fixtures.getValue("volume_state").toString().toByteArray())!!.payload,
    )!!
    assertEquals(72, vol.volume)
    assertFalse(vol.muted)
    assertEquals(72, vol.lastNonZeroVolume)

    val media = UcpProtocol.parseMediaState(
      UcpProtocol.decodeEnvelope(fixtures.getValue("media_state").toString().toByteArray())!!.payload,
    )!!
    assertTrue(media.hasActivePlayer)
    assertEquals("Midnight City", media.title)
    assertEquals(1, media.players.size)
    assertTrue(media.artworkInline)

    val disp = UcpProtocol.parseDisplayState(
      UcpProtocol.decodeEnvelope(fixtures.getValue("display_state").toString().toByteArray())!!.payload,
    )!!
    assertTrue(disp.available)
    assertEquals(80, disp.displays.single().brightness)
    assertEquals(3200, disp.nightLight.temperature)

    val bat = UcpProtocol.parseBatteryState(
      UcpProtocol.decodeEnvelope(fixtures.getValue("battery_state").toString().toByteArray())!!.payload,
    )!!
    assertTrue(bat.available)
    assertEquals(84, bat.devices.single().percentage)
    assertEquals(90, bat.devices.single().components.single().percentage)

    val audio = UcpProtocol.parseAudioState(
      UcpProtocol.decodeEnvelope(fixtures.getValue("audio_state").toString().toByteArray())!!.payload,
    )!!
    assertTrue(audio.available)
    assertTrue(audio.micInUse)
    assertEquals(1, audio.sinks.size)
    assertEquals(1, audio.sources.size)
    assertEquals(1, audio.appStreams.size)

    val power = UcpProtocol.parsePowerState(
      UcpProtocol.decodeEnvelope(fixtures.getValue("power_state").toString().toByteArray()).payload,
    )!!
    assertTrue(power.available)
    assertEquals("balanced", power.activeProfile)
    assertEquals(2400, power.fan.fans.single().rpm)
    assertEquals(54.5, power.thermal.sensors.single().tempC, 0.01)
    val res = requireNotNull(power.resources)
    assertTrue(res.available)
    assertEquals(24.5, requireNotNull(res.cpuPercent), 0.01)
    assertEquals(14400L, res.uptimeSec)
    assertEquals(1250000L, res.netRxBytesPerSec)
    assertEquals(2, res.disks.size)
    assertEquals("/data", res.disks[1].mount)

    val notifEnv = UcpProtocol.decodeEnvelope(fixtures.getValue("notification_event").toString().toByteArray())
    assertEquals(UcpProtocol.TYPE_NOTIFICATION_EVENT, notifEnv.type)
    val notif = UcpProtocol.parseNotificationEvent(notifEnv.payload)!!
    assertEquals("Slack", notif.appName)
    assertEquals(42L, notif.replacesId)
    assertEquals("normal", notif.urgency)
    assertEquals(1765000030L, notif.timestamp)

    val apps = UcpProtocol.parseAppsCatalogJson(fixtures.getValue("apps_catalog").toString())!!
    assertTrue(apps.available)
    assertEquals("code.desktop", apps.apps.single().desktopId)

    val web = UcpProtocol.parseWebProfilesJson(fixtures.getValue("web_profiles").toString())!!
    assertTrue(web.chromeAvailable)
    assertEquals("Default", web.profiles.single().profileDir)

    val discEnv = UcpProtocol.decodeEnvelope(fixtures.getValue("disconnect").toString().toByteArray())!!
    assertEquals(UcpProtocol.TYPE_DISCONNECT, discEnv.type)
    val disc = UcpProtocol.parseDisconnectPayload(discEnv.payload)!!
    assertEquals(UcpProtocol.DISCONNECT_REASON_MANUAL, disc.reason)
  }
}
