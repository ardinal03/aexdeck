package com.ubuntucontrolpanel.feature.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ubuntucontrolpanel.core.designsystem.component.MetricCard
import com.ubuntucontrolpanel.core.designsystem.theme.AccentCyan
import com.ubuntucontrolpanel.core.designsystem.theme.AccentGreen
import com.ubuntucontrolpanel.core.designsystem.theme.AccentRed
import com.ubuntucontrolpanel.core.designsystem.theme.AccentYellow
import com.ubuntucontrolpanel.core.designsystem.theme.DarkBackground
import com.ubuntucontrolpanel.core.designsystem.theme.DarkSurface
import com.ubuntucontrolpanel.core.designsystem.theme.TextMuted
import com.ubuntucontrolpanel.core.designsystem.theme.TextPrimary
import com.ubuntucontrolpanel.core.designsystem.theme.TextSecondary
import com.ubuntucontrolpanel.core.network.SseConnectionState

@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val metrics = uiState.metrics

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DarkBackground)
            .padding(20.dp)
    ) {
        // Top Header & Connection Indicator
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "SYSTEM MONITORING",
                    style = MaterialTheme.typography.labelSmall,
                    color = AccentCyan,
                    letterSpacing = 2.sp
                )
                Text(
                    text = "Ubuntu Desktop Dashboard",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                // Connection Status Chip
                val (statusText, statusColor) = when (uiState.connectionState) {
                    is SseConnectionState.Connected -> Pair("LIVE CONNECTED", AccentGreen)
                    is SseConnectionState.Connecting -> Pair("CONNECTING...", AccentYellow)
                    is SseConnectionState.Disconnected -> Pair("DISCONNECTED", AccentRed)
                    is SseConnectionState.Error -> Pair("ERROR", AccentRed)
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(DarkSurface)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = statusColor
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                IconButton(
                    onClick = onNavigateToSettings,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(DarkSurface)
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "Settings",
                        tint = TextSecondary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Uptime & Sub-header info
        if (metrics != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "System Uptime: ${viewModel.formatUptime(metrics.uptimeSeconds)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextMuted
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        // 2x2 Metric Cards Layout
        if (metrics != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Left Column: CPU & RAM
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    val cpuTempStr = metrics.cpu.tempCelsius?.let { String.format(" | %.1f°C", it) } ?: ""
                    MetricCard(
                        title = "CPU Utilization",
                        percent = metrics.cpu.usagePercent,
                        subtitle = "${metrics.cpu.cores} Cores Active",
                        extraDetail = cpuTempStr,
                        modifier = Modifier.weight(1f)
                    )

                    MetricCard(
                        title = "System RAM",
                        percent = metrics.ram.usagePercent,
                        subtitle = "${viewModel.formatBytes(metrics.ram.usedBytes)} used",
                        extraDetail = "Total ${viewModel.formatBytes(metrics.ram.totalBytes)}",
                        modifier = Modifier.weight(1f)
                    )
                }

                // Right Column: GPU & Disk
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (metrics.gpu != null) {
                        val gpuTempStr = metrics.gpu.tempCelsius?.let { String.format(" | %.1f°C", it) } ?: ""
                        MetricCard(
                            title = "GPU (${metrics.gpu.name})",
                            percent = metrics.gpu.usagePercent,
                            subtitle = "${viewModel.formatBytes(metrics.gpu.memoryUsedBytes)} VRAM used",
                            extraDetail = "Total ${viewModel.formatBytes(metrics.gpu.memoryTotalBytes)}$gpuTempStr",
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        MetricCard(
                            title = "GPU Telemetry",
                            percent = 0.0,
                            subtitle = "NVIDIA GPU Not Detected",
                            extraDetail = "N/A",
                            modifier = Modifier.weight(1f)
                        )
                    }

                    MetricCard(
                        title = "Storage (/)",
                        percent = metrics.disk.usagePercent,
                        subtitle = "${viewModel.formatBytes(metrics.disk.usedBytes)} used",
                        extraDetail = "Total ${viewModel.formatBytes(metrics.disk.totalBytes)}",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                val message = when (val state = uiState.connectionState) {
                    is SseConnectionState.Error -> state.message
                    is SseConnectionState.Disconnected -> "Koneksi terputus dari Ubuntu Agent."
                    else -> "Menunggu stream data metrik dari Ubuntu Agent..."
                }
                Text(
                    text = message,
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }
    }
}
