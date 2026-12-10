package com.aexdeck.client.presentation.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.aexdeck.client.presentation.theme.AexDeckColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val SCROLLBAR_FADE_IN_MS = 150
private const val SCROLLBAR_HIDE_DELAY_MS = 1_200L
private const val SCROLLBAR_FADE_OUT_MS = 400
private val SCROLLBAR_HIT_WIDTH = 16.dp
private val SCROLLBAR_IDLE_WIDTH = 4.dp
private val SCROLLBAR_DRAG_WIDTH = 6.dp
private val SCROLLBAR_MIN_THUMB_HEIGHT = 36.dp

data class ScrollbarMetrics(
  val canScroll: Boolean,
  val thumbFraction: Float,
  val scrollFraction: Float,
)

data class LazyItemMetrics(
  val index: Int,
  val offset: Int,
  val size: Int,
  val line: Int = index,
)

data class ThumbGeometryPx(
  val thumbHeightPx: Float,
  val thumbOffsetYPx: Float,
)

fun computeScrollStateMetrics(
  value: Int,
  maxValue: Int,
  viewportSize: Int,
): ScrollbarMetrics {
  if (maxValue <= 0 || maxValue == Int.MAX_VALUE || viewportSize <= 0) {
    return ScrollbarMetrics(canScroll = false, thumbFraction = 1f, scrollFraction = 0f)
  }
  val clampedValue = value.coerceIn(0, maxValue)
  val totalContentSize = viewportSize.toFloat() + maxValue.toFloat()
  val thumbFraction = (viewportSize.toFloat() / totalContentSize).coerceIn(0.05f, 1f)
  val scrollFraction = (clampedValue.toFloat() / maxValue.toFloat()).coerceIn(0f, 1f)
  return ScrollbarMetrics(
    canScroll = true,
    thumbFraction = thumbFraction,
    scrollFraction = scrollFraction,
  )
}

fun computeLazyScrollbarMetrics(
  totalItemsCount: Int,
  viewportStartOffset: Int,
  viewportEndOffset: Int,
  visibleItems: List<LazyItemMetrics>,
  mainAxisItemSpacing: Int = 0,
): ScrollbarMetrics {
  val viewportHeight = (viewportEndOffset - viewportStartOffset).coerceAtLeast(0)
  if (totalItemsCount <= 0 || visibleItems.isEmpty() || viewportHeight <= 0) {
    return ScrollbarMetrics(canScroll = false, thumbFraction = 1f, scrollFraction = 0f)
  }

  val groupedLines = linkedMapOf<Int, MutableList<LazyItemMetrics>>()
  for (item in visibleItems) {
    groupedLines.getOrPut(item.line) { mutableListOf() }.add(item)
  }

  var firstLineOffset = Int.MAX_VALUE
  var lastLineEnd = Int.MIN_VALUE
  var lineSizeSum = 0f
  for ((_, itemsInLine) in groupedLines) {
    var lineStart = Int.MAX_VALUE
    var lineEnd = Int.MIN_VALUE
    var lineMaxSize = 0
    for (item in itemsInLine) {
      if (item.offset < lineStart) lineStart = item.offset
      val end = item.offset + item.size
      if (end > lineEnd) lineEnd = end
      if (item.size > lineMaxSize) lineMaxSize = item.size
    }
    if (lineStart < firstLineOffset) firstLineOffset = lineStart
    if (lineEnd > lastLineEnd) lastLineEnd = lineEnd
    lineSizeSum += lineMaxSize.coerceAtLeast(1)
  }

  val visibleLineCount = groupedLines.size.coerceAtLeast(1)
  val firstVisibleIndex = visibleItems.minOf { it.index }.coerceAtLeast(0)
  val lastVisibleIndex = visibleItems.maxOf { it.index }.coerceAtMost(totalItemsCount - 1)
  val beforeItems = firstVisibleIndex.coerceAtLeast(0)
  val afterItems = (totalItemsCount - 1 - lastVisibleIndex).coerceAtLeast(0)

  val aboveVisiblePx = (viewportStartOffset - firstLineOffset).coerceAtLeast(0).toFloat()
  val belowVisiblePx = (lastLineEnd - viewportEndOffset).coerceAtLeast(0).toFloat()

  if (beforeItems == 0 && afterItems == 0 && aboveVisiblePx <= 1f && belowVisiblePx <= 1f) {
    return ScrollbarMetrics(canScroll = false, thumbFraction = 1f, scrollFraction = 0f)
  }

  val avgLineSize = (lineSizeSum / visibleLineCount.toFloat()).coerceAtLeast(1f)
  val avgLineStep = avgLineSize + mainAxisItemSpacing.coerceAtLeast(0).toFloat()
  val avgItemsPerLine = (visibleItems.size.toFloat() / visibleLineCount.toFloat()).coerceAtLeast(1f)

  val estimatedBeforePx = (beforeItems / avgItemsPerLine) * avgLineStep + aboveVisiblePx
  val estimatedAfterPx = (afterItems / avgItemsPerLine) * avgLineStep + belowVisiblePx
  val totalScrollablePx = estimatedBeforePx + estimatedAfterPx

  if (totalScrollablePx <= 1f) {
    return ScrollbarMetrics(canScroll = false, thumbFraction = 1f, scrollFraction = 0f)
  }

  val scrollFraction = (estimatedBeforePx / totalScrollablePx).coerceIn(0f, 1f)
  val totalContentPx = viewportHeight.toFloat() + totalScrollablePx
  val thumbFraction = (viewportHeight.toFloat() / totalContentPx).coerceIn(0.05f, 1f)

  return ScrollbarMetrics(
    canScroll = true,
    thumbFraction = thumbFraction,
    scrollFraction = scrollFraction,
  )
}

