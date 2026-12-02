package com.ubuntucontrolpanel.feature.applications

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ubuntucontrolpanel.core.network.UcpApiService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AppInfo(
    val id: String,
    val name: String,
    val icon: String,
    val description: String
)

data class ApplicationsUiState(
    val apps: List<AppInfo> = listOf(
        AppInfo("chrome", "Google Chrome", "🌐", "Web Browser"),
        AppInfo("terminal", "GNOME Terminal", "💻", "Command Line Terminal"),
        AppInfo("files", "Files (Nautilus)", "📁", "File Manager"),
        AppInfo("system-monitor", "System Monitor", "📊", "Task & Resource Manager")
    ),
    val launchingAppId: String? = null,
    val statusMessage: String? = null,
    val isError: Boolean = false
)

@HiltViewModel
class ApplicationsViewModel @Inject constructor(
    private val apiService: UcpApiService
) : ViewModel() {

    private val _uiState = MutableStateFlow(ApplicationsUiState())
    val uiState: StateFlow<ApplicationsUiState> = _uiState.asStateFlow()

    fun launchApp(appId: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                launchingAppId = appId,
                statusMessage = null,
                isError = false
            )

            try {
                val resp = apiService.launchApp(appId)
                if (resp.isSuccessful && resp.body()?.success == true) {
                    val pid = resp.body()?.data?.pid
                    _uiState.value = _uiState.value.copy(
                        launchingAppId = null,
                        statusMessage = "Successfully launched $appId (PID: $pid)",
                        isError = false
                    )
                } else {
                    val errMsg = resp.body()?.error?.message ?: "Failed to launch application"
                    _uiState.value = _uiState.value.copy(
                        launchingAppId = null,
                        statusMessage = errMsg,
                        isError = true
                    )
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    launchingAppId = null,
                    statusMessage = e.message ?: "Network error",
                    isError = true
                )
            }
        }
    }
}
