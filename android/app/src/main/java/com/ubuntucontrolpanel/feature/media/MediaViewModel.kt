package com.ubuntucontrolpanel.feature.media

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ubuntucontrolpanel.core.model.AudioStatusDto
import com.ubuntucontrolpanel.core.model.MediaStatusDto
import com.ubuntucontrolpanel.core.model.SetMuteRequest
import com.ubuntucontrolpanel.core.model.SetVolumeRequest
import com.ubuntucontrolpanel.core.network.UcpApiService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MediaUiState(
    val audioStatus: AudioStatusDto? = null,
    val mediaStatus: MediaStatusDto? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null
)

@HiltViewModel
class MediaViewModel @Inject constructor(
    private val apiService: UcpApiService
) : ViewModel() {

    private val _uiState = MutableStateFlow(MediaUiState())
    val uiState: StateFlow<MediaUiState> = _uiState.asStateFlow()

    init {
        refreshAll()
    }

    fun refreshAll() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            loadAudio()
            loadMedia()
            _uiState.value = _uiState.value.copy(isLoading = false)
        }
    }

    private suspend fun loadAudio() {
        try {
            val resp = apiService.getAudioStatus()
            if (resp.isSuccessful && resp.body()?.success == true) {
                _uiState.value = _uiState.value.copy(audioStatus = resp.body()?.data)
            }
        } catch (e: Exception) {
            // keep fallback
        }
    }

    private suspend fun loadMedia() {
        try {
            val resp = apiService.getMediaStatus()
            if (resp.isSuccessful && resp.body()?.success == true) {
                _uiState.value = _uiState.value.copy(mediaStatus = resp.body()?.data)
            }
        } catch (e: Exception) {
            // keep fallback
        }
    }

    private var setVolumeJob: Job? = null

    fun setVolume(percent: Int, debounce: Boolean = true) {
        val clamped = percent.coerceIn(0, 100)
        val currentAudio = _uiState.value.audioStatus
        val updatedAudio = currentAudio?.copy(volumePercent = clamped)
            ?: AudioStatusDto(volumePercent = clamped, isMuted = false, activeSink = null)
        _uiState.value = _uiState.value.copy(audioStatus = updatedAudio)

        setVolumeJob?.cancel()
        setVolumeJob = viewModelScope.launch {
            if (debounce) {
                delay(150L)
            }
            try {
                val resp = apiService.setVolume(SetVolumeRequest(clamped))
                if (resp.isSuccessful && resp.body()?.success == true) {
                    resp.body()?.data?.let { serverAudio ->
                        _uiState.value = _uiState.value.copy(audioStatus = serverAudio)
                    }
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = e.message)
            }
        }
    }

    fun onVolumeChangeFinished() {
        val current = _uiState.value.audioStatus?.volumePercent ?: return
        setVolume(current, debounce = false)
    }

    fun adjustVolume(delta: Int) {
        val current = _uiState.value.audioStatus?.volumePercent ?: 50
        setVolume(current + delta, debounce = false)
    }

    fun toggleMute() {
        val currentMute = _uiState.value.audioStatus?.isMuted ?: false
        viewModelScope.launch {
            try {
                val resp = apiService.setMute(SetMuteRequest(!currentMute))
                if (resp.isSuccessful && resp.body()?.success == true) {
                    _uiState.value = _uiState.value.copy(audioStatus = resp.body()?.data)
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = e.message)
            }
        }
    }

    fun controlMedia(action: String) {
        viewModelScope.launch {
            try {
                val resp = apiService.controlMedia(action)
                if (resp.isSuccessful && resp.body()?.success == true) {
                    _uiState.value = _uiState.value.copy(mediaStatus = resp.body()?.data)
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = e.message)
            }
        }
    }
}
