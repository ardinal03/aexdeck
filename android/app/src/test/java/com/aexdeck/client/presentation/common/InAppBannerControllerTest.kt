package com.aexdeck.client.presentation.common

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InAppBannerControllerTest {

  private val testDispatcher = StandardTestDispatcher()

  @Test
  fun infoAndSuccessAutoDismissAfter3000ms() = runTest(testDispatcher) {
    var latest: InAppBanner? = null
    val controller = InAppBannerController(scope = this, onUpdate = { latest = it })

    controller.show("Found 12 Ubuntu apps", BannerSeverity.INFO)
    assertEquals("Found 12 Ubuntu apps", latest?.message)
    assertEquals(BannerSeverity.INFO, latest?.severity)

    advanceTimeBy(2_999L)
    runCurrent()
    assertEquals("Found 12 Ubuntu apps", latest?.message)

    advanceTimeBy(1L)
    runCurrent()
    assertNull(latest)

    controller.show("Launched Chrome", BannerSeverity.SUCCESS)
    assertEquals("Launched Chrome", latest?.message)
    assertEquals(BannerSeverity.SUCCESS, latest?.severity)

    advanceTimeBy(2_999L)
    runCurrent()
    assertEquals("Launched Chrome", latest?.message)

    advanceTimeBy(1L)
    runCurrent()
    assertNull(latest)
  }

  @Test
  fun errorStaysVisibleAt3000msAndAutoDismissesAt5000ms() = runTest(testDispatcher) {
    var latest: InAppBanner? = null
    val controller = InAppBannerController(scope = this, onUpdate = { latest = it })

    controller.show("pactl busy", BannerSeverity.ERROR)
    assertEquals("pactl busy", latest?.message)
    assertEquals(BannerSeverity.ERROR, latest?.severity)

    advanceTimeBy(3_000L)
    runCurrent()
    assertEquals("pactl busy", latest?.message)

    advanceTimeBy(1_999L)
    runCurrent()
    assertEquals("pactl busy", latest?.message)

    advanceTimeBy(1L)
    runCurrent()
    assertNull(latest)
  }

  @Test
  fun sameMessageReTriggerIncrementsIdAndResetsTimer() = runTest(testDispatcher) {
    var latest: InAppBanner? = null
    val controller = InAppBannerController(scope = this, onUpdate = { latest = it })

    controller.show("Lock Screen executed", BannerSeverity.SUCCESS)
    val firstId = requireNotNull(latest?.id)

    advanceTimeBy(2_000L)
    runCurrent()
    assertEquals(firstId, latest?.id)

    // Re-trigger same message before timer expires -> new ID and full 3000ms reset.
    controller.show("Lock Screen executed", BannerSeverity.SUCCESS)
    val secondId = requireNotNull(latest?.id)
    assertNotEquals(firstId, secondId)
    assertTrue(secondId > firstId)

    // Original timer (t=3000ms) must NOT clear the re-triggered banner.
    advanceTimeBy(1_500L)
    runCurrent()
    assertEquals(secondId, latest?.id)

    advanceTimeBy(1_499L)
    runCurrent()
    assertEquals(secondId, latest?.id)

    advanceTimeBy(1L)
    runCurrent()
    assertNull(latest)
  }

  @Test
  fun dismissImmediatelyClearsAndCancelsPendingTimer() = runTest(testDispatcher) {
    val emissions = mutableListOf<InAppBanner?>()
    val controller = InAppBannerController(scope = this, onUpdate = { emissions += it })

    controller.show("Ping failed", BannerSeverity.ERROR)
    assertEquals(1, emissions.size)

    advanceTimeBy(1_000L)
    runCurrent()
    controller.dismiss()
    assertEquals(2, emissions.size)
    assertNull(emissions.last())

    // Advancing past original 5000ms timer must not emit duplicate null.
    advanceTimeBy(6_000L)
    runCurrent()
    assertEquals(2, emissions.size)
  }

  @Test
  fun blankMessageIsIgnored() = runTest(testDispatcher) {
    val emissions = mutableListOf<InAppBanner?>()
    val controller = InAppBannerController(scope = this, onUpdate = { emissions += it })

    controller.show("   ", BannerSeverity.INFO)
    controller.show("", BannerSeverity.ERROR)
    runCurrent()
    assertTrue(emissions.isEmpty())
  }
}
