package com.ucp.client.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import io.mockk.every
import io.mockk.mockk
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
}
