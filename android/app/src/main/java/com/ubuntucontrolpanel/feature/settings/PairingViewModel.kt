package com.ubuntucontrolpanel.feature.settings

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ubuntucontrolpanel.core.database.KeystoreStorage
import com.ubuntucontrolpanel.core.database.UserPreferencesRepository
import com.ubuntucontrolpanel.core.model.PairRequest
import com.ubuntucontrolpanel.core.model.PairingPayload
import com.ubuntucontrolpanel.core.model.parsePairingQrPayload
import com.ubuntucontrolpanel.core.network.NsdDiscoveryManager
import com.ubuntucontrolpanel.core.network.UcpApiService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PairingUiState(
    val hostIp: String = "192.168.1.10",
    val port: String = "8080",
    val pin: String = "",
    val qrPayload: PairingPayload? = null,
    val isPairing: Boolean = false,
    val isPaired: Boolean = false,
    val isUnpairing: Boolean = false,
    val errorMessage: String? = null,
    val successMessage: String? = null
)

@HiltViewModel
class PairingViewModel @Inject constructor(
    private val apiService: UcpApiService,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val keystoreStorage: KeystoreStorage,
    private val nsdDiscoveryManager: NsdDiscoveryManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(PairingUiState())
    val uiState: StateFlow<PairingUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            userPreferencesRepository.userSettingsFlow.collectLatest { settings ->
                val hasToken = !keystoreStorage.getAuthToken().isNullOrEmpty()
                _uiState.value = _uiState.value.copy(
                    hostIp = settings.hostIp,
                    port = settings.port.toString(),
                    isPaired = settings.isPaired && hasToken
                )
            }
        }
        startDiscovery()
    }

    fun startDiscovery() {
        nsdDiscoveryManager.startDiscovery()
    }

    override fun onCleared() {
        super.onCleared()
        nsdDiscoveryManager.stopDiscovery()
    }

    fun onHostIpChanged(ip: String) {
        _uiState.value = _uiState.value.copy(hostIp = ip, qrPayload = null, errorMessage = null)
    }

    fun onPortChanged(port: String) {
        _uiState.value = _uiState.value.copy(port = port, qrPayload = null, errorMessage = null)
    }

    fun onPinChanged(pin: String) {
        if (pin.length <= 6) {
            _uiState.value = _uiState.value.copy(pin = pin, qrPayload = null, errorMessage = null)
        }
    }

    fun onQrPayloadScanned(raw: String) {
        val parsed = parsePairingQrPayload(raw)
        if (parsed.isFailure) {
            _uiState.value = _uiState.value.copy(errorMessage = parsed.exceptionOrNull()?.message)
            return
        }
        val payload = parsed.getOrThrow()
        _uiState.value = _uiState.value.copy(
            hostIp = payload.host,
            port = payload.port.toString(),
            pin = payload.pin,
            qrPayload = payload,
            errorMessage = null,
            successMessage = null
        )
        viewModelScope.launch {
            userPreferencesRepository.updateConnectionConfig(payload.host, payload.port)
            userPreferencesRepository.updateTlsFingerprint(payload.fingerprint)
        }
    }

    fun pairQr(payload: PairingPayload) {
        if (System.currentTimeMillis() / 1000 >= payload.expires) {
            _uiState.value = _uiState.value.copy(errorMessage = "Kode QR telah kedaluwarsa.")
            return
        }
        pair(pairingMethod = "QR")
    }

    fun pair() = pair(pairingMethod = "PIN")

    private fun pair(pairingMethod: String) {
        val currentState = _uiState.value
        val portInt = currentState.port.toIntOrNull() ?: 8080

        if (currentState.pin.length != 6) {
            _uiState.value = currentState.copy(errorMessage = "PIN harus 6 digit angka.")
            return
        }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isPairing = true, errorMessage = null)
            userPreferencesRepository.updateConnectionConfig(currentState.hostIp, portInt)

            try {
                val response = apiService.pair(
                    PairRequest(
                        pin = currentState.pin,
                        clientName = deviceName(),
                        pairingMethod = pairingMethod
                    )
                )
                if (response.isSuccessful && response.body()?.success == true) {
                    val pairData = response.body()?.data
                    if (pairData != null) {
                        val fingerprint = pairData.tlsFingerprint.trim()
                        if (fingerprint == "") {
                            _uiState.value = _uiState.value.copy(isPairing = false, errorMessage = "Respons pairing tidak memuat TLS fingerprint.")
                            return@launch
                        }
                        if (!Regex("^sha256/[A-Za-z0-9+/]+={0,2}$").matches(fingerprint)) {
                            _uiState.value = _uiState.value.copy(isPairing = false, errorMessage = "TLS fingerprint pairing tidak valid.")
                            return@launch
                        }
                        keystoreStorage.saveAuthToken(pairData.authToken)
                        userPreferencesRepository.updateTlsFingerprint(fingerprint)
                        userPreferencesRepository.setPaired(true, pairData.clientId)
                        _uiState.value = _uiState.value.copy(
                            isPairing = false,
                            isPaired = true,
                            successMessage = "Berhasil terhubung ke Ubuntu Agent!",
                            pin = ""
                        )
                    } else {
                        _uiState.value = _uiState.value.copy(
                            isPairing = false,
                            errorMessage = "Respons server kosong."
                        )
                    }
                } else {
                    val errorMsg = response.body()?.error?.message ?: "Gagal pairing. Cek PIN dan koneksi LAN."
                    _uiState.value = _uiState.value.copy(isPairing = false, errorMessage = errorMsg)
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isPairing = false,
                    errorMessage = "Gagal terhubung ke host: ${e::class.simpleName}: ${e.message ?: e.toString()}"
                )
            }
        }
    }

    fun unpair() {
        viewModelScope.launch {
            val currentState = _uiState.value
            _uiState.value = currentState.copy(isUnpairing = true, errorMessage = null)
            try {
                val response = apiService.unpair()
                if (!response.isSuccessful || response.body()?.success != true) {
                    _uiState.value = _uiState.value.copy(
                        isUnpairing = false,
                        errorMessage = "Pencabutan server gagal. Credential tetap tersimpan; tekan Unpair untuk mencoba lagi."
                    )
                    return@launch
                }
                keystoreStorage.clearAuthToken()
                userPreferencesRepository.setPaired(false)
                userPreferencesRepository.updateTlsFingerprint(null)
                _uiState.value = _uiState.value.copy(
                    isUnpairing = false,
                    isPaired = false,
                    successMessage = "Client berhasil di-unpair.",
                    pin = ""
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isUnpairing = false,
                    errorMessage = "Tidak dapat mencabut server. Credential tetap tersimpan; ulangi ketika koneksi tersedia."
                )
            }
        }
    }

    fun showCameraPermissionError() {
        _uiState.value = _uiState.value.copy(errorMessage = "Izin kamera ditolak. Pairing manual atau mDNS tetap tersedia.")
    }

    private fun deviceName(): String = try {
        listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" ")
            .ifBlank { "Android Device" }
    } catch (_: Throwable) {
        "Android Device"
    }
}