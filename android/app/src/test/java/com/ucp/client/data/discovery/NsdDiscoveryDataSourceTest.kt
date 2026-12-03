package com.ucp.client.data.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import io.mockk.every
import io.mockk.mockk
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

@Suppress("DEPRECATION")
class NsdDiscoveryDataSourceTest {

  private fun mockServiceInfo(
    name: String,
    ip: String,
    port: Int,
    hostId: String,
  ): NsdServiceInfo {
    val inetAddr = mockk<InetAddress>()
    every { inetAddr.hostAddress } returns ip
    val info = mockk<NsdServiceInfo>(relaxed = true)
    every { info.serviceType } returns "_ubuntu-control._tcp."
    every { info.serviceName } returns name
    every { info.host } returns inetAddr
    every { info.port } returns port
    every { info.attributes } returns mapOf("host_id" to hostId.toByteArray(Charsets.UTF_8))
    return info
  }

  @Test
  fun sequentializesConcurrentResolveServiceCallsAndContinuesAfterFailure() = runBlocking {
    val context = mockk<Context>(relaxed = true)
    val nsdManager = mockk<NsdManager>(relaxed = true)
    every { context.getSystemService(Context.NSD_SERVICE) } returns nsdManager
    every { context.applicationContext } returns context
    every { context.getSystemService(Context.WIFI_SERVICE) } returns null

    val service1 = mockServiceInfo("Ubuntu-1", "192.168.1.11", 18443, "host-1")
    val service2 = mockServiceInfo("Ubuntu-2", "192.168.1.12", 18443, "host-2")
    val service3 = mockServiceInfo("Ubuntu-3", "192.168.1.13", 18443, "host-3")

    val inFlightCount = AtomicInteger(0)
    val maxConcurrentResolves = AtomicInteger(0)
    val resolveOrder = mutableListOf<String>()
    val pendingCallbacks = ArrayDeque<Pair<NsdServiceInfo, NsdManager.ResolveListener>>()

    every {
      nsdManager.resolveService(
        any<NsdServiceInfo>(),
        any<NsdManager.ResolveListener>(),
      )
    } answers {
      val info = firstArg<NsdServiceInfo>()
      val listener = secondArg<NsdManager.ResolveListener>()
      val concurrent = inFlightCount.incrementAndGet()
      maxConcurrentResolves.accumulateAndGet(concurrent, ::maxOf)
      resolveOrder += info.serviceName
      pendingCallbacks.addLast(info to listener)
    }

    every {
      nsdManager.discoverServices(
        any<String>(),
        any<Int>(),
        any<NsdManager.DiscoveryListener>(),
      )
    } answers {
      val discoveryListener = thirdArg<NsdManager.DiscoveryListener>()
      // Fire 3 discoveries back-to-back before any resolve completes.
      discoveryListener.onServiceFound(service1)
      discoveryListener.onServiceFound(service2)
      discoveryListener.onServiceFound(service3)

      // Only the first service should be resolving right now.
      assertEquals(listOf("Ubuntu-1"), resolveOrder)

      // Fail service1 -> queue must advance to service2.
      val (info1, listener1) = pendingCallbacks.removeFirst()
      inFlightCount.decrementAndGet()
      listener1.onResolveFailed(info1, NsdManager.FAILURE_INTERNAL_ERROR)
      assertEquals(listOf("Ubuntu-1", "Ubuntu-2"), resolveOrder)

      // Resolve service2 -> queue must advance to service3.
      val (info2, listener2) = pendingCallbacks.removeFirst()
      inFlightCount.decrementAndGet()
      listener2.onServiceResolved(info2)
      assertEquals(listOf("Ubuntu-1", "Ubuntu-2", "Ubuntu-3"), resolveOrder)

      // Resolve service3 -> queue completes.
      val (info3, listener3) = pendingCallbacks.removeFirst()
      inFlightCount.decrementAndGet()
      listener3.onServiceResolved(info3)
    }

    val dataSource = NsdDiscoveryDataSource(context)
    val hosts = dataSource.discover(timeoutMs = 50L)

    assertEquals(1, maxConcurrentResolves.get())
    assertEquals(listOf("Ubuntu-1", "Ubuntu-2", "Ubuntu-3"), resolveOrder)
    assertEquals(setOf("host-2", "host-3"), hosts.map { it.hostId }.toSet())
  }
}