fun computeThumbGeometryPx(
  trackHeightPx: Float,
  thumbFraction: Float,
  scrollFraction: Float,
  minThumbHeightPx: Float,
  maxThumbHeightFraction: Float = 0.85f,
): ThumbGeometryPx {
  if (trackHeightPx <= 0f) {
    return ThumbGeometryPx(thumbHeightPx = 0f, thumbOffsetYPx = 0f)
  }
  val maxThumbHeight = (trackHeightPx * maxThumbHeightFraction.coerceIn(0.1f, 1f)).coerceAtLeast(1f)
  val effectiveMin = minThumbHeightPx.coerceAtMost(maxThumbHeight)
  val thumbHeight = (trackHeightPx * thumbFraction.coerceIn(0f, 1f)).coerceIn(effectiveMin, maxThumbHeight)
  val travel = (trackHeightPx - thumbHeight).coerceAtLeast(0f)
  val offset = travel * scrollFraction.coerceIn(0f, 1f)
  return ThumbGeometryPx(thumbHeightPx = thumbHeight, thumbOffsetYPx = offset)
}

fun dragYToScrollFraction(
  dragY: Float,
  trackHeightPx: Float,
  thumbHeightPx: Float,
): Float {
  val travel = trackHeightPx - thumbHeightPx
  if (travel <= 0f) return 0f
  val centeredTop = dragY - (thumbHeightPx / 2f)
  return (centeredTop / travel).coerceIn(0f, 1f)
}

fun scrollFractionToScrollOffset(
  fraction: Float,
  maxValue: Int,
): Int {
  if (maxValue <= 0 || maxValue == Int.MAX_VALUE) return 0
  return (fraction.coerceIn(0f, 1f) * maxValue.toFloat()).roundToInt().coerceIn(0, maxValue)
}

fun scrollFractionToLazyTargetIndex(
  fraction: Float,
  totalItemsCount: Int,
): Int {
  if (totalItemsCount <= 1) return 0
  return (fraction.coerceIn(0f, 1f) * (totalItemsCount - 1).toFloat())
    .roundToInt()
    .coerceIn(0, totalItemsCount - 1)
}

