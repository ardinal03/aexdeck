package com.aexdeck.client.domain.model

data class DeviceBatterySnapshot(
  val percent: Int? = null,
  val isCharging: Boolean = false,
)

enum class KeepScreenAwakeState {
  ACTIVE,
  PAUSED,
  INACTIVE,
}

data class KeepScreenAwakeStatus(
  val state: KeepScreenAwakeState,
  val label: String,
)

object KeepScreenAwakePolicy {
  const val DEFAULT_ENABLED: Boolean = true
  const val DEFAULT_MIN_BATTERY_PERCENT: Int = 30
  val PRESET_MIN_BATTERY_PERCENTS: List<Int> = listOf(15, 20, 30, 50, 0)

  fun sanitizeMinBatteryPercent(percent: Int): Int = when {
    percent <= 0 -> 0
    percent > 100 -> 100
    else -> percent
  }

  fun presetLabel(minBatteryPercent: Int): String =
    if (minBatteryPercent <= 0) "Always" else "${minBatteryPercent}%"

  fun shouldKeepScreenAwake(
    enabled: Boolean,
    isConnected: Boolean,
    batteryPercent: Int?,
    isCharging: Boolean,
    minBatteryPercent: Int,
  ): Boolean {
    if (!enabled || !isConnected) return false
    if (isCharging) return true
    val sanitizedMin = sanitizeMinBatteryPercent(minBatteryPercent)
    if (sanitizedMin <= 0) return true
    if (batteryPercent == null) return false
    return batteryPercent.coerceIn(0, 100) >= sanitizedMin
  }

  fun statusSummary(
    enabled: Boolean,
    isConnected: Boolean,
    batteryPercent: Int?,
    isCharging: Boolean,
    minBatteryPercent: Int,
  ): KeepScreenAwakeStatus {
    if (!enabled) {
      return KeepScreenAwakeStatus(KeepScreenAwakeState.INACTIVE, "Off")
    }
    if (!isConnected) {
      return KeepScreenAwakeStatus(KeepScreenAwakeState.INACTIVE, "Inactive · Disconnected")
    }
    val pct = batteryPercent?.coerceIn(0, 100)
    if (isCharging) {
      val label = if (pct != null) "Active · Charging ($pct%)" else "Active · Charging"
      return KeepScreenAwakeStatus(KeepScreenAwakeState.ACTIVE, label)
    }
    val sanitizedMin = sanitizeMinBatteryPercent(minBatteryPercent)
    if (sanitizedMin <= 0) {
      val label = if (pct != null) "Active · Battery $pct%" else "Active · Always"
      return KeepScreenAwakeStatus(KeepScreenAwakeState.ACTIVE, label)
    }
    if (pct == null) {
      return KeepScreenAwakeStatus(KeepScreenAwakeState.PAUSED, "Paused · Battery unknown")
    }
    return if (pct >= sanitizedMin) {
      KeepScreenAwakeStatus(KeepScreenAwakeState.ACTIVE, "Active · Battery $pct%")
    } else {
      KeepScreenAwakeStatus(
        KeepScreenAwakeState.PAUSED,
        "Paused · Battery $pct% (< $sanitizedMin%)",
      )
    }
  }
}
