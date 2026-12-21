package com.aexdeck.client.data.repository

import android.content.Context
import com.aexdeck.client.data.crypto.Ed25519IdentityManager
import com.aexdeck.client.data.local.MacroTileDao
import com.aexdeck.client.data.local.SavedHostDao
import com.aexdeck.client.data.local.SavedHostEntity
import com.aexdeck.client.data.network.NetworkMonitor
import com.aexdeck.client.data.remote.AexDeckTlsClient
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DiscoveredHost
import com.aexdeck.client.domain.model.MacroResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.bouncycastle.util.encoders.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class RepositoryImplsTest {

  @Rule
  @JvmField
  val tempFolder = TemporaryFolder()

  @Test
  fun connectionRepositoryAutoReconnectTracksManualDisconnectAndConnect() = runTest {
    val tlsClient = mockk<AexDeckTlsClient>(relaxed = true)
    val identityManager = mockk<Ed25519IdentityManager>(relaxed = true)
    val networkMonitor = mockk<NetworkMonitor>(relaxed = true)

    every { tlsClient.state } returns MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    every { networkMonitor.isLocalNetworkAvailable } returns MutableStateFlow(true)
    coEvery { tlsClient.handleHostWake(any()) } returns true

    val repo = ConnectionRepositoryImpl(tlsClient, identityManager, networkMonitor)
    assertFalse(repo.isAutoReconnectAllowed())

    val validHost = DiscoveredHost(hostId = "host-abc", address = "192.168.1.10", tcpPort = 18443, source = "udp")
    repo.connect(validHost)
    assertTrue(repo.isAutoReconnectAllowed())

    repo.markManualDisconnect()
    assertFalse(repo.isAutoReconnectAllowed())

    // Blank hostId wake must be rejected without re-enabling auto-reconnect.
    val blankHost = validHost.copy(hostId = "")
    assertFalse(repo.handleHostWake(blankHost))
    assertFalse(repo.isAutoReconnectAllowed())

    // Rejected host wake must preserve autoReconnectAllowed = false.
    coEvery { tlsClient.handleHostWake(validHost) } returns false
    assertFalse(repo.handleHostWake(validHost))
    assertFalse(repo.isAutoReconnectAllowed())

    // Valid accepted host wake re-enables auto-reconnect.
    coEvery { tlsClient.handleHostWake(validHost) } returns true
    assertTrue(repo.handleHostWake(validHost))
    assertTrue(repo.isAutoReconnectAllowed())
  }

  @Test
  fun appsRepositoryDoesNotPoisonNegativeCacheOnTransientErrors() = runTest {
    val testDispatcher = StandardTestDispatcher(testScheduler)
    val tlsClient = mockk<AexDeckTlsClient>(relaxed = true)
    val context = mockk<Context>(relaxed = true)
    every { context.cacheDir } returns tempFolder.newFolder("cache_transient")

    val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
    val pngB64 = Base64.toBase64String(pngBytes)
    val validOutput = """{"icon_id":"chrome-icon","mime_type":"image/png","data_base64":"$pngB64"}"""

    var attempt = 0
    coEvery { tlsClient.sendMacro("app-icon-chrome-icon", "app_get_icon", any()) } coAnswers {
      attempt += 1
      when (attempt) {
        1 -> MacroResult(success = false, error = "Not connected")
        2 -> MacroResult(success = false, error = "Macro dispatch timed out")
        else -> MacroResult(success = true, output = validOutput)
      }
    }

    val repo = AppsRepositoryImpl(tlsClient, context, testDispatcher)

    assertNull(repo.getAppIcon("chrome-icon"))
    assertNull(repo.getAppIcon("chrome-icon"))
    val fetched = repo.getAppIcon("chrome-icon")
    assertNotNull(fetched)
    assertArrayEquals(pngBytes, fetched)
    coVerify(exactly = 3) { tlsClient.sendMacro("app-icon-chrome-icon", "app_get_icon", any()) }
  }

  @Test
  fun appsRepositoryCachesExplicitIconMissesOnly() = runTest {
    val testDispatcher = StandardTestDispatcher(testScheduler)
    val tlsClient = mockk<AexDeckTlsClient>(relaxed = true)
    val context = mockk<Context>(relaxed = true)
    every { context.cacheDir } returns tempFolder.newFolder("cache_explicit_miss")

    coEvery { tlsClient.sendMacro("app-icon-missing-1", "app_get_icon", any()) } returns
      MacroResult(success = false, error = "Icon not found")
    coEvery { tlsClient.sendMacro("app-icon-bad-svg", "app_get_icon", any()) } returns
      MacroResult(success = false, error = "Failed to rasterize SVG")
    coEvery { tlsClient.sendMacro("app-icon-empty-ok", "app_get_icon", any()) } returns
      MacroResult(success = true, output = "")

    val repo = AppsRepositoryImpl(tlsClient, context, testDispatcher)

    assertNull(repo.getAppIcon("missing-1"))
    assertNull(repo.getAppIcon("missing-1"))
    coVerify(exactly = 1) { tlsClient.sendMacro("app-icon-missing-1", "app_get_icon", any()) }

    assertNull(repo.getAppIcon("bad-svg"))
    assertNull(repo.getAppIcon("bad-svg"))
    coVerify(exactly = 1) { tlsClient.sendMacro("app-icon-bad-svg", "app_get_icon", any()) }

    assertNull(repo.getAppIcon("empty-ok"))
    assertNull(repo.getAppIcon("empty-ok"))
    coVerify(exactly = 1) { tlsClient.sendMacro("app-icon-empty-ok", "app_get_icon", any()) }
  }

  @Test
  fun appsRepositoryPromotesWaiterWhenLeaderIsCancelled() = runTest {
    val testDispatcher = StandardTestDispatcher(testScheduler)
    val tlsClient = mockk<AexDeckTlsClient>(relaxed = true)
    val context = mockk<Context>(relaxed = true)
    every { context.cacheDir } returns tempFolder.newFolder("cache_leader_cancel")

    val pngBytes = byteArrayOf(1, 2, 3, 4, 5)
    val pngB64 = Base64.toBase64String(pngBytes)
    val validOutput = """{"icon_id":"shared-icon","mime_type":"image/png","data_base64":"$pngB64"}"""

    val leaderStarted = CompletableDeferred<Unit>()
    val leaderGate = CompletableDeferred<MacroResult>()
    var callCount = 0

    coEvery { tlsClient.sendMacro("app-icon-shared-icon", "app_get_icon", any()) } coAnswers {
      callCount += 1
      if (callCount == 1) {
        leaderStarted.complete(Unit)
        leaderGate.await()
      } else {
        MacroResult(success = true, output = validOutput)
      }
    }

    val repo = AppsRepositoryImpl(tlsClient, context, testDispatcher)

    val leaderJob = async { repo.getAppIcon("shared-icon") }
    leaderStarted.await()

    val waiterJob = async { repo.getAppIcon("shared-icon") }
    testScheduler.runCurrent()

    // Cancel leader while waiter is awaiting the shared in-flight deferred.
    leaderJob.cancel()
    advanceUntilIdle()

    val waiterResult = waiterJob.await()
    assertNotNull(waiterResult)
    assertArrayEquals(pngBytes, waiterResult)
    coVerify(exactly = 2) { tlsClient.sendMacro("app-icon-shared-icon", "app_get_icon", any()) }
  }

  @Test
  fun savedHostRepositoryUnpinsHostKeyOnlyWhenLastEndpointForHostIsRemoved() = runTest {
    val testDispatcher = StandardTestDispatcher(testScheduler)
    val dao = mockk<SavedHostDao>(relaxed = true)
    val identityManager = mockk<Ed25519IdentityManager>(relaxed = true)
    val repo = SavedHostRepositoryImpl(dao, identityManager, testDispatcher)

    val entity1 = SavedHostEntity(
      hostKey = "192.168.1.10:8443",
      hostId = "host-xyz",
      name = "Ubuntu",
      address = "192.168.1.10",
      tcpPort = 8443,
      source = "udp",
      lastConnectedAtMs = 100L,
    )

    // Another endpoint still references host-xyz -> must NOT unpin yet.
    coEvery { dao.getByKey("192.168.1.10:8443") } returns entity1
    coEvery { dao.countByHostId("host-xyz") } returns 1
    repo.removeSavedHost("192.168.1.10", 8443)
    coVerify(exactly = 1) { dao.deleteByKey("192.168.1.10:8443") }
    verify(exactly = 0) { identityManager.unpinHostPublicKey(any()) }

    // Last endpoint referencing host-xyz removed -> MUST unpin host public key.
    coEvery { dao.countByHostId("host-xyz") } returns 0
    repo.removeSavedHost("192.168.1.10", 8443)
    verify(exactly = 1) { identityManager.unpinHostPublicKey("host-xyz") }
  }

  @Test
  fun appsRepositoryRejectsOversizedIcons() = runTest {
    val testDispatcher = StandardTestDispatcher(testScheduler)
    val tlsClient = mockk<AexDeckTlsClient>(relaxed = true)
    val context = mockk<Context>(relaxed = true)
    val cacheDir = tempFolder.newFolder("cache_oversized")
    every { context.cacheDir } returns cacheDir

    val hugeBytes = ByteArray(129 * 1024) { 0x42 }
    val hugeB64 = Base64.toBase64String(hugeBytes)
    val output = """{"icon_id":"huge-icon","mime_type":"image/png","data_base64":"$hugeB64"}"""
    coEvery { tlsClient.sendMacro("app-icon-huge-icon", "app_get_icon", any()) } returns
      MacroResult(success = true, output = output)

    val repo = AppsRepositoryImpl(tlsClient, context, testDispatcher)
    assertNull(repo.getAppIcon("huge-icon"))
    assertNull(repo.getCachedAppIconSync("huge-icon"))
  }

  @Test
  fun mediaRepositoryRejectsOversizedArtworkAndEnforcesTotalByteBudget() = runTest {
    val tlsClient = mockk<AexDeckTlsClient>(relaxed = true)
    val repo = MediaRepositoryImpl(tlsClient)

    // Entry > 1 MiB must be rejected.
    val oversized = ByteArray(1024 * 1024 + 1) { 0x11 }
    val oversizedJson = """{"artwork_id":"too-big","mime_type":"image/jpeg","data_base64":"${Base64.toBase64String(oversized)}"}"""
    coEvery { tlsClient.sendMacro("media-get-artwork", "media_get_artwork", any()) } returns
      MacroResult(success = true, output = oversizedJson)
    assertNull(repo.getArtwork("too-big"))

    // 9 entries of 1 MiB each exceed the 8 MiB total budget -> oldest entry ("art-0") must be evicted.
    val oneMib = ByteArray(1024 * 1024) { 0x22 }
    val oneMibB64 = Base64.toBase64String(oneMib)
    for (i in 0..8) {
      val id = "art-$i"
      coEvery { tlsClient.sendMacro("media-get-artwork", "media_get_artwork", any()) } returns
        MacroResult(success = true, output = """{"artwork_id":"$id","mime_type":"image/jpeg","data_base64":"$oneMibB64"}""")
      assertNotNull(repo.getArtwork(id))
    }

    // Requesting art-0 again must trigger a new RPC because it was evicted by the 8 MiB cap.
    coEvery { tlsClient.sendMacro("media-get-artwork", "media_get_artwork", any()) } returns
      MacroResult(success = true, output = """{"artwork_id":"art-0","mime_type":"image/jpeg","data_base64":"$oneMibB64"}""")
    assertNotNull(repo.getArtwork("art-0"))
    coVerify(exactly = 11) { tlsClient.sendMacro("media-get-artwork", "media_get_artwork", any()) }
  }

  @Test
  fun savedHostRepositoryDeduplicatesEndpointsByHostId() = runTest {
    val dao = mockk<SavedHostDao>(relaxed = true)
    val identityManager = mockk<Ed25519IdentityManager>(relaxed = true)
    val repo = SavedHostRepositoryImpl(dao, identityManager, StandardTestDispatcher(testScheduler))

    val host = DiscoveredHost(
      hostId = "host-123",
      address = "10.0.0.55",
      tcpPort = 8443,
      source = "mdns",
      name = "Ubuntu",
    )
    repo.saveConnectedHost(host, "host-123")

    coVerify(exactly = 1) {
      dao.upsertAndDeduplicate(match { it.hostKey == "10.0.0.55:8443" && it.hostId == "host-123" })
    }
  }

  @Test
  fun macroRepositoryFetchesCachesAndBoundsExtensionIcons() = runTest {
    val tlsClient = mockk<AexDeckTlsClient>(relaxed = true)
    val macroDao = mockk<MacroTileDao>(relaxed = true)
    val repo = MacroRepositoryImpl(tlsClient, macroDao, StandardTestDispatcher(testScheduler))

    val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D)
    val validOut = """{"icon_id":"ext-abc123","mime_type":"image/png","data_base64":"${Base64.toBase64String(pngBytes)}"}"""
    coEvery { tlsClient.sendMacro("ext-icon-ext-abc123", "ext_get_icon", any()) } returns
      MacroResult(success = true, output = validOut)

    // First fetch calls ext_get_icon; second returns cached bytes without a second RPC.
    val first = repo.getExtensionIcon("ext-abc123")
    val second = repo.getExtensionIcon("ext-abc123")
    assertNotNull(first)
    assertArrayEquals(pngBytes, first)
    assertArrayEquals(pngBytes, second)
    assertArrayEquals(pngBytes, repo.getCachedExtensionIconSync("ext-abc123"))
    coVerify(exactly = 1) { tlsClient.sendMacro("ext-icon-ext-abc123", "ext_get_icon", any()) }

    // Oversized (> 128 KiB) extension icon is rejected.
    val huge = ByteArray(129 * 1024) { 0x33 }
    val hugeOut = """{"icon_id":"ext-huge","mime_type":"image/png","data_base64":"${Base64.toBase64String(huge)}"}"""
    coEvery { tlsClient.sendMacro("ext-icon-ext-huge", "ext_get_icon", any()) } returns
      MacroResult(success = true, output = hugeOut)
    assertNull(repo.getExtensionIcon("ext-huge"))
    assertNull(repo.getCachedExtensionIconSync("ext-huge"))

    // Invalid icon ID with path traversal is rejected without RPC.
    assertNull(repo.getExtensionIcon("../evil"))

    // Clearing cache on disconnect removes cached extension icons.
    repo.clearExtensionIconCache()
    assertNull(repo.getCachedExtensionIconSync("ext-abc123"))
  }

  @Test
  fun macroRepositorySanitizesAndValidatesPinnedExtensionTiles() = runTest {
    val tlsClient = mockk<AexDeckTlsClient>(relaxed = true)
    val macroDao = mockk<MacroTileDao>(relaxed = true)
    coEvery { macroDao.maxPosition() } returns 3
    val repo = MacroRepositoryImpl(tlsClient, macroDao, StandardTestDispatcher(testScheduler))

    val action = com.aexdeck.client.domain.model.HostExtensionTileAction(
      action = "pomodoro_toggle",
      label = "Focus\u202ETimer\u0000",
      description = "Start\nfocus",
      icon = "timer",
    )
    val pinned = repo.pinExtensionTile(
      extensionId = "pomodoro-sample",
      action = action,
      title = "Deep\u0007Work\u202E",
      paramsJson = """{"minutes":25}""",
      iconId = "ext-abc123",
    )
    assertEquals("DeepWork", pinned.title)
    assertEquals("Start focus", pinned.subtitle)
    assertEquals("ext-abc123", pinned.iconId)

    var threw = false
    try {
      repo.pinExtensionTile(extensionId = "   ", action = action)
    } catch (_: IllegalArgumentException) {
      threw = true
    }
    assertTrue("Blank extensionId must throw IllegalArgumentException", threw)
  }
}
