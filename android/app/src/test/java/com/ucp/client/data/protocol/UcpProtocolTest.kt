package com.ucp.client.data.protocol

import com.ucp.client.data.crypto.Ed25519Crypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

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
    val expectedCanonical = "aexdeck-1\n$deviceId\nHuawei P40\n$pubB64\n1700000000"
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

    val env = UcpProtocol.decodeEnvelope(decoded)
    assertEquals(UcpProtocol.TYPE_MACRO_CMD, env.type)
    val req = UcpProtocol.decodePayload<UcpProtocol.MacroCommandRequestDto>(env.payload)
    assertNotNull(req)
    assertEquals("macro-1", req!!.macroId)
    assertEquals("lock_screen", req.action)
  }

  @Test
  fun volumeSetAndVolumeStateSerializationRoundTrip() {
    val frame = UcpProtocol.buildVolumeSetCommand("vol-1", 125)
    val env = UcpProtocol.decodeEnvelope(frame)
    assertEquals(UcpProtocol.TYPE_MACRO_CMD, env.type)
    val req = UcpProtocol.decodePayload<UcpProtocol.MacroCommandRequestDto>(env.payload)
    assertEquals("volume_set", req?.action)
    val params = UcpProtocol.decodePayload<UcpProtocol.VolumeSetParamsDto>(req?.params)
    assertEquals(100, params?.volume)

    val parsed = UcpProtocol.parseVolumeStateJson(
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
    assertNull(UcpProtocol.parseVolumeStateJson(mediaJson))

    val media = UcpProtocol.parseMediaStateJson(mediaJson)
    assertNotNull(media)
    assertTrue(media!!.hasActivePlayer)
    assertEquals("Spotify", media.playerName)
    assertEquals("Midnight City", media.title)
    assertEquals(1, media.players.size)

    // Volume JSON must never collide with media parser
    val volJson = """{"volume":50,"muted":false,"available":true}"""
    assertNull(UcpProtocol.parseMediaStateJson(volJson))

    // Artwork payload round-trip
    val art = UcpProtocol.parseMediaArtworkJson(
      """{"artwork_id":"abcd1234","mime_type":"image/jpeg","data_base64":"AQID"}""",
    )
    assertNotNull(art)
    assertEquals("abcd1234", art!!.artworkId)
    assertEquals("image/jpeg", art.mimeType)
    assertEquals("AQID", art.dataBase64)

    // Artwork and app icon parsers must be mutually exclusive (BUG-03)
    val iconJson = """{"icon_id":"4f8a9c12e3b07d55","mime_type":"image/png","data_base64":"iVBORw0K"}"""
    assertNull(UcpProtocol.parseMediaArtworkJson(iconJson))
    assertNull(UcpProtocol.parseAppIconJson("""{"artwork_id":"abcd1234","mime_type":"image/jpeg","data_base64":"AQID"}"""))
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
      "aexdeck-1\nconnect_req\n$hostId\n$targetDeviceId\n18443\n1700000000",
      String(signPayload, Charsets.UTF_8),
    )

    val sigB64 = Ed25519Crypto.encodeBase64(Ed25519Crypto.sign(hostSeed, signPayload))
    val wireJson = """
      {
        "type": "connect_req",
        "protocol_version": "aexdeck-1",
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
    assertEquals("aexdeck-1", parsed!!.protocolVersion)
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

    // Host IP binding in connect_req canonical payload and JSON deserialization (BUG-07)
    val hostIp = "192.168.1.42"
    val ipBoundPayload = UcpProtocol.connectRequestSigningPayload(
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
        "host_name": "Ubuntu Control Panel",
        "target_device_id": "$targetDeviceId",
        "tcp_port": 18443,
        "timestamp": $ts,
        "host_ip": "$hostIp",
        "signature": "$ipBoundSigB64"
      }
    """.trimIndent().toByteArray(Charsets.UTF_8)

    val parsedWithIp = UcpProtocol.parseConnectRequest(ipBoundWireJson)
    assertNotNull(parsedWithIp)
    assertEquals(hostIp, parsedWithIp!!.hostIp)
    assertTrue(
      Ed25519Crypto.verify(
        hostPub,
        UcpProtocol.connectRequestSigningPayload(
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

    assertNull(UcpProtocol.parseVolumeStateJson(displayJson))
    assertNull(UcpProtocol.parseMediaStateJson(displayJson))

    val parsed = UcpProtocol.parseDisplayStateJson(displayJson)
    assertNotNull(parsed)
    assertTrue(parsed!!.available)
    assertEquals(2, parsed.displays.size)
    assertEquals(100, parsed.displays[0].brightness)
    assertEquals(0, parsed.displays[1].brightness)
    assertEquals("ddcutil_missing", parsed.displays[1].unavailableReason)
    assertTrue(parsed.nightLight.supported)
    assertTrue(parsed.nightLight.enabled)
    assertEquals(2700, parsed.nightLight.temperature)
    assertNull(UcpProtocol.parseBatteryStateJson(displayJson))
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

    assertNull(UcpProtocol.parseVolumeStateJson(batteryJson))
    assertNull(UcpProtocol.parseMediaStateJson(batteryJson))
    assertNull(UcpProtocol.parseDisplayStateJson(batteryJson))

    val parsed = UcpProtocol.parseBatteryStateJson(batteryJson)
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

    assertNull(UcpProtocol.parseVolumeStateJson(catalogJson))
    assertNull(UcpProtocol.parseBatteryStateJson(catalogJson))

    val catalog = UcpProtocol.parseAppsCatalogJson(catalogJson)
    assertNotNull(catalog)
    assertTrue(catalog!!.available)
    assertEquals(2, catalog.apps.size)
    assertEquals("google-chrome.desktop", catalog.apps[0].desktopId)
    assertTrue(catalog.apps[0].isFavorite)
    assertEquals("4f8a9c12e3b07d55", catalog.apps[0].iconId)
    assertEquals("dev", catalog.apps[1].category)

    val iconJson = """{"icon_id":"4f8a9c12e3b07d55","mime_type":"image/png","data_base64":"iVBORw0K"}"""
    val icon = UcpProtocol.parseAppIconJson(iconJson)
    assertNotNull(icon)
    assertEquals("image/png", icon!!.mimeType)
    assertEquals("iVBORw0K", icon.dataBase64)

    val launchJson = """{"desktop_id":"google-chrome.desktop","name":"Google Chrome","launched":true}"""
    val launch = UcpProtocol.parseAppLaunchResultJson(launchJson)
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

    assertNull(UcpProtocol.parseVolumeStateJson(audioJson))
    assertNull(UcpProtocol.parseMediaStateJson(audioJson))
    assertNull(UcpProtocol.parseDisplayStateJson(audioJson))
    assertNull(UcpProtocol.parseBatteryStateJson(audioJson))

    val parsed = UcpProtocol.parseAudioStateJson(audioJson)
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

    assertNull(UcpProtocol.parseVolumeStateJson(powerJson))
    assertNull(UcpProtocol.parseMediaStateJson(powerJson))
    assertNull(UcpProtocol.parseDisplayStateJson(powerJson))
    assertNull(UcpProtocol.parseBatteryStateJson(powerJson))
    assertNull(UcpProtocol.parseAudioStateJson(powerJson))

    val parsed = UcpProtocol.parsePowerStateJson(powerJson)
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
    assertTrue(UcpProtocol.isValidChallengeHex("0123456789abcdef".repeat(4)))
    assertTrue(UcpProtocol.isValidChallengeHex("0123456789ABCDEF".repeat(4)))
    assertFalse(UcpProtocol.isValidChallengeHex(""))
    assertFalse(UcpProtocol.isValidChallengeHex("deadbeef"))
    assertFalse(UcpProtocol.isValidChallengeHex("a".repeat(63)))
    assertFalse(UcpProtocol.isValidChallengeHex("a".repeat(65)))
    assertFalse(UcpProtocol.isValidChallengeHex("z".repeat(64)))
    assertFalse(UcpProtocol.isValidChallengeHex("aexdeck-1\n" + "a".repeat(54)))
  }

  @Test
  fun mediaStateSanitizesArtworkUrlToStrictHttpsOnly() {
    assertEquals(
      "https://i.scdn.co/image/ab67616d0000b273",
      UcpProtocol.sanitizeArtworkUrl("  https://i.scdn.co/image/ab67616d0000b273  "),
    )
    assertEquals(
      "HTTPS://cdn.example.com/cover.jpg?size=large",
      UcpProtocol.sanitizeArtworkUrl("HTTPS://cdn.example.com/cover.jpg?size=large"),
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
      "https://example.com/" + "a".repeat(UcpProtocol.MAX_ARTWORK_URL_LENGTH),
    )
    for (url in rejected) {
      assertEquals("Expected '$url' to be rejected", "", UcpProtocol.sanitizeArtworkUrl(url))
    }

    val maliciousMediaJson = """
      {
        "available": true,
        "has_active_player": true,
        "title": "Track",
        "artwork_id": "art-1",
        "artwork_url": "file:///data/data/com.ucp.client/shared_prefs/ucp_identity_ks_v1.xml"
      }
    """.trimIndent()
    val parsed = UcpProtocol.parseMediaStateJson(maliciousMediaJson)
    assertNotNull(parsed)
    assertEquals("", parsed!!.artworkUrl)
  }
}
