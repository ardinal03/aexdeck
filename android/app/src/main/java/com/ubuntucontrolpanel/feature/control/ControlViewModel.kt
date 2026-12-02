package com.ubuntucontrolpanel.feature.control

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ubuntucontrolpanel.core.database.KeystoreStorage
import com.ubuntucontrolpanel.core.database.UserPreferencesRepository
import com.ubuntucontrolpanel.core.model.AudioStatusDto
import com.ubuntucontrolpanel.core.model.MacroDto
import com.ubuntucontrolpanel.core.model.PairRequest
import com.ubuntucontrolpanel.core.model.PairingPayload
import com.ubuntucontrolpanel.core.model.SetMuteRequest
import com.ubuntucontrolpanel.core.model.SetVolumeRequest
import com.ubuntucontrolpanel.core.model.parsePairingQrPayload
import com.ubuntucontrolpanel.core.network.UcpApiService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ControlUiState(
    val isPaired: Boolean = false,
    val hostIp: String = "192.168.1.10",
    val port: String = "8080",
    val volumePercent: Int = 50,
    val isMuted: Boolean = false,
    val activeSink: String? = null,
    val macros: List<MacroDto> = listOf(
        MacroDto("chrome", "Google Chrome", "🌐", "Web Browser", "Apps"),
        MacroDto("terminal", "GNOME Terminal", "💻", "Command Line Terminal", "Apps"),
        MacroDto("files", "Files (Nautilus)", "📁", "File Manager", "Apps"),
        MacroDto("system-monitor", "System Monitor", "📊", "Task & Resource Manager", "Apps")
    ),
    val executingMacroId: String? = null,
    val isPairing: Boolean = false,
    val isUnpairing: Boolean = false,
    val statusMessage: String? = null,
    val isError: Boolean = false
)

