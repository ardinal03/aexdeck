package com.ucp.client.data.repository

import android.content.Context
import com.ucp.client.data.crypto.Ed25519IdentityManager
import com.ucp.client.data.network.NetworkMonitor
import com.ucp.client.data.remote.UcpTlsClient
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.model.MacroResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.bouncycastle.util.encoders.Base64
import org.junit.Assert.assertArrayEquals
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
    val tlsClient = mockk<UcpTlsClient>(relaxed = true)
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

    // Valid host wake re-enables auto-reconnect.
    assertTrue(repo.handleHostWake(validHost))
    assertTrue(repo.isAutoReconnectAllowed())
  }

  @Test
  fun appsRepositoryDoesNotPoisonNegativeCacheOnTransientErrors() = runTest {
    val testDispatcher = StandardTestDispatcher(testScheduler)
    val tlsClient = mockk<UcpTlsClient>(relaxed = true)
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
    val tlsClient = mockk<UcpTlsClient>(relaxed = true)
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
    val tlsClient = mockk<UcpTlsClient>(relaxed = true)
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
}