@Composable
fun AexDeckScrollbarOverlay(
  scrollState: ScrollState,
  modifier: Modifier = Modifier,
  topPadding: Dp = 6.dp,
  bottomPadding: Dp = 6.dp,
  endPadding: Dp = 3.dp,
) {
  val coroutineScope = rememberCoroutineScope()
  var viewportHeightPx by remember { mutableIntStateOf(0) }

  val metrics by remember(scrollState) {
    derivedStateOf {
      computeScrollStateMetrics(
        value = scrollState.value,
        maxValue = scrollState.maxValue,
        viewportSize = viewportHeightPx,
      )
    }
  }

  AexDeckScrollbarTrack(
    metrics = metrics,
    isScrollInProgress = scrollState.isScrollInProgress,
    onDragFraction = { fraction ->
      val target = scrollFractionToScrollOffset(fraction, scrollState.maxValue)
      coroutineScope.launch {
        scrollState.scrollTo(target)
      }
    },
    onTrackHeightChanged = { viewportHeightPx = it },
    modifier = modifier,
    topPadding = topPadding,
    bottomPadding = bottomPadding,
    endPadding = endPadding,
  )
}

@Composable
fun AexDeckScrollbarOverlay(
  listState: LazyListState,
  modifier: Modifier = Modifier,
  topPadding: Dp = 6.dp,
  bottomPadding: Dp = 6.dp,
  endPadding: Dp = 3.dp,
) {
  val coroutineScope = rememberCoroutineScope()

  val metrics by remember(listState) {
    derivedStateOf {
      val info = listState.layoutInfo
      val visible = info.visibleItemsInfo.map { item ->
        LazyItemMetrics(
          index = item.index,
          offset = item.offset,
          size = item.size,
          line = item.index,
        )
      }
      computeLazyScrollbarMetrics(
        totalItemsCount = info.totalItemsCount,
        viewportStartOffset = info.viewportStartOffset,
        viewportEndOffset = info.viewportEndOffset,
        visibleItems = visible,
        mainAxisItemSpacing = info.mainAxisItemSpacing,
      )
    }
  }

  AexDeckScrollbarTrack(
    metrics = metrics,
    isScrollInProgress = listState.isScrollInProgress,
    onDragFraction = { fraction ->
      val total = listState.layoutInfo.totalItemsCount
      val targetIndex = scrollFractionToLazyTargetIndex(fraction, total)
      coroutineScope.launch {
        listState.scrollToItem(targetIndex)
      }
    },
    modifier = modifier,
    topPadding = topPadding,
    bottomPadding = bottomPadding,
    endPadding = endPadding,
  )
}

@Composable
fun AexDeckScrollbarOverlay(
  gridState: LazyGridState,
  modifier: Modifier = Modifier,
  topPadding: Dp = 6.dp,
  bottomPadding: Dp = 6.dp,
  endPadding: Dp = 3.dp,
) {
  val coroutineScope = rememberCoroutineScope()

  val metrics by remember(gridState) {
    derivedStateOf {
      val info = gridState.layoutInfo
      val visible = info.visibleItemsInfo.map { item ->
        LazyItemMetrics(
          index = item.index,
          offset = item.offset.y,
          size = item.size.height,
          line = if (item.row >= 0) item.row else item.index,
        )
      }
      computeLazyScrollbarMetrics(
        totalItemsCount = info.totalItemsCount,
        viewportStartOffset = info.viewportStartOffset,
        viewportEndOffset = info.viewportEndOffset,
        visibleItems = visible,
        mainAxisItemSpacing = info.mainAxisItemSpacing,
      )
    }
  }

  AexDeckScrollbarTrack(
    metrics = metrics,
    isScrollInProgress = gridState.isScrollInProgress,
    onDragFraction = { fraction ->
      val total = gridState.layoutInfo.totalItemsCount
      val targetIndex = scrollFractionToLazyTargetIndex(fraction, total)
      coroutineScope.launch {
        gridState.scrollToItem(targetIndex)
      }
    },
    modifier = modifier,
    topPadding = topPadding,
    bottomPadding = bottomPadding,
    endPadding = endPadding,
  )
}

