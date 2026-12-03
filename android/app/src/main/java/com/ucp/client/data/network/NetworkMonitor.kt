package com.ucp.client.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber

@Singleton
class NetworkMonitor @Inject constructor(
  @ApplicationContext context: Context,
) {
  private val connectivityManager =
    context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

  private val localNetworks = ConcurrentHashMap.newKeySet<Network>()

  private val _isLocalNetworkAvailable = MutableStateFlow(checkCurrentLocalNetwork())
  val isLocalNetworkAvailable: StateFlow<Boolean> = _isLocalNetworkAvailable.asStateFlow()

  private val callback = object : ConnectivityManager.NetworkCallback() {
    override fun onAvailable(network: Network) {
      onLocalNetworkAvailable(network)
    }

    override fun onLost(network: Network) {
      onLocalNetworkLost(network)
    }

    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
      onLocalNetworkCapabilitiesChanged(network, networkCapabilities)
    }
  }

  init {
    runCatching {
      val request = NetworkRequest.Builder()
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
        .build()
      connectivityManager.registerNetworkCallback(request, callback)
    }.onFailure { err ->
      Timber.w(err, "Failed to register NetworkCallback")
    }
  }

  internal fun onLocalNetworkAvailable(network: Network) {
    localNetworks.add(network)
    publishAvailability(localNetworks.isNotEmpty())
  }

  internal fun onLocalNetworkLost(network: Network) {
    localNetworks.remove(network)
    publishAvailability(localNetworks.isNotEmpty())
  }

  internal fun onLocalNetworkCapabilitiesChanged(
    network: Network,
    networkCapabilities: NetworkCapabilities,
  ) {
    val isLocal = networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
      networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    if (isLocal) {
      localNetworks.add(network)
    } else {
      localNetworks.remove(network)
    }
    publishAvailability(localNetworks.isNotEmpty())
  }

  private fun publishAvailability(available: Boolean) {
    if (_isLocalNetworkAvailable.value != available) {
      Timber.d("Local Wi-Fi/LAN availability changed: %s", available)
      _isLocalNetworkAvailable.value = available
    }
  }

  private fun checkCurrentLocalNetwork(): Boolean {
    return runCatching {
      val active = connectivityManager.activeNetwork ?: return false
      val caps = connectivityManager.getNetworkCapabilities(active) ?: return false
      caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }.getOrDefault(true)
  }
}
