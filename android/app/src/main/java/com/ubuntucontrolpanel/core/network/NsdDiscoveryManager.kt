package com.ubuntucontrolpanel.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.ubuntucontrolpanel.core.database.UserPreferencesRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "NsdDiscoveryManager"
private const val SERVICE_TYPE = "_ubuntu-control-panel._tcp."

@Singleton
class NsdDiscoveryManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val userPreferencesRepository: UserPreferencesRepository
) {
    private val nsdManager: NsdManager? =
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var isDiscovering = false
    private val scope = CoroutineScope(Dispatchers.IO)
    private val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val capabilities = connectivityManager?.getNetworkCapabilities(network)
            if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
                restartDiscovery()
            }
        }

        override fun onLost(network: Network) {
            stopDiscovery()
        }
    }

    init {
        try {
            connectivityManager?.registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
                networkCallback
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register Wi-Fi lifecycle callback", e)
        }
    }

    fun startDiscovery() {
        if (isDiscovering || nsdManager == null) return

        discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                Log.d(TAG, "mDNS discovery started for type: $regType")
                isDiscovering = true
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                Log.d(TAG, "mDNS service found: ${serviceInfo.serviceName}")
                if (serviceInfo.serviceType.contains("_ubuntu-control-panel")) {
                    resolveService(serviceInfo)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                Log.d(TAG, "mDNS service lost: ${serviceInfo.serviceName}")
                scope.launch {
                    kotlinx.coroutines.delay(1000)
                    restartDiscovery()
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                Log.d(TAG, "mDNS discovery stopped: $serviceType")
                isDiscovering = false
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.e(TAG, "mDNS start discovery failed: $errorCode")
                isDiscovering = false
                scope.launch {
                    kotlinx.coroutines.delay(2000)
                    restartDiscovery()
                }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.e(TAG, "mDNS stop discovery failed: $errorCode")
                stopDiscovery()
            }
        }

        try {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initiate mDNS discovery", e)
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveService(serviceInfo: NsdServiceInfo) {
        nsdManager?.resolveService(serviceInfo, object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.e(TAG, "mDNS resolve failed: $errorCode")
                scope.launch {
                    kotlinx.coroutines.delay(1000)
                    restartDiscovery()
                }
            }

            override fun onServiceResolved(resolvedServiceInfo: NsdServiceInfo) {
                val host = resolvedServiceInfo.host?.hostAddress ?: return
                val port = resolvedServiceInfo.port
                val attributes = resolvedServiceInfo.attributes
                val scheme = attributes["scheme"]?.toString(Charsets.UTF_8)
                val fingerprint = attributes["tls_fingerprint"]?.toString(Charsets.UTF_8)
                if (scheme != "https" || fingerprint.isNullOrBlank()) {
                    Log.e(TAG, "mDNS service lacks valid HTTPS identity")
                    return
                }
                if (!Regex("^sha256/[A-Za-z0-9+/]+={0,2}$").matches(fingerprint)) {
                    Log.e(TAG, "mDNS fingerprint format is invalid")
                    return
                }
                Log.d(TAG, "mDNS service resolved: $host:$port")
                scope.launch {
                    userPreferencesRepository.updateConnectionConfig(host, port)
                    userPreferencesRepository.updateTlsFingerprint(fingerprint)
                }
            }
        })
    }

    fun stopDiscovery() {
        if (!isDiscovering || nsdManager == null || discoveryListener == null) {
            discoveryListener = null
            return
        }
        try {
            nsdManager.stopServiceDiscovery(discoveryListener)
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping mDNS service discovery", e)
        } finally {
            isDiscovering = false
            discoveryListener = null
        }
    }

    private fun restartDiscovery() {
        stopDiscovery()
        startDiscovery()
    }
}