@Composable
private fun AexDeckScrollbarTrack(
  metrics: ScrollbarMetrics,
  isScrollInProgress: Boolean,
  onDragFraction: (Float) -> Unit,
  modifier: Modifier = Modifier,
  topPadding: Dp = 6.dp,
  bottomPadding: Dp = 6.dp,
  endPadding: Dp = 3.dp,
  onTrackHeightChanged: (Int) -> Unit = {},
) {
  val density = LocalDensity.current
  val haptics = LocalHapticFeedback.current

  var trackHeightPx by remember { mutableFloatStateOf(0f) }
  var isDragging by remember { mutableStateOf(false) }
  var dragFraction by remember { mutableFloatStateOf(0f) }
  var isVisible by remember { mutableStateOf(false) }
  var interactionPulse by remember { mutableIntStateOf(0) }

  LaunchedEffect(isScrollInProgress, isDragging, metrics.canScroll, interactionPulse) {
    if (!metrics.canScroll) {
      isDragging = false
      isVisible = false
      return@LaunchedEffect
    }
    if (isScrollInProgress || isDragging) {
      isVisible = true
    } else if (isVisible) {
      delay(SCROLLBAR_HIDE_DELAY_MS)
      isVisible = false
    }
  }

  val alpha by animateFloatAsState(
    targetValue = if (metrics.canScroll && isVisible) 1f else 0f,
    animationSpec = tween(
      durationMillis = if (isVisible) SCROLLBAR_FADE_IN_MS else SCROLLBAR_FADE_OUT_MS,
    ),
    label = "aexDeckScrollbarAlpha",
  )

  val thumbWidth by animateDpAsState(
    targetValue = if (isDragging) SCROLLBAR_DRAG_WIDTH else SCROLLBAR_IDLE_WIDTH,
    animationSpec = tween(durationMillis = 120),
    label = "aexDeckScrollbarThumbWidth",
  )

  val thumbColor by animateColorAsState(
    targetValue = if (isDragging) {
      AexDeckColors.UbuntuCoral.copy(alpha = 0.90f)
    } else {
      AexDeckColors.TextMuted.copy(alpha = 0.55f)
    },
    animationSpec = tween(durationMillis = 120),
    label = "aexDeckScrollbarThumbColor",
  )

  val minThumbPx = with(density) { SCROLLBAR_MIN_THUMB_HEIGHT.toPx() }
  val displayedScrollFraction = if (isDragging) dragFraction else metrics.scrollFraction
  val geometry = computeThumbGeometryPx(
    trackHeightPx = trackHeightPx,
    thumbFraction = metrics.thumbFraction,
    scrollFraction = displayedScrollFraction,
    minThumbHeightPx = minThumbPx,
  )

  val dragModifier = if (metrics.canScroll) {
    Modifier
      .pointerInput(metrics.canScroll, trackHeightPx, geometry.thumbHeightPx) {
        detectTapGestures { offset ->
          val fraction = dragYToScrollFraction(offset.y, trackHeightPx, geometry.thumbHeightPx)
          dragFraction = fraction
          isVisible = true
          interactionPulse++
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onDragFraction(fraction)
        }
      }
      .pointerInput(metrics.canScroll, trackHeightPx, geometry.thumbHeightPx) {
        detectVerticalDragGestures(
          onDragStart = { startOffset ->
            isDragging = true
            isVisible = true
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            val fraction = dragYToScrollFraction(startOffset.y, trackHeightPx, geometry.thumbHeightPx)
            dragFraction = fraction
            onDragFraction(fraction)
          },
          onDragEnd = {
            isDragging = false
          },
          onDragCancel = {
            isDragging = false
          },
          onVerticalDrag = { change, _ ->
            change.consume()
            val fraction = dragYToScrollFraction(change.position.y, trackHeightPx, geometry.thumbHeightPx)
            dragFraction = fraction
            onDragFraction(fraction)
          },
        )
      }
  } else {
    Modifier
  }

  Box(
    modifier = modifier
      .fillMaxHeight()
      .width(SCROLLBAR_HIT_WIDTH)
      .padding(top = topPadding, bottom = bottomPadding, end = endPadding)
      .onSizeChanged { size ->
        trackHeightPx = size.height.toFloat()
        onTrackHeightChanged(size.height)
      }
      .then(dragModifier),
    contentAlignment = Alignment.TopEnd,
  ) {
    if (metrics.canScroll && alpha > 0.005f && geometry.thumbHeightPx > 0f) {
      val thumbHeightDp = with(density) { geometry.thumbHeightPx.toDp() }
      Box(
        modifier = Modifier
          .offset { IntOffset(x = 0, y = geometry.thumbOffsetYPx.roundToInt()) }
          .width(thumbWidth)
          .height(thumbHeightDp)
          .alpha(alpha)
          .clip(CircleShape)
          .background(thumbColor),
      )
    }
  }
}