@HiltViewModel
class ControlViewModel @Inject constructor(
    private val apiService: UcpApiService,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val keystoreStorage: KeystoreStorage
) : ViewModel() {

    private val _uiState = MutableStateFlow(ControlUiState())
    val uiState: StateFlow<ControlUiState> = _uiState.asStateFlow()

    private var volumeDebounceJob: Job? = null

    init {
        viewModelScope.launch {
            userPreferencesRepository.userSettingsFlow.collectLatest { settings ->
                val hasToken = !keystoreStorage.getAuthToken().isNullOrEmpty()
                _uiState.value = _uiState.value.copy(
                    hostIp = settings.hostIp,
                    port = settings.port.toString(),
                    isPaired = settings.isPaired && hasToken
                )
                if (settings.isPaired && hasToken) {
                    refreshAll()
                }
            }
        }
    }

    fun refreshAll() {
        fetchAudioStatus()
        fetchMacros()
    }

    fun fetchAudioStatus() {
        viewModelScope.launch {
            try {
                val resp = apiService.getAudioStatus()
                if (resp.isSuccessful && resp.body()?.success == true) {
                    val audio = resp.body()?.data
                    if (audio != null) {
                        _uiState.value = _uiState.value.copy(
                            volumePercent = audio.volumePercent,
                            isMuted = audio.isMuted,
                            activeSink = audio.activeSink
                        )
                    }
                }
            } catch (_: Exception) {}
        }
    }

    fun setVolume(volume: Int, debounce: Boolean = false) {
        _uiState.value = _uiState.value.copy(volumePercent = volume)

        volumeDebounceJob?.cancel()
        volumeDebounceJob = viewModelScope.launch {
            if (debounce) delay(150)
            try {
                val resp = apiService.setVolume(SetVolumeRequest(volumePercent = volume))
                if (resp.isSuccessful && resp.body()?.success == true) {
                    val data = resp.body()?.data
                    if (data != null) {
                        _uiState.value = _uiState.value.copy(
                            volumePercent = data.volumePercent,
                            isMuted = data.isMuted
                        )
                    }
                }
            } catch (_: Exception) {}
        }
    }

    fun toggleMute() {
        viewModelScope.launch {
            val nextMute = !_uiState.value.isMuted
            _uiState.value = _uiState.value.copy(isMuted = nextMute)
            try {
                val resp = apiService.setMute(SetMuteRequest(mute = nextMute))
                if (resp.isSuccessful && resp.body()?.success == true) {
                    val data = resp.body()?.data
                    if (data != null) {
                        _uiState.value = _uiState.value.copy(isMuted = data.isMuted)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    fun fetchMacros() {
        viewModelScope.launch {
            try {
                val resp = apiService.getMacros()
                if (resp.isSuccessful && resp.body()?.success == true) {
                    val list = resp.body()?.data
                    if (!list.isNullOrEmpty()) {
                        _uiState.value = _uiState.value.copy(macros = list)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    fun executeMacro(macroId: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                executingMacroId = macroId,
                statusMessage = null,
                isError = false
            )
            try {
                val resp = apiService.executeMacro(macroId)
                if (resp.isSuccessful && resp.body()?.success == true) {
                    val pid = resp.body()?.data?.pid
                    _uiState.value = _uiState.value.copy(
                        executingMacroId = null,
                        statusMessage = "Berhasil menjalankan '$macroId' (PID: ${pid ?: 0})",
                        isError = false
                    )
                } else {
                    val errMsg = resp.body()?.error?.message ?: "Gagal eksekusi macro"
                    _uiState.value = _uiState.value.copy(
                        executingMacroId = null,
                        statusMessage = errMsg,
                        isError = true
                    )
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    executingMacroId = null,
                    statusMessage = e.message ?: "Koneksi jaringan bermasalah",
                    isError = true
                )
            }
        }
    }

    fun onQrPayloadScanned(raw: String) {
        val parsed = parsePairingQrPayload(raw)
        if (parsed.isFailure) {
            _uiState.value = _uiState.value.copy(
                statusMessage = parsed.exceptionOrNull()?.message ?: "QR Code tidak valid",
                isError = true
            )
            return
        }
        val payload = parsed.getOrThrow()
        viewModelScope.launch {
            userPreferencesRepository.updateConnectionConfig(payload.host, payload.port)
            userPreferencesRepository.updateTlsFingerprint(payload.fingerprint)
            pairQr(payload)
        }
    }

    private fun pairQr(payload: PairingPayload) {
        if (System.currentTimeMillis() / 1000 >= payload.expires) {
            _uiState.value = _uiState.value.copy(
                statusMessage = "Kode QR telah kedaluwarsa. Silakan tampilkan QR baru di Ubuntu.",
                isError = true
            )
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isPairing = true, statusMessage = null, isError = false)
            try {
                val response = apiService.pair(
                    PairRequest(
                        pin = payload.pin,
                        clientName = deviceName(),
                        pairingMethod = "QR"
                    )
                )
                if (response.isSuccessful && response.body()?.success == true) {
                    val pairData = response.body()?.data
                    if (pairData != null) {
                        keystoreStorage.saveAuthToken(pairData.authToken)
                        userPreferencesRepository.updateTlsFingerprint(pairData.tlsFingerprint)
                        userPreferencesRepository.setPaired(true, pairData.clientId)
                        _uiState.value = _uiState.value.copy(
                            isPairing = false,
                            isPaired = true,
                            statusMessage = "Berhasil terhubung ke Ubuntu Agent!",
                            isError = false
                        )
                        refreshAll()
                    }
                } else {
                    val err = response.body()?.error?.message ?: "Gagal pairing. Cek koneksi LAN."
                    _uiState.value = _uiState.value.copy(isPairing = false, statusMessage = err, isError = true)
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isPairing = false,
                    statusMessage = "Gagal terhubung ke host: ${e.message}",
                    isError = true
                )
            }
        }
    }

    fun unpair() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isUnpairing = true)
            try {
                apiService.unpair()
            } catch (_: Exception) {}
            keystoreStorage.clearAuthToken()
            userPreferencesRepository.setPaired(false)
            userPreferencesRepository.updateTlsFingerprint(null)
            _uiState.value = _uiState.value.copy(
                isUnpairing = false,
                isPaired = false,
                statusMessage = "Client berhasil di-unpair.",
                isError = false
            )
        }
    }

    private fun deviceName(): String = try {
        listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" ")
            .ifBlank { "Android Tablet" }
    } catch (_: Throwable) {
        "Android Tablet"
    }
}
