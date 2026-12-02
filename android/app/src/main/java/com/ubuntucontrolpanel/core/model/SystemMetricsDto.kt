package com.ubuntucontrolpanel.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SystemMetricsDto(
    @SerialName("timestamp") val timestamp: Long = 0,
    @SerialName("cpu") val cpu: CpuMetricsDto,
    @SerialName("ram") val ram: RamMetricsDto,
    @SerialName("gpu") val gpu: GpuMetricsDto? = null,
    @SerialName("disk") val disk: DiskMetricsDto,
    @SerialName("uptime_seconds") val uptimeSeconds: Long
)

@Serializable
data class CpuMetricsDto(
    @SerialName("usage_percent") val usagePercent: Double,
    @SerialName("cores") val cores: Int,
    @SerialName("temp_celsius") val tempCelsius: Double? = null
)

@Serializable
data class RamMetricsDto(
    @SerialName("used_bytes") val usedBytes: Long,
    @SerialName("total_bytes") val totalBytes: Long,
    @SerialName("usage_percent") val usagePercent: Double
)

@Serializable
data class GpuMetricsDto(
    @SerialName("name") val name: String,
    @SerialName("usage_percent") val usagePercent: Double,
    @SerialName("memory_used_bytes") val memoryUsedBytes: Long,
    @SerialName("memory_total_bytes") val memoryTotalBytes: Long,
    @SerialName("temp_celsius") val tempCelsius: Double? = null
)

@Serializable
data class DiskMetricsDto(
    @SerialName("used_bytes") val usedBytes: Long,
    @SerialName("total_bytes") val totalBytes: Long,
    @SerialName("usage_percent") val usagePercent: Double
)

@Serializable
data class HealthDto(
    @SerialName("status") val status: String,
    @SerialName("version") val version: String,
    @SerialName("uptime_seconds") val uptimeSeconds: Long
)