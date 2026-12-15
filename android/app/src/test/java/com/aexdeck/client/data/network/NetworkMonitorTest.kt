package com.aexdeck.client.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import io.mockk.every
import io.mockk.mockk
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkMonitorTest {

  @Test
  fun tracksMultipleLocalNetworksIndependentlyOfActiveNetwork() {
    val context = mockk<Context>(relaxed = true)
    val connectivityManager = mockk<ConnectivityManager>(relaxed = true)
    every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns connectivityManager
    // Simulate cellular/no active Wi-Fi at startup.
    every { connectivityManager.activeNetwork } returns null

    val monitor = NetworkMonitor(context)
    assertFalse(monitor.isLocalNetworkAvailable.value)

    val wifiNetwork = mockk<Network>()
    val ethNetwork = mockk<Network>()

    // Wi-Fi becomes available even while activeNetwork remains null/cellular.
    monitor.onLocalNetworkAvailable(wifiNetwork)
    assertTrue(monitor.isLocalNetworkAvailable.value)

    // Ethernet also becomes available.
    monitor.onLocalNetworkAvailable(ethNetwork)
    assertTrue(monitor.isLocalNetworkAvailable.value)

    // Losing Wi-Fi must keep local network available while Ethernet remains connected.
    monitor.onLocalNetworkLost(wifiNetwork)
    assertTrue(monitor.isLocalNetworkAvailable.value)

    // Losing the last matching local network flips availability to false.
    monitor.onLocalNetworkLost(ethNetwork)
    assertFalse(monitor.isLocalNetworkAvailable.value)

    // Capability change re-adding Wi-Fi flips availability back to true.
    val wifiCaps = mockk<NetworkCapabilities>()
    every { wifiCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returns true
    every { wifiCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) } returns false
    monitor.onLocalNetworkCapabilitiesChanged(wifiNetwork, wifiCaps)
    assertTrue(monitor.isLocalNetworkAvailable.value)
  }

  @Test
  fun networkEpochIncrementsOnNetworkHandoffAndActiveLocalNetworkPrefersWifi() {
    val context = mockk<Context>(relaxed = true)
    val connectivityManager = mockk<ConnectivityManager>(relaxed = true)
    every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns connectivityManager
    every { connectivityManager.activeNetwork } returns null

    val monitor = NetworkMonitor(context)
    val initialEpoch = monitor.networkEpoch.value

    val wifiA = mockk<Network>()
    val wifiB = mockk<Network>()
    val eth = mockk<Network>()

    val wifiCaps = mockk<NetworkCapabilities>()
    every { wifiCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returns true
    every { wifiCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) } returns false

    val ethCaps = mockk<NetworkCapabilities>()
    every { ethCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returns false
    every { ethCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) } returns true

    monitor.onLocalNetworkCapabilitiesChanged(eth, ethCaps)
    assertTrue(monitor.networkEpoch.value > initialEpoch)
    val afterEthEpoch = monitor.networkEpoch.value

    monitor.onLocalNetworkCapabilitiesChanged(wifiA, wifiCaps)
    assertTrue(monitor.networkEpoch.value > afterEthEpoch)
    assertTrue(monitor.getActiveLocalNetwork() === wifiA)

    // Direct Wi-Fi A -> Wi-Fi B handoff bumps epoch even though availability stays true.
    val beforeHandoffEpoch = monitor.networkEpoch.value
    monitor.onLocalNetworkCapabilitiesChanged(wifiB, wifiCaps)
    assertTrue(monitor.networkEpoch.value > beforeHandoffEpoch)
    assertTrue(monitor.getActiveLocalNetwork() === wifiB)
    assertTrue(monitor.isLocalNetworkAvailable.value)

    // Subsequent onLost(wifiA) after wifiB is already active must NOT bump epoch again.
    val epochAfterWifiB = monitor.networkEpoch.value
    monitor.onLocalNetworkLost(wifiA)
    assertTrue(monitor.networkEpoch.value == epochAfterWifiB)
    assertTrue(monitor.getActiveLocalNetwork() === wifiB)
  }

  @Test
  fun repeatedCapabilitiesUpdatesWithFreshActiveNetworkWrapperDoNotBumpEpoch() {
    val handle = 596111183885L
    val registeredWifi = mockNetworkWithHandle(handle)
    val context = mockk<Context>(relaxed = true)
    val connectivityManager = mockk<ConnectivityManager>(relaxed = true)
    every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns connectivityManager
    every { connectivityManager.activeNetwork } answers { mockNetworkWithHandle(handle) }

    val monitor = NetworkMonitor(context)
    val initialEpoch = monitor.networkEpoch.value

    monitor.onLocalNetworkAvailable(registeredWifi)
    val epochAfterAvailable = monitor.networkEpoch.value
    assertTrue(epochAfterAvailable > initialEpoch)

    // Initial IP hydration for the same network must not bump epoch.
    monitor.onLocalNetworkLinkPropertiesChanged(registeredWifi, mockLinkProperties("192.168.1.2"))
    assertEquals(epochAfterAvailable, monitor.networkEpoch.value)

    val wifiCaps = mockk<NetworkCapabilities>()
    every { wifiCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returns true
    every { wifiCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) } returns false

    // Repeated RSSI/bandwidth updates with fresh Binder Network wrappers must not bump epoch.
    repeat(5) {
      monitor.onLocalNetworkCapabilitiesChanged(registeredWifi, wifiCaps)
      assertEquals(epochAfterAvailable, monitor.networkEpoch.value)
    }
  }

  @Test
  fun dhcpIpChangeOnSameNetworkHandleBumpsEpoch() {
    val handle = 596111183885L
    val wifi = mockNetworkWithHandle(handle)
    val context = mockk<Context>(relaxed = true)
    val connectivityManager = mockk<ConnectivityManager>(relaxed = true)
    every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns connectivityManager
    every { connectivityManager.activeNetwork } answers { mockNetworkWithHandle(handle) }

    val monitor = NetworkMonitor(context)
    monitor.onLocalNetworkAvailable(wifi)
    val epochAfterAvailable = monitor.networkEpoch.value

    // Initial IP hydration does not bump epoch.
    monitor.onLocalNetworkLinkPropertiesChanged(wifi, mockLinkProperties("192.168.1.2"))
    assertEquals(epochAfterAvailable, monitor.networkEpoch.value)

    // Real DHCP IP change on the same network handle bumps epoch once.
    monitor.onLocalNetworkLinkPropertiesChanged(wifi, mockLinkProperties("192.168.1.50"))
    val epochAfterDhcpChange = monitor.networkEpoch.value
    assertEquals(epochAfterAvailable + 1L, epochAfterDhcpChange)

    // Re-emitting the same IP does not bump epoch again.
    monitor.onLocalNetworkLinkPropertiesChanged(wifi, mockLinkProperties("192.168.1.50"))
    assertEquals(epochAfterDhcpChange, monitor.networkEpoch.value)
  }

  private fun mockNetworkWithHandle(handle: Long): Network {
    val net = mockk<Network>()
    every { net.networkHandle } returns handle
    every { net.hashCode() } returns handle.hashCode()
    every { net.equals(any()) } answers {
      val other = firstArg<Any?>()
      other is Network && runCatching { other.networkHandle }.getOrNull() == handle
    }
    return net
  }

  private fun mockLinkProperties(ipv4: String): LinkProperties {
    val linkAddr = mockk<LinkAddress>()
    every { linkAddr.address } returns InetAddress.getByName(ipv4)
    val lp = mockk<LinkProperties>()
    every { lp.linkAddresses } returns listOf(linkAddr)
    return lp
  }
}
