package com.aexdeck.client.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepScreenAwakePolicyTest {

  @Test
  fun disabledAlwaysReturnsFalse() {
    assertFalse(
      KeepScreenAwakePolicy.shouldKeepScreenAwake(
        enabled = false,
        isConnected = true,
        batteryPercent = 100,
        isCharging = true,
        minBatteryPercent = 0,
      ),
    )
  }

  @Test
  fun disconnectedAlwaysReturnsFalse() {
    assertFalse(
      KeepScreenAwakePolicy.shouldKeepScreenAwake(
        enabled = true,
        isConnected = false,
        batteryPercent = 90,
        isCharging = true,
        minBatteryPercent = 30,
      ),
    )
  }

  @Test
  fun chargingOverridesLowOrUnknownBattery() {
    assertTrue(
      KeepScreenAwakePolicy.shouldKeepScreenAwake(
        enabled = true,
        isConnected = true,
        batteryPercent = 5,
        isCharging = true,
        minBatteryPercent = 50,
      ),
    )
    assertTrue(
      KeepScreenAwakePolicy.shouldKeepScreenAwake(
        enabled = true,
        isConnected = true,
        batteryPercent = null,
        isCharging = true,
        minBatteryPercent = 30,
      ),
    )
  }

  @Test
  fun alwaysPresetKeepsScreenAwakeEvenAtLowOrUnknownBattery() {
    assertTrue(
      KeepScreenAwakePolicy.shouldKeepScreenAwake(
        enabled = true,
        isConnected = true,
        batteryPercent = 4,
        isCharging = false,
        minBatteryPercent = 0,
      ),
    )
    assertTrue(
      KeepScreenAwakePolicy.shouldKeepScreenAwake(
        enabled = true,
        isConnected = true,
        batteryPercent = null,
        isCharging = false,
        minBatteryPercent = 0,
      ),
    )
  }

  @Test
  fun respectsBatteryThresholdBoundaryWhenNotCharging() {
    assertTrue(
      KeepScreenAwakePolicy.shouldKeepScreenAwake(
        enabled = true,
        isConnected = true,
        batteryPercent = 30,
        isCharging = false,
        minBatteryPercent = 30,
      ),
    )
    assertFalse(
      KeepScreenAwakePolicy.shouldKeepScreenAwake(
        enabled = true,
        isConnected = true,
        batteryPercent = 29,
        isCharging = false,
        minBatteryPercent = 30,
      ),
    )
    assertFalse(
      KeepScreenAwakePolicy.shouldKeepScreenAwake(
        enabled = true,
        isConnected = true,
        batteryPercent = null,
        isCharging = false,
        minBatteryPercent = 30,
      ),
    )
  }

  @Test
  fun statusSummaryReflectsActivePausedAndInactiveStates() {
    val off = KeepScreenAwakePolicy.statusSummary(false, true, 80, false, 30)
    assertEquals(KeepScreenAwakeState.INACTIVE, off.state)
    assertEquals("Off", off.label)

    val disconnected = KeepScreenAwakePolicy.statusSummary(true, false, 80, false, 30)
    assertEquals(KeepScreenAwakeState.INACTIVE, disconnected.state)
    assertEquals("Inactive · Disconnected", disconnected.label)

    val charging = KeepScreenAwakePolicy.statusSummary(true, true, 18, true, 30)
    assertEquals(KeepScreenAwakeState.ACTIVE, charging.state)
    assertEquals("Active · Charging (18%)", charging.label)

    val active = KeepScreenAwakePolicy.statusSummary(true, true, 72, false, 30)
    assertEquals(KeepScreenAwakeState.ACTIVE, active.state)
    assertEquals("Active · Battery 72%", active.label)

    val paused = KeepScreenAwakePolicy.statusSummary(true, true, 22, false, 30)
    assertEquals(KeepScreenAwakeState.PAUSED, paused.state)
    assertEquals("Paused · Battery 22% (< 30%)", paused.label)

    val unknown = KeepScreenAwakePolicy.statusSummary(true, true, null, false, 30)
    assertEquals(KeepScreenAwakeState.PAUSED, unknown.state)
    assertEquals("Paused · Battery unknown", unknown.label)
  }

  @Test
  fun sanitizeMinBatteryPercentClampsBounds() {
    assertEquals(0, KeepScreenAwakePolicy.sanitizeMinBatteryPercent(-10))
    assertEquals(0, KeepScreenAwakePolicy.sanitizeMinBatteryPercent(0))
    assertEquals(30, KeepScreenAwakePolicy.sanitizeMinBatteryPercent(30))
    assertEquals(100, KeepScreenAwakePolicy.sanitizeMinBatteryPercent(150))
  }
}
