package com.aexdeck.client.presentation.dashboard

import com.aexdeck.client.domain.model.BatteryComponent
import com.aexdeck.client.domain.model.BatteryDevice
import com.aexdeck.client.domain.model.BatteryPowerState
import com.aexdeck.client.domain.model.BatterySeverity
import com.aexdeck.client.domain.model.BatteryWarningLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeripheralBatteryCardTest {

  @Test
  fun formatBatteryDurationHandlesMinutesAndHours() {
    assertNull(formatBatteryDuration(0L))
    assertNull(formatBatteryDuration(-15L))
    assertEquals("<1m", formatBatteryDuration(20L))
    assertEquals("45m", formatBatteryDuration(45 * 60L))
    assertEquals("2h", formatBatteryDuration(2 * 3_600L))
    assertEquals("3h 20m", formatBatteryDuration(3 * 3_600L + 20 * 60L))
  }

  @Test
  fun formatRelativeUpdateTimeBucketsProperly() {
    val now = 1_796_290_500L
    assertNull(formatRelativeUpdateTime(0L, now))
    assertEquals("Updated just now", formatRelativeUpdateTime(now - 14L, now))
    assertEquals("Updated 3m ago", formatRelativeUpdateTime(now - 190L, now))
    assertEquals("Updated 2h ago", formatRelativeUpdateTime(now - 7_500L, now))
    assertEquals("Updated 1d ago", formatRelativeUpdateTime(now - 90_000L, now))
  }

  @Test
  fun formatBlueZHintMessageAdaptsToSingleAndMultipleDevices() {
    val single = formatBlueZHintMessage(listOf("Galaxy Buds3 FE"))
    assertTrue(single.startsWith("Galaxy Buds3 FE connected without battery info"))
    assertTrue(single.contains("scripts/setup-bluez-battery.sh"))

    val multiple = formatBlueZHintMessage(listOf("Galaxy Buds3 FE", "KiiP-Y6"))
    assertTrue(multiple.startsWith("2 Bluetooth devices connected without battery info"))
  }

  @Test
  fun buildBatteryDetailMetaPartsIncludesCoarseDurationHealthAndUpdated() {
    val now = 1_796_290_500L
    val mouse = BatteryDevice(
      id = "upower:hidpp_battery_0",
      name = "MX Master 3S",
      category = "mouse",
      connectionType = "wireless_hid",
      percentage = 55,
      isCoarse = true,
      coarseLevel = "normal",
      powerState = BatteryPowerState.DISCHARGING,
      timeToEmptySec = 3 * 3_600L + 20 * 60L,
      capacityPercent = 96,
      updatedAtSec = now - 120L,
    )

    val parts = buildBatteryDetailMetaParts(mouse, nowEpochSec = now)
    assertEquals(
      listOf("Approximate (Normal)", "3h 20m left", "Health 96%", "Updated 2m ago"),
      parts,
    )
    assertEquals("~55%", mouse.formattedPercentage)
  }

  @Test
  fun batterySeverityAppliesChargingAndLowThresholds() {
    val critical = BatteryDevice(id = "1", name = "Mouse", percentage = 10, powerState = BatteryPowerState.DISCHARGING)
    assertEquals(BatterySeverity.CRITICAL, critical.severity)

    val lowByPercent = BatteryDevice(id = "2", name = "Headset", percentage = 20, powerState = BatteryPowerState.DISCHARGING)
    assertEquals(BatterySeverity.LOW, lowByPercent.severity)

    val lowByWarning = BatteryDevice(
      id = "3",
      name = "Keyboard",
      percentage = 30,
      powerState = BatteryPowerState.DISCHARGING,
      warningLevel = BatteryWarningLevel.LOW,
    )
    assertEquals(BatterySeverity.LOW, lowByWarning.severity)

    val chargingOverridesLow = BatteryDevice(
      id = "4",
      name = "Laptop",
      percentage = 8,
      powerState = BatteryPowerState.CHARGING,
      warningLevel = BatteryWarningLevel.CRITICAL,
    )
    assertEquals(BatterySeverity.CHARGING, chargingOverridesLow.severity)
  }

  @Test
  fun formatBatteryComponentStatusAndSeverityHandlesBudsBreakdown() {
    val leftInCase = BatteryComponent(
      id = "left",
      label = "Left",
      percentage = 100,
      available = true,
      placement = "in_open_case",
    )
    assertEquals("100%", leftInCase.formattedPercentage)
    assertEquals("In case", formatBatteryComponentStatus(leftInCase))
    assertEquals(BatterySeverity.NORMAL, leftInCase.severity)

    val rightWearing = BatteryComponent(
      id = "right",
      label = "Right",
      percentage = 15,
      available = true,
      placement = "wearing",
    )
    assertEquals("In ear", formatBatteryComponentStatus(rightWearing))
    assertEquals(BatterySeverity.LOW, rightWearing.severity)

    val caseLastKnown = BatteryComponent(
      id = "case",
      label = "Case",
      percentage = 38,
      available = true,
      stale = true,
    )
    assertEquals("38%", caseLastKnown.formattedPercentage)
    assertEquals("Last seen", formatBatteryComponentStatus(caseLastKnown))

    val caseCharging = BatteryComponent(
      id = "case",
      label = "Case",
      percentage = 8,
      available = true,
      charging = true,
    )
    assertEquals("Charging", formatBatteryComponentStatus(caseCharging))
    assertEquals(BatterySeverity.CHARGING, caseCharging.severity)

    val caseUnavailable = BatteryComponent(
      id = "case",
      label = "Case",
      percentage = 0,
      available = false,
    )
    assertEquals("--", caseUnavailable.formattedPercentage)
    assertEquals("Closed", formatBatteryComponentStatus(caseUnavailable))
  }
}
