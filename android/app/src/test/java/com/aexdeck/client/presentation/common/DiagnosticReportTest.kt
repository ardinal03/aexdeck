package com.aexdeck.client.presentation.common

import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DeviceIdentity
import com.aexdeck.client.domain.model.DiscoveredHost
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticReportTest {

  @Test
  fun `connected snapshot formats sanitized report without leaking full keys`() {
    val host = DiscoveredHost(
      hostId = "fedcba9876543210fedcba9876543210",
      address = "192.168.1.42",
      tcpPort = 8443,
      source = "mdns",
      name = "Ubuntu ThinkPad",
    )
    val identity = DeviceIdentity(
      deviceId = "0123456789abcdef0123456789abcdef",
      publicKeyBase64 = "SECRET_OR_PUBKEY_SHOULD_NOT_BE_DUMPED",
      deviceName = "Pixel 9",
    )
    val report = DiagnosticReportFormatter.format(
      DiagnosticSnapshot(
        appVersionName = "1.2.0",
        appVersionCode = 3,
        buildType = "release",
        protocolVersion = "aexdeck-1",
        androidRelease = "15",
        androidSdk = 35,
        deviceModel = "Google Pixel 9",
        connectionState = ConnectionState.Connected(
          host = host,
          hostId = host.hostId,
          hostVersion = "1.2.0",
        ),
        isLocalNetworkAvailable = true,
        devMode = false,
        lastPingMs = 7L,
        identity = identity,
      ),
    )

    assertTrue(report.contains("v1.2.0 (3, release)"))
    assertTrue(report.contains("Host: Ubuntu ThinkPad (192.168.1.42:8443, via mdns)"))
    assertTrue(report.contains("Host Version: 1.2.0"))
    assertTrue(report.contains("Last Ping: 7 ms"))
    assertTrue(report.contains("Client ID: 0123456789ab..."))
    assertFalse(report.contains("SECRET_OR_PUBKEY_SHOULD_NOT_BE_DUMPED"))
  }

  @Test
  fun `error snapshot reports error message and dev port mode`() {
    val report = DiagnosticReportFormatter.format(
      DiagnosticSnapshot(
        appVersionName = "1.2.0",
        appVersionCode = 3,
        buildType = "debug",
        androidRelease = "14",
        androidSdk = 34,
        deviceModel = "Pixel",
        connectionState = ConnectionState.Error("Connection refused"),
        isLocalNetworkAvailable = false,
        devMode = true,
      ),
    )

    assertTrue(report.contains("Local Network: unavailable"))
    assertTrue(report.contains("dev (TCP 18443 / UDP 18444)"))
    assertTrue(report.contains("Session: error (Connection refused)"))
  }
}
