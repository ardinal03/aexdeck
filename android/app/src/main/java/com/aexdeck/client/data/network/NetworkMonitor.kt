package com.aexdeck.client.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import timber.log.Timber

@Singleton
class NetworkMonitor @Inject constructor(
  @ApplicationContext context: Context,
) {
  private val connectivityManager =
    context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

  private val stateLock = Any()
  private val localNetworks = ConcurrentHashMap.newKeySet<Network>()
  private val localNetworkRanks = ConcurrentHashMap<Network, Int>()
  private val localNetworkSeq = ConcurrentHashMap<Network, Long>()
  private val localNetworkIps = ConcurrentHashMap<Network, String>()
  private val seqGenerator = AtomicLong(0L)
  private var lastEffectiveNetworkKey: String = ""
  private var lastEffectiveIpSignature: String = ""

  private val _isLocalNetworkAvailable = MutableStateFlow(checkCurrentLocalNetwork())
  val isLocalNetworkAvailable: StateFlow<Boolean> = _isLocalNetworkAvailable.asStateFlow()

  private val _networkEpoch = MutableStateFlow(0L)
  val networkEpoch: StateFlow<Long> = _networkEpoch.asStateFlow()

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

    override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
      onLocalNetworkLinkPropertiesChanged(network, linkProperties)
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

  fun getActiveLocalNetwork(): Network? {
    val active = runCatching { connectivityManager.activeNetwork }.getOrNull()
    if (active != null && localNetworks.contains(active)) {
      return active
    }
    return localNetworks.maxWithOrNull(
      compareBy<Network>({ localNetworkRanks[it] ?: 0 }, { localNetworkSeq[it] ?: 0L }),
    )
  }

  internal fun onLocalNetworkAvailable(network: Network) {
    synchronized(stateLock) {
      if (localNetworks.add(network)) {
        localNetworkSeq[network] = seqGenerator.incrementAndGet()
      }
      reconcileEffectiveNetworkLocked()
    }
  }

  internal fun onLocalNetworkLost(network: Network) {
    synchronized(stateLock) {
      localNetworks.remove(network)
      localNetworkRanks.remove(network)
      localNetworkSeq.remove(network)
      localNetworkIps.remove(network)
      reconcileEffectiveNetworkLocked()
    }
  }

  internal fun onLocalNetworkCapabilitiesChanged(
    network: Network,
    networkCapabilities: NetworkCapabilities,
  ) {
    val hasWifi = networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    val hasEth = networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    val isLocal = hasWifi || hasEth
    synchronized(stateLock) {
      if (isLocal) {
        localNetworkRanks[network] = if (hasWifi) 2 else 1
        if (localNetworks.add(network)) {
          localNetworkSeq[network] = seqGenerator.incrementAndGet()
        }
      } else {
        localNetworks.remove(network)
        localNetworkRanks.remove(network)
        localNetworkSeq.remove(network)
        localNetworkIps.remove(network)
      }
      reconcileEffectiveNetworkLocked()
    }
  }

  internal fun onLocalNetworkLinkPropertiesChanged(
    network: Network,
    linkProperties: LinkProperties,
  ) {
    val ipv4Signature = linkProperties.linkAddresses
      .mapNotNull { it.address as? Inet4Address }
      .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
      .mapNotNull { it.hostAddress }
      .sorted()
      .joinToString(",")
    synchronized(stateLock) {
      if (!localNetworks.contains(network)) return
      localNetworkIps[network] = ipv4Signature
      reconcileEffectiveNetworkLocked()
    }
  }

  private fun networkIdentityKey(network: Network): String {
    val handle = runCatching { network.networkHandle }.getOrDefault(0L)
    if (handle != 0L) {
      return "h:$handle"
    }
    return "id:${network.hashCode()}"
  }

  private fun reconcileEffectiveNetworkLocked() {
    val available = localNetworks.isNotEmpty()
    publishAvailability(available)

    val effective = getActiveLocalNetwork()
    if (effective == null) {
      lastEffectiveNetworkKey = ""
      lastEffectiveIpSignature = ""
      return
    }
    val nextNetworkKey = networkIdentityKey(effective)
    val nextIpSig = localNetworkIps[effective].orEmpty()
    val networkSwitched = nextNetworkKey != lastEffectiveNetworkKey
    val ipChanged = !networkSwitched &&
      nextIpSig.isNotEmpty() &&
      lastEffectiveIpSignature.isNotEmpty() &&
      nextIpSig != lastEffectiveIpSignature

    if (networkSwitched) {
      val prev = "$lastEffectiveNetworkKey|$lastEffectiveIpSignature"
      lastEffectiveNetworkKey = nextNetworkKey
      lastEffectiveIpSignature = nextIpSig
      Timber.d("Effective local network changed (%s -> %s|%s)", prev, nextNetworkKey, nextIpSig)
      _networkEpoch.update { it + 1L }
    } else if (ipChanged) {
      val prevIp = lastEffectiveIpSignature
      lastEffectiveIpSignature = nextIpSig
      Timber.d("Effective local network IP changed (%s: %s -> %s)", nextNetworkKey, prevIp, nextIpSig)
      _networkEpoch.update { it + 1L }
    } else if (nextIpSig.isNotEmpty() && lastEffectiveIpSignature.isEmpty()) {
      lastEffectiveIpSignature = nextIpSig
    }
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
