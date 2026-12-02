package com.ubuntucontrolpanel.feature.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ubuntucontrolpanel.core.model.BrowserStatusDto
import com.ubuntucontrolpanel.core.model.NewTabRequest
import com.ubuntucontrolpanel.core.network.UcpApiService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BrowserUiState(
    val isLoading: Boolean = false,
    val status: BrowserStatusDto? = null,
    val errorMessage: String? = null
)

@HiltViewModel
class BrowserViewModel @Inject constructor(
    private val apiService: UcpApiService
) : ViewModel() {

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    init {
        loadTabs()
    }

    fun loadTabs() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            try {
                val resp = apiService.getBrowserTabs()
                if (resp.isSuccessful && resp.body()?.success == true) {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        status = resp.body()?.data
                    )
                } else {
                    val errMsg = resp.body()?.error?.message ?: "Chrome CDP server unavailable (port 9222)."
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        errorMessage = errMsg
                    )
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = e.message ?: "Failed to connect to host"
                )
            }
        }
    }

    fun activateTab(id: String) {
        viewModelScope.launch {
            try {
                val resp = apiService.activateTab(id)
                if (resp.isSuccessful && resp.body()?.success == true) {
                    loadTabs()
                } else {
                    _uiState.value = _uiState.value.copy(
                        errorMessage = resp.body()?.error?.message ?: "Failed to activate tab"
                    )
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = e.message)
            }
        }
    }

    fun activateTabIndex(index: Int) {
        viewModelScope.launch {
            try {
                val resp = apiService.activateTabIndex(index)
                if (resp.isSuccessful && resp.body()?.success == true) {
                    loadTabs()
                } else {
                    _uiState.value = _uiState.value.copy(
                        errorMessage = resp.body()?.error?.message ?: "Failed to activate tab index $index"
                    )
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = e.message)
            }
        }
    }

    fun nextTab() {
        viewModelScope.launch {
            try {
                val resp = apiService.nextTab()
                if (resp.isSuccessful && resp.body()?.success == true) {
                    _uiState.value = _uiState.value.copy(status = resp.body()?.data)
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = e.message)
            }
        }
    }

    fun previousTab() {
        viewModelScope.launch {
            try {
                val resp = apiService.previousTab()
                if (resp.isSuccessful && resp.body()?.success == true) {
                    _uiState.value = _uiState.value.copy(status = resp.body()?.data)
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = e.message)
            }
        }
    }

    fun newTab(url: String? = null) {
        viewModelScope.launch {
            try {
                val resp = apiService.newTab(NewTabRequest(url))
                if (resp.isSuccessful && resp.body()?.success == true) {
                    loadTabs()
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = e.message)
            }
        }
    }

    fun closeActiveTab() {
        viewModelScope.launch {
            try {
                val resp = apiService.closeActiveTab()
                if (resp.isSuccessful && resp.body()?.success == true) {
                    loadTabs()
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = e.message)
            }
        }
    }

    fun reloadActiveTab() {
        viewModelScope.launch {
            try {
                val resp = apiService.reloadActiveTab()
                if (resp.isSuccessful && resp.body()?.success == true) {
                    loadTabs()
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = e.message)
            }
        }
    }
}
