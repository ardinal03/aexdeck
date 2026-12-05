package com.ucp.client.data.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.ucp.client.domain.model.DiscoveredHost
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Singleton
class NsdDiscoveryDataSource @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  @Suppress("DEPRECATION")
  suspend fun discover(timeoutMs: Long): List<DiscoveredHost> = withContext(Dispatchers.IO) {
    val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
      ?: return@withContext emptyList()
    val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    val multicastLock = wifiManager?.createMulticastLock("ucp_mdns_lock")?.apply {
      setReferenceCounted(false)
      runCatching { acquire() }
    }

    val found = ConcurrentHashMap<String, DiscoveredHost>()
    val resolveLock = Any()
    val pendingResolves = ArrayDeque<NsdServiceInfo>()
    val queuedServiceKeys = HashSet<String>()
    var resolveInFlight = false
    var stopped = false

    fun drainResolveQueue() {
      while (true) {
        val next = synchronized(resolveLock) {
          if (stopped || resolveInFlight) return
          val item = pendingResolves.removeFirstOrNull() ?: return
          resolveInFlight = true
          item
        }
        val started = runCatching {
          nsdManager.resolveService(
            next,
            object : NsdManager.ResolveListener {
              override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                synchronized(resolveLock) {
                  resolveInFlight = false
                }
                drainResolveQueue()
              }

              override fun onServiceResolved(info: NsdServiceInfo) {
                val address = info.host?.hostAddress
                val port = info.port
                if (!address.isNullOrBlank() && port in 1..65535) {
                  val hostId = info.attributes["host_id"]?.toString(Charsets.UTF_8).orEmpty()
                  found["$address:$port"] = DiscoveredHost(
                    hostId = hostId,
                    address = address,
                    tcpPort = port,
                    source = "mdns",
                    name = info.serviceName.ifBlank { "Ubuntu Control Panel" },
                  )
                }
                synchronized(resolveLock) {
                  resolveInFlight = false
                }
                drainResolveQueue()
              }
            },
          )
        }.isSuccess
        if (started) {
          return
        }
        synchronized(resolveLock) {
          resolveInFlight = false
        }
      }
    }

    val discoveryListener = object : NsdManager.DiscoveryListener {
      override fun onDiscoveryStarted(regType: String) = Unit
      override fun onDiscoveryStopped(serviceType: String) = Unit
      override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
      override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
      override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

      override fun onServiceFound(serviceInfo: NsdServiceInfo) {
        if (!serviceInfo.serviceType.contains("_ubuntu-control")) return
        synchronized(resolveLock) {
          if (stopped) return
          val key = "${serviceInfo.serviceType}|${serviceInfo.serviceName}"
          if (queuedServiceKeys.add(key)) {
            pendingResolves.addLast(serviceInfo)
          }
        }
        drainResolveQueue()
      }
    }

    try {
      nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
      delay(timeoutMs)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // Fall back silently to UDP results
    } finally {
      synchronized(resolveLock) {
        stopped = true
        pendingResolves.clear()
      }
      runCatching { nsdManager.stopServiceDiscovery(discoveryListener) }
      runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
    }

    found.values.toList()
  }

  private companion object {
    const val SERVICE_TYPE = "_ubuntu-control._tcp."
  }
}
