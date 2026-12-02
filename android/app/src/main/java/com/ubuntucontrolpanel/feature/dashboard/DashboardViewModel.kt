package com.ubuntucontrolpanel.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ubuntucontrolpanel.core.model.SystemMetricsDto
import com.ubuntucontrolpanel.core.network.SseClient
import com.ubuntucontrolpanel.core.network.SseConnectionState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DashboardUiState(
    val connectionState: SseConnectionState = SseConnectionState.Connecting,
    val metrics: SystemMetricsDto? = null
)

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val sseClient: SseClient
) : ViewModel() {

    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    init {
        startMonitoring()
    }

    fun startMonitoring() {
        viewModelScope.launch {
            sseClient.observeSystemMetrics().collect { (state, metrics) ->
                _uiState.value = _uiState.value.copy(
                    connectionState = state,
                    metrics = metrics ?: _uiState.value.metrics
                )
            }
        }
    }

    fun formatUptime(uptimeSeconds: Long): String {
        val days = uptimeSeconds / 86400
        val hours = (uptimeSeconds % 86400) / 3600
        val minutes = (uptimeSeconds % 3600) / 60
        return if (days > 0) {
            "${days}d ${hours}h ${minutes}m"
        } else if (hours > 0) {
            "${hours}h ${minutes}m"
        } else {
            "${minutes}m"
        }
    }

    fun formatBytes(bytes: Long): String {
        val gb = bytes.toDouble() / (1024 * 1024 * 1024)
        return String.format("%.1f GB", gb)
    }
}
