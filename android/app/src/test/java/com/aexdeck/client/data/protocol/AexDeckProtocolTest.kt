package com.aexdeck.client.data.protocol

import com.aexdeck.client.data.crypto.Ed25519Crypto
import com.aexdeck.client.domain.model.HostExtensionInfo
import com.aexdeck.client.domain.model.HostExtensionsState
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class AexDeckProtocolTest {
  @Test
  fun ed25519KeySignVerifyAndDeviceIdMatchAexDeck1() {
    val seed = Ed25519Crypto.generatePrivateKeySeed()
    val pub = Ed25519Crypto.publicKeyFromSeed(seed)
    assertEquals(32, pub.size)

    val deviceId = Ed25519Crypto.deviceId(pub)
    assertEquals(64, deviceId.length)

    val pubB64 = Ed25519Crypto.encodeBase64(pub)
    val payload = AexDeckProtocol.handshakeRequestSigningPayload(
      deviceId = deviceId,
      deviceName = "Huawei P40",
      publicKeyBase64 = pubB64,
      timestamp = 1_700_000_000L,
    )
    val expectedCanonical = "aexdeck-1\n$deviceId\nHuawei P40\n$pubB64\n1700000000"
    assertEquals(expectedCanonical, String(payload, Charsets.UTF_8))

    val sig = Ed25519Crypto.sign(seed, payload)
    assertEquals(64, sig.size)
    assertTrue(Ed25519Crypto.verify(pub, payload, sig))
    assertFalse(Ed25519Crypto.verify(pub, "tampered".toByteArray(), sig))
  }

  @Test
  fun frameCodecRoundTripMatches4ByteBigEndian() {
    val original = AexDeckProtocol.buildMacroCommand("macro-1", "lock_screen")
    val out = ByteArrayOutputStream()
    FrameCodec.writeFrame(out, original)

    val wire = out.toByteArray()
    assertEquals(4 + original.size, wire.size)

    val decoded = FrameCodec.readFrame(ByteArrayInputStream(wire))
    assertArrayEquals(original, decoded)

    val env = AexDeckProtocol.decodeEnvelope(decoded)
    assertEquals(AexDeckProtocol.TYPE_MACRO_CMD, env.type)
    val req = AexDeckProtocol.decodePayload<AexDeckProtocol.MacroCommandRequestDto>(env.payload)
    assertNotNull(req)
    assertEquals("macro-1", req!!.macroId)
    assertEquals("lock_screen", req.action)
  }

  @Test
  fun volumeSetAndVolumeStateSerializationRoundTrip() {
    val frame = AexDeckProtocol.buildVolumeSetCommand("vol-1", 125)
    val env = AexDeckProtocol.decodeEnvelope(frame)
    assertEquals(AexDeckProtocol.TYPE_MACRO_CMD, env.type)
    val req = AexDeckProtocol.decodePayload<AexDeckProtocol.MacroCommandRequestDto>(env.payload)
    assertEquals("volume_set", req?.action)
    val params = AexDeckProtocol.decodePayload<AexDeckProtocol.VolumeSetParamsDto>(req?.params)
    assertEquals(100, params?.volume)

    val parsed = AexDeckProtocol.parseVolumeStateJson(
      """{"volume":0,"muted":false,"available":true,"sink_name":"Headphones","last_non_zero_volume":65}""",
    )
    assertNotNull(parsed)
    assertEquals(0, parsed!!.volume)
    assertTrue("Volume 0 must force muted=true", parsed.muted)
    assertTrue(parsed.available)
    assertEquals("Headphones", parsed.sinkName)
    assertEquals(65, parsed.lastNonZeroVolume)
  }

  @Test
  fun mediaStateAndVolumeStateParsersAreMutuallyExclusive() {
    val mediaJson = """
      {
        "available": true,
        "has_active_player": true,
        "player_id": "org.mpris.MediaPlayer2.spotify",
        "player_name": "Spotify",
        "title": "Midnight City",
        "artist": "M83",
        "playback_status": "Playing",
        "can_play": true,
        "can_pause": true,
        "can_go_next": true,
        "can_go_previous": true,
        "can_seek": true,
        "artwork_id": "abcd1234",
        "artwork_url": "https://i.scdn.co/image/test",
        "artwork_inline": false,
        "players": [
          {"player_id": "org.mpris.MediaPlayer2.spotify", "player_name": "Spotify", "playback_status": "Playing"}
        ]
      }
    """.trimIndent()

    // Media JSON must never collide with volume parser
    assertNull(AexDeckProtocol.parseVolumeStateJson(mediaJson))

    val media = AexDeckProtocol.parseMediaStateJson(mediaJson)
    assertNotNull(media)
    assertTrue(media!!.hasActivePlayer)
    assertEquals("Spotify", media.playerName)
    assertEquals("Midnight City", media.title)
    assertEquals(1, media.players.size)

    // Volume JSON must never collide with media parser
    val volJson = """{"volume":50,"muted":false,"available":true}"""
    assertNull(AexDeckProtocol.parseMediaStateJson(volJson))

    // Artwork payload round-trip
    val art = AexDeckProtocol.parseMediaArtworkJson(
      """{"artwork_id":"abcd1234","mime_type":"image/jpeg","data_base64":"AQID"}""",
    )
    assertNotNull(art)
    assertEquals("abcd1234", art!!.artworkId)
    assertEquals("image/jpeg", art.mimeType)
    assertEquals("AQID", art.dataBase64)

    // Artwork and app icon parsers must be mutually exclusive (BUG-03)
    val iconJson = """{"icon_id":"4f8a9c12e3b07d55","mime_type":"image/png","data_base64":"iVBORw0K"}"""
    assertNull(AexDeckProtocol.parseMediaArtworkJson(iconJson))
    assertNull(AexDeckProtocol.parseAppIconJson("""{"artwork_id":"abcd1234","mime_type":"image/jpeg","data_base64":"AQID"}"""))
  }

  @Test
  fun connectRequestParsingAndSignatureMatchAexDeck1() {
    val hostSeed = Ed25519Crypto.generatePrivateKeySeed()
    val hostPub = Ed25519Crypto.publicKeyFromSeed(hostSeed)
    val hostId = Ed25519Crypto.deviceId(hostPub)
    val targetDeviceId = "65947ff7ccdd4da3f5b1549cb9761c7c47597f7961043d807c3467011619d09e"
    val ts = 1_700_000_000L

    val signPayload = AexDeckProtocol.connectRequestSigningPayload(
      hostId = hostId,
      targetDeviceId = targetDeviceId,
      tcpPort = 18443,
      timestamp = ts,
    )
    assertEquals(
      "aexdeck-1\nconnect_req\n$hostId\n$targetDeviceId\n18443\n1700000000",
      String(signPayload, Charsets.UTF_8),
    )

    val sigB64 = Ed25519Crypto.encodeBase64(Ed25519Crypto.sign(hostSeed, signPayload))
    val wireJson = """
      {
        "type": "connect_req",
        "protocol_version": "aexdeck-1",
        "host_id": "$hostId",
        "host_name": "AEXDeck",
        "target_device_id": "$targetDeviceId",
        "tcp_port": 18443,
        "timestamp": $ts,
        "signature": "$sigB64"
      }
    """.trimIndent().toByteArray(Charsets.UTF_8)

    val parsed = AexDeckProtocol.parseConnectRequest(wireJson)
    assertTrue(parsed != null)
    assertEquals("aexdeck-1", parsed!!.protocolVersion)
    assertEquals(hostId, parsed.hostId)
    assertEquals(targetDeviceId, parsed.targetDeviceId)
    assertEquals(18443, parsed.tcpPort)
    assertEquals(ts, parsed.timestamp)
    assertTrue(
      Ed25519Crypto.verify(
        hostPub,
        AexDeckProtocol.connectRequestSigningPayload(parsed.hostId, parsed.targetDeviceId, parsed.tcpPort, parsed.timestamp),
        Ed25519Crypto.decodeBase64(parsed.signatureBase64),
      ),
    )

    // Host IP binding in connect_req canonical payload and JSON deserialization (BUG-07)
    val hostIp = "192.168.1.42"
    val ipBoundPayload = AexDeckProtocol.connectRequestSigningPayload(
      hostId = hostId,
      targetDeviceId = targetDeviceId,
      tcpPort = 18443,
      timestamp = ts,
      hostIp = hostIp,
    )
    assertEquals(
      "aexdeck-1\nconnect_req\n$hostId\n$targetDeviceId\n18443\n1700000000\n192.168.1.42",
      String(ipBoundPayload, Charsets.UTF_8),
    )
    val ipBoundSigB64 = Ed25519Crypto.encodeBase64(Ed25519Crypto.sign(hostSeed, ipBoundPayload))
    val ipBoundWireJson = """
      {
        "type": "connect_req",
        "protocol_version": "aexdeck-1",
        "host_id": "$hostId",
        "host_name": "AEXDeck",
        "target_device_id": "$targetDeviceId",
        "tcp_port": 18443,
        "timestamp": $ts,
        "host_ip": "$hostIp",
        "signature": "$ipBoundSigB64"
      }
    """.trimIndent().toByteArray(Charsets.UTF_8)

    val parsedWithIp = AexDeckProtocol.parseConnectRequest(ipBoundWireJson)
    assertNotNull(parsedWithIp)
    assertEquals(hostIp, parsedWithIp!!.hostIp)
    assertTrue(
      Ed25519Crypto.verify(
        hostPub,
        AexDeckProtocol.connectRequestSigningPayload(
          parsedWithIp.hostId,
          parsedWithIp.targetDeviceId,
          parsedWithIp.tcpPort,
          parsedWithIp.timestamp,
          parsedWithIp.hostIp,
        ),
        Ed25519Crypto.decodeBase64(parsedWithIp.signatureBase64),
      ),
    )
  }

  @Test
  fun displayStateParserIsMutuallyExclusiveAndClampsValues() {
    val displayJson = """
      {
        "available": true,
        "displays": [
          {
            "id": "builtin:eDP-1",
            "name": "Built-in display",
            "connector": "eDP-1",
            "is_builtin": true,
            "brightness": 120,
            "available": true,
            "backend": "mutter"
          },
          {
            "id": "ext:DP-1",
            "name": "MSI MD241P",
            "connector": "DP-1",
            "is_builtin": false,
            "brightness": -5,
            "available": false,
            "backend": "ddcutil",
            "unavailable_reason": "ddcutil_missing"
          }
        ],
        "night_light": {
          "supported": true,
          "enabled": true,
          "active": true,
          "temperature": 2700,
          "min_temperature": 1700,
          "max_temperature": 6500
        }
      }
    """.trimIndent()

    assertNull(AexDeckProtocol.parseVolumeStateJson(displayJson))
    assertNull(AexDeckProtocol.parseMediaStateJson(displayJson))

    val parsed = AexDeckProtocol.parseDisplayStateJson(displayJson)
    assertNotNull(parsed)
    assertTrue(parsed!!.available)
    assertEquals(2, parsed.displays.size)
    assertEquals(100, parsed.displays[0].brightness)
    assertEquals(0, parsed.displays[1].brightness)
    assertEquals("ddcutil_missing", parsed.displays[1].unavailableReason)
    assertTrue(parsed.nightLight.supported)
    assertTrue(parsed.nightLight.enabled)
    assertEquals(2700, parsed.nightLight.temperature)
    assertNull(AexDeckProtocol.parseBatteryStateJson(displayJson))
  }

  @Test
  fun batteryStateParserIsMutuallyExclusiveAndClampsValues() {
    val batteryJson = """
      {
        "available": true,
        "devices": [
          {
            "id": "upower:BAT0",
            "name": "Laptop",
            "category": "laptop",
            "connection_type": "internal",
            "is_host_battery": true,
            "percentage": 115,
            "is_coarse": false,
            "coarse_level": "",
            "state": "fully_charged",
            "warning_level": "none",
            "time_to_empty_sec": -10,
            "time_to_full_sec": 0,
            "capacity_percent": 102,
            "updated_at": 1796290314,
            "source": "upower"
          },
          {
            "id": "bt:78:c1:1d:c0:83:4c",
            "name": "Galaxy Buds3 FE",
            "category": "headset",
            "connection_type": "bluetooth",
            "is_host_battery": false,
            "percentage": -3,
            "is_coarse": true,
            "coarse_level": "low",
            "state": "discharging",
            "warning_level": "low",
            "time_to_empty_sec": 0,
            "time_to_full_sec": 0,
            "capacity_percent": 0,
            "updated_at": 1796290320,
            "source": "upower+bluez+galaxybuds",
            "components": [
              {
                "id": "left",
                "label": "Left",
                "percentage": 105,
                "available": true,
                "charging": false,
                "placement": "in_open_case",
                "updated_at": 1796290320
              },
              {
                "id": "right",
                "label": "Right",
                "percentage": 96,
                "available": true,
                "charging": false,
                "placement": "wearing",
                "updated_at": 1796290320
              },
              {
                "id": "case",
                "label": "Case",
                "percentage": 38,
                "available": true,
                "charging": false,
                "stale": true,
                "updated_at": -5
              }
            ]
          }
        ],
        "bluez_hint": {
          "show": true,
          "experimental_enabled": false,
          "missing_devices": ["KiiP-Y6"]
        }
      }
    """.trimIndent()

    assertNull(AexDeckProtocol.parseVolumeStateJson(batteryJson))
    assertNull(AexDeckProtocol.parseMediaStateJson(batteryJson))
    assertNull(AexDeckProtocol.parseDisplayStateJson(batteryJson))

    val parsed = AexDeckProtocol.parseBatteryStateJson(batteryJson)
    assertNotNull(parsed)
    assertTrue(parsed!!.available)
    assertEquals(2, parsed.devices.size)
    assertEquals(100, parsed.devices[0].percentage)
    assertEquals(0L, parsed.devices[0].timeToEmptySec)
    assertEquals(100, parsed.devices[0].capacityPercent)
    assertTrue(parsed.devices[0].isHostBattery)
    assertEquals(0, parsed.devices[1].percentage)
    assertTrue(parsed.devices[1].isCoarse)
    assertEquals("low", parsed.devices[1].coarseLevel)
    assertEquals(3, parsed.devices[1].components.size)
    assertEquals(100, parsed.devices[1].components[0].percentage)
    assertEquals("in_open_case", parsed.devices[1].components[0].placement)
    assertEquals(38, parsed.devices[1].components[2].percentage)
    assertTrue(parsed.devices[1].components[2].stale)
    assertEquals(0L, parsed.devices[1].components[2].updatedAt)
    assertTrue(parsed.bluezHint.show)
    assertFalse(parsed.bluezHint.experimentalEnabled)
    assertEquals(listOf("KiiP-Y6"), parsed.bluezHint.missingDevices)
  }

  @Test
  fun appsProtocolParsersDecodeCatalogIconAndLaunchResult() {
    val catalogJson = """
      {
        "available": true,
        "updated_at": 1796300400,
        "apps": [
          {
            "desktop_id": "google-chrome.desktop",
            "name": "Google Chrome",
            "comment": "Access the Internet",
            "category": "internet",
            "is_favorite": true,
            "favorite_order": 0,
            "icon_id": "4f8a9c12e3b07d55",
            "source": "system"
          },
          {
            "desktop_id": "jetbrains-studio-123.desktop",
            "name": "Android Studio",
            "category": "dev",
            "is_favorite": false,
            "favorite_order": -1,
            "icon_id": "9a1d7c40f2e18b33",
            "source": "local"
          }
        ]
      }
    """.trimIndent()

    assertNull(AexDeckProtocol.parseVolumeStateJson(catalogJson))
    assertNull(AexDeckProtocol.parseBatteryStateJson(catalogJson))

    val catalog = AexDeckProtocol.parseAppsCatalogJson(catalogJson)
    assertNotNull(catalog)
    assertTrue(catalog!!.available)
    assertEquals(2, catalog.apps.size)
    assertEquals("google-chrome.desktop", catalog.apps[0].desktopId)
    assertTrue(catalog.apps[0].isFavorite)
    assertEquals("4f8a9c12e3b07d55", catalog.apps[0].iconId)
    assertEquals("dev", catalog.apps[1].category)

    val iconJson = """{"icon_id":"4f8a9c12e3b07d55","mime_type":"image/png","data_base64":"iVBORw0K"}"""
    val icon = AexDeckProtocol.parseAppIconJson(iconJson)
    assertNotNull(icon)
    assertEquals("image/png", icon!!.mimeType)
    assertEquals("iVBORw0K", icon.dataBase64)

    val launchJson = """{"desktop_id":"google-chrome.desktop","name":"Google Chrome","launched":true}"""
    val launch = AexDeckProtocol.parseAppLaunchResultJson(launchJson)
    assertNotNull(launch)
    assertTrue(launch!!.launched)
    assertEquals("Google Chrome", launch.name)
  }

  @Test
  fun audioStateParserIsMutuallyExclusiveAndClampsValues() {
    val audioJson = """
      {
        "available": true,
        "default_sink_name": "usb_sink",
        "default_source_name": "bluez_mic",
        "mic_volume": 125,
        "mic_muted": false,
        "mic_available": true,
        "mic_in_use": true,
        "mic_active_apps": ["Google Chrome"],
        "sinks": [
          {"index": 1, "name": "usb_sink", "description": "USB Audio", "device_type": "usb", "volume": 110, "muted": false, "is_default": true, "state": "RUNNING"}
        ],
        "sources": [
          {"index": 11, "name": "bluez_mic", "description": "Galaxy Buds3 FE", "device_type": "bluetooth", "volume": -5, "muted": false, "is_default": true}
        ],
        "app_streams": [
          {"id": 100, "app_name": "Google Chrome", "stream_name": "YouTube", "sink_index": 1, "sink_name": "usb_sink", "volume": 140, "muted": false}
        ]
      }
    """.trimIndent()

    assertNull(AexDeckProtocol.parseVolumeStateJson(audioJson))
    assertNull(AexDeckProtocol.parseMediaStateJson(audioJson))
    assertNull(AexDeckProtocol.parseDisplayStateJson(audioJson))
    assertNull(AexDeckProtocol.parseBatteryStateJson(audioJson))

    val parsed = AexDeckProtocol.parseAudioStateJson(audioJson)
    assertNotNull(parsed)
    assertTrue(parsed!!.available)
    assertEquals(100, parsed.micVolume)
    assertTrue(parsed.micInUse)
    assertEquals(listOf("Google Chrome"), parsed.micActiveApps)
    assertEquals(100, parsed.sinks[0].volume)
    assertEquals(0, parsed.sources[0].volume)
    assertEquals(100, parsed.appStreams[0].volume)
  }

  @Test
  fun powerStateParserIsMutuallyExclusiveAndDecodesFields() {
    val powerJson = """
      {
        "available": true,
        "profile_available": true,
        "active_profile": "balanced",
        "available_profiles": ["power-saver", "balanced", "performance"],
        "performance_degraded": "",
        "actions": {
          "can_suspend": true,
          "can_restart": true,
          "can_shutdown": true
        },
        "fan": {
          "supported": true,
          "controllable": true,
          "setup_required": false,
          "mode": "auto",
          "driver": "hp",
          "fans": [
            {"id": "fan1", "label": "Fan 1", "rpm": 2576},
            {"id": "fan2", "label": "Fan 2", "rpm": -5}
          ]
        },
        "thermal": {
          "available": true,
          "sensors": [
            {"id": "cpu", "label": "CPU", "temp_c": 45.6, "source": "k10temp"},
            {"id": "gpu", "label": "GPU", "temp_c": 45.0, "source": "amdgpu"}
          ]
        }
      }
    """.trimIndent()

    assertNull(AexDeckProtocol.parseVolumeStateJson(powerJson))
    assertNull(AexDeckProtocol.parseMediaStateJson(powerJson))
    assertNull(AexDeckProtocol.parseDisplayStateJson(powerJson))
    assertNull(AexDeckProtocol.parseBatteryStateJson(powerJson))
    assertNull(AexDeckProtocol.parseAudioStateJson(powerJson))

    val parsed = AexDeckProtocol.parsePowerStateJson(powerJson)
    assertNotNull(parsed)
    assertTrue(parsed!!.available)
    assertTrue(parsed.profileAvailable)
    assertEquals("balanced", parsed.activeProfile)
    assertEquals(listOf("power-saver", "balanced", "performance"), parsed.availableProfiles)
    assertTrue(parsed.actions.canSuspend)
    assertTrue(parsed.fan.supported)
    assertEquals("auto", parsed.fan.mode)
    assertEquals(2576, parsed.fan.fans[0].rpm)
    assertEquals(0, parsed.fan.fans[1].rpm)
    assertEquals(2, parsed.thermal.sensors.size)
    assertEquals(45.6, parsed.thermal.sensors[0].tempC, 0.01)
  }

  @Test
  fun challengeHexValidationEnforcesStrict64HexChars() {
    assertTrue(AexDeckProtocol.isValidChallengeHex("0123456789abcdef".repeat(4)))
    assertTrue(AexDeckProtocol.isValidChallengeHex("0123456789ABCDEF".repeat(4)))
    assertFalse(AexDeckProtocol.isValidChallengeHex(""))
    assertFalse(AexDeckProtocol.isValidChallengeHex("deadbeef"))
    assertFalse(AexDeckProtocol.isValidChallengeHex("a".repeat(63)))
    assertFalse(AexDeckProtocol.isValidChallengeHex("a".repeat(65)))
    assertFalse(AexDeckProtocol.isValidChallengeHex("z".repeat(64)))
    assertFalse(AexDeckProtocol.isValidChallengeHex("aexdeck-1\n" + "a".repeat(54)))
  }

  @Test
  fun mediaStateSanitizesArtworkUrlToStrictHttpsOnly() {
    assertEquals(
      "https://i.scdn.co/image/ab67616d0000b273",
      AexDeckProtocol.sanitizeArtworkUrl("  https://i.scdn.co/image/ab67616d0000b273  "),
    )
    assertEquals(
      "HTTPS://cdn.example.com/cover.jpg?size=large",
      AexDeckProtocol.sanitizeArtworkUrl("HTTPS://cdn.example.com/cover.jpg?size=large"),
    )

    val rejected = listOf(
      "",
      "http://i.scdn.co/image/test.jpg",
      "file:///etc/passwd",
      "content://com.android.contacts/data/1",
      "data:image/png;base64,iVBORw0KGgo=",
      "https:///missing-host.jpg",
      "https://example.com/space in url.jpg",
      "https://example.com/newline\n.jpg",
      "https://example.com/" + "a".repeat(AexDeckProtocol.MAX_ARTWORK_URL_LENGTH),
    )
    for (url in rejected) {
      assertEquals("Expected '$url' to be rejected", "", AexDeckProtocol.sanitizeArtworkUrl(url))
    }

    val maliciousMediaJson = """
      {
        "available": true,
        "has_active_player": true,
        "title": "Track",
        "artwork_id": "art-1",
        "artwork_url": "file:///data/data/com.aexdeck.client/shared_prefs/aexdeck_identity_ks_v1.xml"
      }
    """.trimIndent()
    val parsed = AexDeckProtocol.parseMediaStateJson(maliciousMediaJson)
    assertNotNull(parsed)
    assertEquals("", parsed!!.artworkUrl)
  }

  @Test
  fun windowsStateParserEnforcesBoundsAndRejectsUnrelatedPayloads() {
    assertNull(AexDeckProtocol.parseWindowsStateJson("""{"available":true,"displays":[]}"""))
    assertNull(AexDeckProtocol.parseWindowsStateJson("""{"available":true,"devices":[],"windows":[]}"""))

    val longTitle = "A".repeat(220)
    val windowsArray = (1..70).joinToString(",") { idx ->
      """{"id":"$idx","title":"$longTitle","app_name":"App $idx","workspace_index":0,"monitor_index":0}"""
    }
    val raw = """
      {
        "available": true,
        "setup_required": false,
        "bridge_version": "1",
        "active_workspace": -2,
        "workspace_count": 0,
        "focused_window_id": "1",
        "windows": [{"id":"  ","title":"ignored"},$windowsArray]
      }
    """.trimIndent()

    val parsed = AexDeckProtocol.parseWindowsStateJson(raw)
    assertNotNull(parsed)
    assertEquals(0, parsed!!.activeWorkspace)
    assertEquals(1, parsed.workspaceCount)
    assertEquals(64, parsed.windows.size)
    assertEquals("1", parsed.windows.first().id)
    assertEquals(160, parsed.windows.first().title.length)
  }

  @Test
  fun windowsStateParserNormalizesNullDeduplicatesIdsAndClampsFields() {
    val nullWindows = AexDeckProtocol.parseWindowsStateJson(
      """
      {
        "available": true,
        "active_workspace": 99,
        "workspace_count": 999,
        "focused_window_id": "${"f".repeat(200)}",
        "windows": null
      }
      """.trimIndent(),
    )
    assertNotNull(nullWindows)
    assertTrue(nullWindows!!.windows.isEmpty())
    assertEquals(32, nullWindows.workspaceCount)
    assertEquals(31, nullWindows.activeWorkspace)
    assertEquals(128, nullWindows.focusedWindowId.length)

    val longId = "w".repeat(180)
    val longDesktop = "d".repeat(180)
    val longIcon = "i".repeat(180)
    val dupJson = """
      {
        "available": true,
        "active_workspace": 5,
        "workspace_count": 3,
        "windows": [
          {"id": "dup-1", "title": "First", "desktop_id": "$longDesktop", "icon_id": "$longIcon"},
          {"id": " dup-1 ", "title": "Duplicate"},
          {"id": "$longId", "title": "Long ID 1"},
          {"id": "${longId}extra", "title": "Long ID 2 (collides after 128-char cap)"}
        ]
      }
    """.trimIndent()
    val parsed = AexDeckProtocol.parseWindowsStateJson(dupJson)
    assertNotNull(parsed)
    assertEquals(3, parsed!!.workspaceCount)
    assertEquals(2, parsed.activeWorkspace)
    assertEquals(2, parsed.windows.size)
    assertEquals("dup-1", parsed.windows[0].id)
    assertEquals("First", parsed.windows[0].title)
    assertEquals(128, parsed.windows[0].desktopId.length)
    assertEquals(128, parsed.windows[0].iconId.length)
    assertEquals(128, parsed.windows[1].id.length)
  }

  @Test
  fun frameCodecRejectsOversizedPreAuthFrameAndAcceptsWithinLimit() {
    val atLimitPayload = ByteArray(FrameCodec.PRE_AUTH_MAX_FRAME_BYTES) { 0x2A }
    val atLimitOut = ByteArrayOutputStream()
    FrameCodec.writeFrame(atLimitOut, atLimitPayload)
    val decoded = FrameCodec.readFrame(
      ByteArrayInputStream(atLimitOut.toByteArray()),
      FrameCodec.PRE_AUTH_MAX_FRAME_BYTES,
    )
    assertEquals(FrameCodec.PRE_AUTH_MAX_FRAME_BYTES, decoded.size)

    val oversizedPayload = ByteArray(FrameCodec.PRE_AUTH_MAX_FRAME_BYTES + 1) { 0x2A }
    val oversizedOut = ByteArrayOutputStream()
    FrameCodec.writeFrame(oversizedOut, oversizedPayload)
    val wire = oversizedOut.toByteArray()

    // Rejected under pre-auth 64 KiB cap.
    val thrown = runCatching {
      FrameCodec.readFrame(ByteArrayInputStream(wire), FrameCodec.PRE_AUTH_MAX_FRAME_BYTES)
    }.exceptionOrNull()
    assertTrue(thrown is java.io.IOException)

    // Still accepted under default post-auth 10 MiB cap.
    val postAuthDecoded = FrameCodec.readFrame(ByteArrayInputStream(wire))
    assertEquals(oversizedPayload.size, postAuthDecoded.size)
  }

  @Test
  fun extensionsStateParserNormalizesNullDeduplicatesIdsAndBoundsFields() {
    val nullPayload = AexDeckProtocol.parseExtensionsState(null)
    assertTrue(nullPayload.synced)
    assertTrue(nullPayload.extensions.isEmpty())

    val nullList = AexDeckProtocol.parseExtensionsStateJson("""{"extensions":null}""")
    assertTrue(nullList.synced)
    assertTrue(nullList.extensions.isEmpty())

    val longId = "x".repeat(100)
    val longName = "N".repeat(120)
    val longVersion = "9".repeat(50)
    val longError = "E".repeat(300)
    val extraItems = (1..40).joinToString(",") { idx ->
      """{"id":"ext-$idx","name":"Ext $idx","version":"1.0.0","status":"running"}"""
    }
    val raw = """
      {
        "extensions": [
          {"id":"   ","name":"Blank ID","status":"running"},
          {"id":"quickfocus","name":"$longName","version":"$longVersion","status":"RUNNING","actions":null,"state_types":null},
          {"id":" quickfocus ","name":"Duplicate QuickFocus","version":"0.1.0","status":"disabled"},
          {"id":"$longId","name":"","version":"1.0","status":"pending_approval","error":"$longError"},
          {"id":"${longId}tail","name":"Collides After 64 Cap","status":"error"},
          {"id":"broken","name":"Broken","status":"unknown_state","error":"boom"},
          {"id":"idle","name":"Idle","status":"unknown_state"},
          $extraItems
        ]
      }
    """.trimIndent()

    val parsed = AexDeckProtocol.parseExtensionsStateJson(raw)
    assertTrue(parsed.synced)
    assertEquals(32, parsed.extensions.size)

    val first = parsed.extensions[0]
    assertEquals("quickfocus", first.id)
    assertEquals(80, first.name.length)
    assertEquals(32, first.version.length)
    assertEquals("running", first.status)
    assertTrue(first.actions.isEmpty())
    assertTrue(first.stateTypes.isEmpty())

    val second = parsed.extensions[1]
    assertEquals(64, second.id.length)
    assertEquals(second.id, second.name)
    assertEquals("pending_approval", second.status)
    assertEquals(200, second.error.length)

    val broken = parsed.extensions[2]
    assertEquals("broken", broken.id)
    assertEquals("error", broken.status)

    val idle = parsed.extensions[3]
    assertEquals("idle", idle.id)
    assertEquals("disabled", idle.status)
  }

  @Test
  fun hostExtensionsStateLegacyCompatibilityAndGating() {
    val legacyUnsynced = HostExtensionsState(synced = false, extensions = emptyList())
    assertTrue(legacyUnsynced.isExtensionEnabled("quickfocus"))
    assertTrue(legacyUnsynced.isExtensionEnabled("notifications"))

    val syncedEmpty = HostExtensionsState(synced = true, extensions = emptyList())
    assertFalse(syncedEmpty.isExtensionEnabled("quickfocus"))
    assertFalse(syncedEmpty.isExtensionEnabled("notifications"))

    val syncedMixed = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "quickfocus", name = "Quick Focus", version = "2.2.0", status = "running"),
        HostExtensionInfo(id = "notifications", name = "Notifications", version = "2.2.0", status = "disabled"),
        HostExtensionInfo(id = "pending-ext", name = "Pending", version = "1.0.0", status = "pending_approval"),
        HostExtensionInfo(id = "err-ext", name = "Err", version = "1.0.0", status = "error"),
      ),
    )
    assertTrue(syncedMixed.isExtensionEnabled("quickfocus"))
    assertFalse(syncedMixed.isExtensionEnabled("notifications"))
    assertFalse(syncedMixed.isExtensionEnabled("pending-ext"))
    assertFalse(syncedMixed.isExtensionEnabled("err-ext"))
    assertFalse(syncedMixed.isExtensionEnabled("missing-ext"))
  }

  @Test
  fun extensionsStateParserIsolatesMalformedEntriesAndSanitizesControlAndBidiChars() {
    val raw = """
      {
        "extensions": [
          null,
          "not-an-object",
          {
            "id": "quickfocus",
            "name": "Quick\u202eFocus\n\t\u001b[31m",
            "version": "2.2.0\r\n",
            "status": "running",
            "actions": ["windows_get", null, 42, "window_focus\u200e"],
            "state_types": ["windows_state", null],
            "error": null
          },
          {
            "id": "broken-ext",
            "name": null,
            "version": null,
            "status": "error",
            "error": "line1\nline2\u202e\u0000"
          }
        ]
      }
    """.trimIndent()

    val parsed = AexDeckProtocol.parseExtensionsStateJson(raw)
    assertTrue(parsed.synced)
    assertEquals(2, parsed.extensions.size)

    val qf = parsed.extensions[0]
    assertEquals("quickfocus", qf.id)
    assertEquals("QuickFocus [31m", qf.name)
    assertEquals("2.2.0", qf.version)
    assertEquals("running", qf.status)
    assertEquals(listOf("windows_get", "window_focus"), qf.actions)
    assertEquals(listOf("windows_state"), qf.stateTypes)
    assertEquals("", qf.error)

    val broken = parsed.extensions[1]
    assertEquals("broken-ext", broken.id)
    assertEquals("broken-ext", broken.name)
    assertEquals("error", broken.status)
    assertEquals("line1 line2", broken.error)
  }

  @Test
  fun extensionsStateParserBoundsHugeRawArrayDeduplicatesEarlyAndCapsStringLists() {
    // 120 duplicates of "quickfocus" followed by 20 unique IDs: raw scan cap is 128,
    // so only the first 8 unique entries after the 120 duplicates (indices 120..127) are scanned.
    val dupQuickFocus = (1..120).joinToString(",") { idx ->
      """{"id":"quickfocus","name":"QF-$idx","version":"1.0.$idx","status":"running"}"""
    }
    val tailUnique = (1..20).joinToString(",") { idx ->
      """{"id":"ext-$idx","name":"Ext $idx","version":"1.0.0","status":"running"}"""
    }
    // 140 blank/duplicate entries before a late action -> exceeds maxItems*4 (32*4 = 128) scan cap.
    val hugeActions = (1..130).joinToString(",") { "\"\"" } + "," + """"action_beyond_cap""""
    val hugeStateTypes = (1..70).joinToString(",") { "\"\"" } + "," + """"state_beyond_cap""""
    val raw = """
      {
        "extensions": [
          {
            "id": "display",
            "name": "Display",
            "version": "2.2.0",
            "status": "running",
            "actions": [$hugeActions],
            "state_types": [$hugeStateTypes]
          },
          $dupQuickFocus,
          $tailUnique
        ]
      }
    """.trimIndent()

    val parsed = AexDeckProtocol.parseExtensionsStateJson(raw)
    assertTrue(parsed.synced)
    // Index 0 ("display") + indices 1..120 (first "quickfocus" kept, 119 dups skipped) + indices 121..127 ("ext-1".."ext-7").
    assertEquals(9, parsed.extensions.size)
    assertEquals("display", parsed.extensions[0].id)
    assertTrue(parsed.extensions[0].actions.isEmpty())
    assertTrue(parsed.extensions[0].stateTypes.isEmpty())
    assertEquals("quickfocus", parsed.extensions[1].id)
    assertEquals("QF-1", parsed.extensions[1].name)
    assertEquals("ext-7", parsed.extensions.last().id)
    assertFalse(parsed.extensions.any { it.id == "ext-8" })
  }

  @Test
  fun extensionsStateV2ParsesIconTileActionsParamsSchemaAndVariablesSafely() {
    val raw = """
      {
        "extensions": [
          {
            "id": "pomodoro",
            "name": "Pomodoro",
            "version": "1.0.0",
            "status": "running",
            "icon_id": "ext-abcdef0123456789\u202e",
            "tile_actions": [
              null,
              {"action": "   ", "label": "Blank"},
              {
                "action": "pomo_toggle",
                "label": "Start\nTimer\u200e",
                "description": "Toggle focus timer",
                "icon": "TIMER",
                "kind": "TOGGLE",
                "state_var": "running",
                "badge_var": "remaining",
                "accent": "EMERALD",
                "confirm": true,
                "confirm_title": "Reset?",
                "confirm_body": "Confirm reset",
                "params_schema": [
                  null,
                  {
                    "key": "minutes",
                    "label": "Minutes",
                    "type": "int",
                    "required": true,
                    "default": "25",
                    "min": 1,
                    "max": 120
                  },
                  {
                    "key": "mode",
                    "label": "Mode",
                    "type": "enum",
                    "options": ["work", "break", "work", null]
                  },
                  {
                    "key": "unknown_type",
                    "label": "Fallback",
                    "type": "unsupported"
                  }
                ]
              },
              {
                "action": "pomo_toggle",
                "label": "Duplicate action ignored"
              }
            ],
            "variables": [
              null,
              {"key": "remaining", "label": "Remaining", "type": "string", "unit": "mm:ss"},
              {"key": "remaining", "label": "Duplicate var ignored", "type": "int"}
            ]
          }
        ]
      }
    """.trimIndent()

    val parsed = AexDeckProtocol.parseExtensionsStateJson(raw)
    assertEquals(1, parsed.extensions.size)
    val ext = parsed.extensions.single()
    assertEquals("ext-abcdef0123456789", ext.iconId)
    assertEquals(1, ext.tileActions.size)
    val action = ext.tileActions.single()
    assertEquals("pomo_toggle", action.action)
    assertEquals("Start Timer", action.label)
    assertEquals("timer", action.icon)
    assertEquals("toggle", action.kind)
    assertTrue(action.isToggle)
    assertEquals("running", action.stateVar)
    assertEquals("remaining", action.badgeVar)
    assertEquals("emerald", action.accent)
    assertTrue(action.confirm)
    assertEquals("Reset?", action.confirmTitle)
    assertEquals("Confirm reset", action.confirmBody)
    assertEquals(3, action.paramsSchema.size)
    assertEquals("int", action.paramsSchema[0].type)
    assertEquals(1, action.paramsSchema[0].min)
    assertEquals(120, action.paramsSchema[0].max)
    assertEquals(listOf("work", "break"), action.paramsSchema[1].options)
    assertEquals("string", action.paramsSchema[2].type)
    assertEquals(1, ext.variables.size)
    assertEquals("remaining", ext.variables.single().key)
    assertEquals("mm:ss", ext.variables.single().unit)
  }

  @Test
  fun extensionVarsStateParserEnforcesBoundsAndSanitizesKeysAndValues() {
    assertNull(AexDeckProtocol.parseExtensionVarsState(null))
    assertNull(AexDeckProtocol.parseExtensionVarsStateJson("""{"extension_id":"   ","variables":{"a":"1"}}"""))
    assertNull(AexDeckProtocol.parseExtensionVarsStateJson("""{"extension_id":"ext1","variables":["bad"]}"""))

    val longKey = "k".repeat(150)
    val longVal = "v".repeat(150)
    val extraVars = (1..40).joinToString(",") { idx -> """"var_$idx":"val_$idx"""" }
    val raw = """
      {
        "extension_id": "pomodoro\u202e",
        "variables": {
          "   ": "blank-key-ignored",
          "non_string": 123,
          "null_val": null,
          "active\u200e": "true\n\t\u0007",
          "$longKey": "$longVal",
          $extraVars
        },
        "updated_at": -10
      }
    """.trimIndent()

    val parsed = AexDeckProtocol.parseExtensionVarsStateJson(raw)
    assertNotNull(parsed)
    assertEquals("pomodoro", parsed!!.extensionId)
    assertEquals(0L, parsed.updatedAt)
    assertEquals(32, parsed.variables.size)
    assertEquals("true", parsed.variables["active"])
    val truncatedKey = "k".repeat(120)
    assertEquals("v".repeat(120), parsed.variables[truncatedKey])
    assertFalse(parsed.variables.containsKey("non_string"))
    assertFalse(parsed.variables.containsKey("null_val"))

    // Empty / null variables map is allowed so hosts can clear cached variables.
    val cleared = AexDeckProtocol.parseExtensionVarsStateJson(
      """{"extension_id":"pomodoro","variables":{},"updated_at":1765000040}""",
    )
    assertNotNull(cleared)
    assertTrue(cleared!!.variables.isEmpty())
    assertEquals(1765000040L, cleared.updatedAt)
  }
}
