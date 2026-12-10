package com.aexdeck.client.presentation.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AexDeckScrollbarsTest {

  @Test
  fun scrollStateMetricsHidesWhenNoOverflowOrInvalidBounds() {
    assertFalse(computeScrollStateMetrics(value = 0, maxValue = 0, viewportSize = 800).canScroll)
    assertFalse(computeScrollStateMetrics(value = 0, maxValue = Int.MAX_VALUE, viewportSize = 800).canScroll)
    assertFalse(computeScrollStateMetrics(value = 100, maxValue = 500, viewportSize = 0).canScroll)
  }

  @Test
  fun scrollStateMetricsComputesThumbAndProgressAccurately() {
    val atTop = computeScrollStateMetrics(value = 0, maxValue = 1000, viewportSize = 1000)
    assertTrue(atTop.canScroll)
    assertEquals(0.5f, atTop.thumbFraction, 0.001f)
    assertEquals(0f, atTop.scrollFraction, 0.001f)

    val atMid = computeScrollStateMetrics(value = 500, maxValue = 1000, viewportSize = 1000)
    assertEquals(0.5f, atMid.scrollFraction, 0.001f)

    val atBottom = computeScrollStateMetrics(value = 1200, maxValue = 1000, viewportSize = 1000)
    assertEquals(1f, atBottom.scrollFraction, 0.001f)
  }

  @Test
  fun lazyMetricsHidesWhenAllItemsFitInsideViewport() {
    val visible = listOf(
      LazyItemMetrics(index = 0, offset = 0, size = 120, line = 0),
      LazyItemMetrics(index = 1, offset = 130, size = 120, line = 1),
      LazyItemMetrics(index = 2, offset = 260, size = 120, line = 2),
    )
    val metrics = computeLazyScrollbarMetrics(
      totalItemsCount = 3,
      viewportStartOffset = 0,
      viewportEndOffset = 800,
      visibleItems = visible,
      mainAxisItemSpacing = 10,
    )
    assertFalse(metrics.canScroll)
  }

  @Test
  fun lazyMetricsDetectsSingleTallItemOverflow() {
    val visible = listOf(
      LazyItemMetrics(index = 0, offset = -100, size = 1200, line = 0),
    )
    val metrics = computeLazyScrollbarMetrics(
      totalItemsCount = 1,
      viewportStartOffset = 0,
      viewportEndOffset = 800,
      visibleItems = visible,
    )
    assertTrue(metrics.canScroll)
    // 100px above, 300px below -> 100 / 400 = 0.25
    assertEquals(0.25f, metrics.scrollFraction, 0.01f)
  }

  @Test
  fun lazyMetricsHandlesLargeListAndMixedGridBounds() {
    // At top of a 20-item list
    val topVisible = (0..4).map { idx ->
      LazyItemMetrics(index = idx, offset = idx * 200, size = 190, line = idx)
    }
    val topMetrics = computeLazyScrollbarMetrics(
      totalItemsCount = 20,
      viewportStartOffset = 0,
      viewportEndOffset = 1000,
      visibleItems = topVisible,
      mainAxisItemSpacing = 10,
    )
    assertTrue(topMetrics.canScroll)
    assertEquals(0f, topMetrics.scrollFraction, 0.001f)
    assertTrue(topMetrics.thumbFraction in 0.1f..0.4f)

    // At bottom of a 3-column grid (last row ends cleanly at viewportEndOffset)
    val bottomGridVisible = listOf(
      LazyItemMetrics(index = 12, offset = 0, size = 180, line = 6),
      LazyItemMetrics(index = 13, offset = 0, size = 180, line = 6),
      LazyItemMetrics(index = 14, offset = 0, size = 180, line = 6),
      LazyItemMetrics(index = 15, offset = 190, size = 180, line = 7),
      LazyItemMetrics(index = 16, offset = 190, size = 180, line = 7),
      LazyItemMetrics(index = 17, offset = 190, size = 180, line = 7),
    )
    val bottomMetrics = computeLazyScrollbarMetrics(
      totalItemsCount = 18,
      viewportStartOffset = 0,
      viewportEndOffset = 370,
      visibleItems = bottomGridVisible,
      mainAxisItemSpacing = 10,
    )
    assertTrue(bottomMetrics.canScroll)
    assertEquals(1f, bottomMetrics.scrollFraction, 0.001f)
  }

  @Test
  fun thumbGeometryClampsMinMaxHeightAndComputesOffset() {
    // Very tiny thumbFraction clamps to minThumbHeightPx (108px)
    val clampedMin = computeThumbGeometryPx(
      trackHeightPx = 1000f,
      thumbFraction = 0.02f,
      scrollFraction = 0.5f,
      minThumbHeightPx = 108f,
    )
    assertEquals(108f, clampedMin.thumbHeightPx, 0.01f)
    assertEquals((1000f - 108f) * 0.5f, clampedMin.thumbOffsetYPx, 0.01f)

    // Large thumbFraction clamps to 85% of track
    val clampedMax = computeThumbGeometryPx(
      trackHeightPx = 1000f,
      thumbFraction = 0.98f,
      scrollFraction = 1f,
      minThumbHeightPx = 108f,
      maxThumbHeightFraction = 0.85f,
    )
    assertEquals(850f, clampedMax.thumbHeightPx, 0.01f)
    assertEquals(150f, clampedMax.thumbOffsetYPx, 0.01f)
  }

  @Test
  fun dragMappingClampsOffsetsAndTargetIndices() {
    assertEquals(0f, dragYToScrollFraction(dragY = -50f, trackHeightPx = 1000f, thumbHeightPx = 100f), 0.001f)
    assertEquals(0f, dragYToScrollFraction(dragY = 50f, trackHeightPx = 1000f, thumbHeightPx = 100f), 0.001f)
    assertEquals(0.5f, dragYToScrollFraction(dragY = 500f, trackHeightPx = 1000f, thumbHeightPx = 100f), 0.001f)
    assertEquals(1f, dragYToScrollFraction(dragY = 950f, trackHeightPx = 1000f, thumbHeightPx = 100f), 0.001f)
    assertEquals(1f, dragYToScrollFraction(dragY = 1200f, trackHeightPx = 1000f, thumbHeightPx = 100f), 0.001f)

    assertEquals(0, scrollFractionToScrollOffset(fraction = -0.2f, maxValue = 500))
    assertEquals(250, scrollFractionToScrollOffset(fraction = 0.5f, maxValue = 500))
    assertEquals(500, scrollFractionToScrollOffset(fraction = 1.5f, maxValue = 500))
    assertEquals(0, scrollFractionToScrollOffset(fraction = 0.5f, maxValue = 0))

    assertEquals(0, scrollFractionToLazyTargetIndex(fraction = 0.5f, totalItemsCount = 0))
    assertEquals(0, scrollFractionToLazyTargetIndex(fraction = 0.5f, totalItemsCount = 1))
    assertEquals(0, scrollFractionToLazyTargetIndex(fraction = 0f, totalItemsCount = 50))
    assertEquals(49, scrollFractionToLazyTargetIndex(fraction = 1f, totalItemsCount = 50))
    assertEquals(25, scrollFractionToLazyTargetIndex(fraction = 0.5f, totalItemsCount = 51))
  }
}
