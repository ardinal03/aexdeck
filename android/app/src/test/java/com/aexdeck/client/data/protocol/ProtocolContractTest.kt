package com.aexdeck.client.data.protocol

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
    return AexDeckProtocol.json.parseToJsonElement(file.readText()).jsonObject
  }

  @Test
  fun `android parses all shared aexdeck-1 golden contract fixtures`() {
    val fixtures = loadFixtures()

    val hsReqEnv = AexDeckProtocol.decodeEnvelope(fixtures.getValue("handshake_req").toString().toByteArray())
    assertNotNull(hsReqEnv)
    assertEquals(AexDeckProtocol.TYPE_HANDSHAKE_REQ, hsReqEnv!!.type)
    val hsReq = AexDeckProtocol.json.decodeFromJsonElement(
      AexDeckProtocol.HandshakeRequestDto.serializer(),
      hsReqEnv.payload!!,
    )
    assertEquals(AexDeckProtocol.VERSION, hsReq.protocolVersion)
    assertEquals("Pixel 9", hsReq.deviceName)
    assertEquals(1765000000L, hsReq.timestamp)

    val hsRespEnv = AexDeckProtocol.decodeEnvelope(fixtures.getValue("handshake_resp").toString().toByteArray())
    assertEquals(AexDeckProtocol.TYPE_HANDSHAKE_RESP, hsRespEnv!!.type)
    val hsResp = AexDeckProtocol.json.decodeFromJsonElement(
      AexDeckProtocol.HandshakeResponseDto.serializer(),
      hsRespEnv.payload!!,
    )
    assertEquals(AexDeckProtocol.STATUS_APPROVED, hsResp.status)
    assertEquals("1.2.0", hsResp.hostVersion)

    val chReqEnv = AexDeckProtocol.decodeEnvelope(fixtures.getValue("challenge_req").toString().toByteArray())
    assertEquals(AexDeckProtocol.TYPE_CHALLENGE_REQ, chReqEnv!!.type)
    val chReq = AexDeckProtocol.json.decodeFromJsonElement(
      AexDeckProtocol.ChallengeRequestDto.serializer(),
      chReqEnv.payload!!,
    )
    assertEquals("deadbeef01020304", chReq.challengeHex)
    assertTrue(chReq.hostSignature.isNotBlank())

    val chRespEnv = AexDeckProtocol.decodeEnvelope(fixtures.getValue("challenge_resp").toString().toByteArray())
    assertEquals(AexDeckProtocol.TYPE_CHALLENGE_RESP, chRespEnv!!.type)
    val chResp = AexDeckProtocol.json.decodeFromJsonElement(
      AexDeckProtocol.ChallengeResponseDto.serializer(),
      chRespEnv.payload!!,
    )
    assertEquals(AexDeckProtocol.VERSION, chResp.protocolVersion)
    assertTrue(chResp.signatureBase64.isNotBlank())

    val macroCmdEnv = AexDeckProtocol.decodeEnvelope(fixtures.getValue("macro_cmd").toString().toByteArray())
    assertEquals(AexDeckProtocol.TYPE_MACRO_CMD, macroCmdEnv!!.type)
    val macroCmd = AexDeckProtocol.json.decodeFromJsonElement(
      AexDeckProtocol.MacroCommandRequestDto.serializer(),
      macroCmdEnv.payload!!,
    )
    assertEquals("volume-set", macroCmd.macroId)
    assertEquals("volume_set", macroCmd.action)

    val macroRespEnv = AexDeckProtocol.decodeEnvelope(fixtures.getValue("macro_resp").toString().toByteArray())
    assertEquals(AexDeckProtocol.TYPE_MACRO_RESP, macroRespEnv!!.type)
    val macroResp = AexDeckProtocol.json.decodeFromJsonElement(
      AexDeckProtocol.MacroCommandResponseDto.serializer(),
      macroRespEnv.payload!!,
    )
    assertTrue(macroResp.success)
    assertEquals("ok", macroResp.output)

    val vol = AexDeckProtocol.parseVolumeState(
      AexDeckProtocol.decodeEnvelope(fixtures.getValue("volume_state").toString().toByteArray())!!.payload,
    )!!
    assertEquals(72, vol.volume)
    assertFalse(vol.muted)
    assertEquals(72, vol.lastNonZeroVolume)

    val media = AexDeckProtocol.parseMediaState(
      AexDeckProtocol.decodeEnvelope(fixtures.getValue("media_state").toString().toByteArray())!!.payload,
    )!!
    assertTrue(media.hasActivePlayer)
    assertEquals("Midnight City", media.title)
    assertEquals(1, media.players.size)
    assertTrue(media.artworkInline)

    val disp = AexDeckProtocol.parseDisplayState(
      AexDeckProtocol.decodeEnvelope(fixtures.getValue("display_state").toString().toByteArray())!!.payload,
    )!!
    assertTrue(disp.available)
    assertEquals(80, disp.displays.single().brightness)
    assertEquals(3200, disp.nightLight.temperature)

    val bat = AexDeckProtocol.parseBatteryState(
      AexDeckProtocol.decodeEnvelope(fixtures.getValue("battery_state").toString().toByteArray())!!.payload,
    )!!
    assertTrue(bat.available)
    assertEquals(84, bat.devices.single().percentage)
    assertEquals(90, bat.devices.single().components.single().percentage)

    val audio = AexDeckProtocol.parseAudioState(
      AexDeckProtocol.decodeEnvelope(fixtures.getValue("audio_state").toString().toByteArray())!!.payload,
    )!!
    assertTrue(audio.available)
    assertTrue(audio.micInUse)
    assertEquals(1, audio.sinks.size)
    assertEquals(1, audio.sources.size)
    assertEquals(1, audio.appStreams.size)

    val power = AexDeckProtocol.parsePowerState(
      AexDeckProtocol.decodeEnvelope(fixtures.getValue("power_state").toString().toByteArray()).payload,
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

    val notifEnv = AexDeckProtocol.decodeEnvelope(fixtures.getValue("notification_event").toString().toByteArray())
    assertEquals(AexDeckProtocol.TYPE_NOTIFICATION_EVENT, notifEnv.type)
    val notif = AexDeckProtocol.parseNotificationEvent(notifEnv.payload)!!
    assertEquals("Slack", notif.appName)
    assertEquals(42L, notif.replacesId)
    assertEquals("normal", notif.urgency)
    assertEquals(1765000030L, notif.timestamp)

    val winEnv = AexDeckProtocol.decodeEnvelope(fixtures.getValue("windows_state").toString().toByteArray())
    assertEquals(AexDeckProtocol.TYPE_WINDOWS_STATE, winEnv.type)
    val winState = AexDeckProtocol.parseWindowsState(winEnv.payload)!!
    assertTrue(winState.available)
    assertFalse(winState.setupRequired)
    assertEquals("1", winState.bridgeVersion)
    assertEquals(2, winState.workspaceCount)
    assertEquals("1048576", winState.focusedWindowId)
    assertEquals(1, winState.windows.size)
    assertEquals("code.desktop", winState.windows.single().desktopId)
    assertEquals("DP-1", winState.windows.single().monitorName)
    assertTrue(winState.windows.single().focused)

    val apps = AexDeckProtocol.parseAppsCatalogJson(fixtures.getValue("apps_catalog").toString())!!
    assertTrue(apps.available)
    assertEquals("code.desktop", apps.apps.single().desktopId)

    val web = AexDeckProtocol.parseWebProfilesJson(fixtures.getValue("web_profiles").toString())!!
    assertTrue(web.chromeAvailable)
    assertEquals("Default", web.profiles.single().profileDir)

    val extEnv = AexDeckProtocol.decodeEnvelope(fixtures.getValue("extensions_state").toString().toByteArray())
    assertEquals(AexDeckProtocol.TYPE_EXTENSIONS_STATE, extEnv.type)
    val extState = AexDeckProtocol.parseExtensionsState(extEnv.payload)
    assertTrue(extState.synced)
    assertEquals(2, extState.extensions.size)
    val quickFocus = extState.extensions[0]
    assertEquals("quickfocus", quickFocus.id)
    assertEquals("Quick Focus", quickFocus.name)
    assertEquals("2.2.0", quickFocus.version)
    assertEquals("running", quickFocus.status)
    assertTrue(quickFocus.isRunning)
    assertEquals("ext-0123456789abcdef", quickFocus.iconId)
    assertEquals(listOf("windows_get", "window_focus"), quickFocus.actions)
    assertEquals(listOf("windows_state"), quickFocus.stateTypes)
    assertEquals(1, quickFocus.tileActions.size)
    val tileAction = quickFocus.tileActions.single()
    assertEquals("window_focus", tileAction.action)
    assertEquals("Focus Window", tileAction.label)
    assertEquals("Focus a specific desktop window", tileAction.description)
    assertEquals("window", tileAction.icon)
    assertEquals("trigger", tileAction.kind)
    assertEquals("active_window", tileAction.badgeVar)
    assertEquals("sky", tileAction.accent)
    assertFalse(tileAction.confirm)
    assertEquals(1, tileAction.paramsSchema.size)
    val windowParam = tileAction.paramsSchema.single()
    assertEquals("window_id", windowParam.key)
    assertEquals("Window ID", windowParam.label)
    assertEquals("string", windowParam.type)
    assertTrue(windowParam.required)
    assertEquals("1048576", windowParam.placeholder)
    assertEquals(32, windowParam.maxLength)
    assertEquals(1, quickFocus.variables.size)
    assertEquals("active_window", quickFocus.variables.single().key)
    assertEquals("Active Window", quickFocus.variables.single().label)
    assertEquals("string", quickFocus.variables.single().type)

    val notifications = extState.extensions[1]
    assertEquals("notifications", notifications.id)
    assertEquals("disabled", notifications.status)
    assertFalse(notifications.isRunning)
    assertEquals(listOf("notification_event"), notifications.stateTypes)
    assertTrue(extState.isExtensionEnabled("quickfocus"))
    assertFalse(extState.isExtensionEnabled("notifications"))

    val extVarsEnv = AexDeckProtocol.decodeEnvelope(
      fixtures.getValue("extension_vars_state").toString().toByteArray(),
    )
    assertEquals(AexDeckProtocol.TYPE_EXTENSION_VARS_STATE, extVarsEnv.type)
    val extVars = AexDeckProtocol.parseExtensionVarsState(extVarsEnv.payload)!!
    assertEquals("quickfocus", extVars.extensionId)
    assertEquals("Visual Studio Code", extVars.variables["active_window"])
    assertEquals(1765000040L, extVars.updatedAt)

    val discEnv = AexDeckProtocol.decodeEnvelope(fixtures.getValue("disconnect").toString().toByteArray())!!
    assertEquals(AexDeckProtocol.TYPE_DISCONNECT, discEnv.type)
    val disc = AexDeckProtocol.parseDisconnectPayload(discEnv.payload)!!
    assertEquals(AexDeckProtocol.DISCONNECT_REASON_MANUAL, disc.reason)
  }
}
