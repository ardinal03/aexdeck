package com.aexdeck.client.presentation.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aexdeck.client.presentation.theme.UbuntuMonoFontFamily
import com.aexdeck.client.presentation.theme.AexDeckColors
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Shared local-drag & pending-commit state holder for stepped sliders backed by asynchronous
 * Ubuntu host state updates. Prevents stale or intermediate remote broadcasts from snapping the
 * slider back and forth during drag or immediately after release.
 */
@Stable
class AexDeckSteppedSliderState internal constructor(
  initialValue: Int,
  internal val minVal: Int,
  internal val maxVal: Int,
  private val step: Int,
) {
  var isDragging by mutableStateOf(false)
    internal set

  var position by mutableFloatStateOf(initialValue.coerceIn(minVal, maxVal).toFloat())
    internal set

  internal var lastEmitted: Int = snapValue(initialValue)
  internal var pendingCommit: Int? by mutableStateOf(null)

  val displayValue: Int
    get() = snapValue(position)

  fun snapValue(raw: Float): Int {
    val clamped = raw.coerceIn(minVal.toFloat(), maxVal.toFloat())
    if (step <= 1) return clamped.roundToInt().coerceIn(minVal, maxVal)
    val offset = ((clamped - minVal) / step.toFloat()).roundToInt() * step
    return (minVal + offset).coerceIn(minVal, maxVal)
  }

  fun snapValue(raw: Int): Int = snapValue(raw.toFloat())

  fun onDragStateChanged(dragging: Boolean) {
    if (dragging) {
      pendingCommit = null
    }
    isDragging = dragging
  }

  fun onRawValueChange(
    raw: Float,
    onStepChange: (Int) -> Unit,
  ) {
    val clamped = raw.coerceIn(minVal.toFloat(), maxVal.toFloat())
    val snapped = snapValue(clamped)
    val wasDragging = isDragging
    position = if (wasDragging) clamped else snapped.toFloat()
    if (!wasDragging || snapped != lastEmitted) {
      lastEmitted = snapped
      onStepChange(snapped)
    }
  }

  fun onRawValueChangeFinished(
    raw: Float,
    onStepChange: (Int) -> Unit,
    onStepFinished: (Int) -> Unit,
  ) {
    val finalValue = snapValue(raw)
    position = finalValue.toFloat()
    if (finalValue != lastEmitted) {
      lastEmitted = finalValue
      onStepChange(finalValue)
    }
    pendingCommit = finalValue
    isDragging = false
    onStepFinished(finalValue)
  }

  fun clearPending() {
    isDragging = false
    pendingCommit = null
  }

  fun syncRemote(remoteValue: Int) {
    if (isDragging) return
    val clamped = remoteValue.coerceIn(minVal, maxVal)
    val pending = pendingCommit
    if (pending == null) {
      position = clamped.toFloat()
      lastEmitted = snapValue(clamped)
    } else if (clamped == pending) {
      pendingCommit = null
      position = clamped.toFloat()
      lastEmitted = clamped
    }
  }

  fun expirePending(expectedPending: Int, remoteValue: Int) {
    if (!isDragging && pendingCommit == expectedPending) {
      val clamped = remoteValue.coerceIn(minVal, maxVal)
      pendingCommit = null
      position = clamped.toFloat()
      lastEmitted = snapValue(clamped)
    }
  }
}

@Composable
fun rememberAexDeckSteppedSliderState(
  remoteValue: Int,
  valueRange: ClosedFloatingPointRange<Float> = 0f..100f,
  step: Int = 1,
  enabled: Boolean = true,
  resetKey: Any? = Unit,
  confirmTimeoutMs: Long = 800L,
): AexDeckSteppedSliderState {
  val minVal = valueRange.start.roundToInt()
  val maxVal = valueRange.endInclusive.roundToInt().coerceAtLeast(minVal)
  val clampedRemote = remoteValue.coerceIn(minVal, maxVal)
  val latestRemote by rememberUpdatedState(clampedRemote)

  val state = remember(resetKey, minVal, maxVal, step) {
    AexDeckSteppedSliderState(
      initialValue = clampedRemote,
      minVal = minVal,
      maxVal = maxVal,
      step = step.coerceAtLeast(1),
    )
  }

  LaunchedEffect(state, enabled) {
    if (!enabled) {
      state.clearPending()
    }
  }

  LaunchedEffect(state, state.pendingCommit, confirmTimeoutMs) {
    val pending = state.pendingCommit ?: return@LaunchedEffect
    delay(confirmTimeoutMs)
    state.expirePending(expectedPending = pending, remoteValue = latestRemote)
  }

  LaunchedEffect(state, clampedRemote, state.isDragging, state.pendingCommit) {
    state.syncRemote(clampedRemote)
  }

  return state
}

/**
 * Unified thick tactile horizontal pill-slider shared across Dashboard Volume, Display Brightness,
 * Night Light Color Temperature, Microphone Gain, and Audio Studio App Mixer.
 * Supports instant tap-to-set and zero-lag horizontal dragging without conflicting with vertical
 * screen scrolling.
 */
@Composable
fun AexDeckTactilePillSlider(
  value: Float,
  valueRange: ClosedFloatingPointRange<Float> = 0f..100f,
  valueLabel: String,
  onValueChange: (Float) -> Unit,
  onValueChangeFinished: (Float) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  isMuted: Boolean = false,
  height: Dp = 48.dp,
  cornerRadius: Dp = 15.dp,
  trackColor: Color = AexDeckColors.SlateBg.copy(alpha = 0.88f),
  activeColors: List<Color> = listOf(
    AexDeckColors.AccentBlue.copy(alpha = 0.88f),
    AexDeckColors.AccentSky,
  ),
  onDragStateChanged: (Boolean) -> Unit = {},
) {
  val haptics = LocalHapticFeedback.current
  val minVal = valueRange.start
  val maxVal = valueRange.endInclusive.coerceAtLeast(minVal + 0.0001f)
  val span = maxVal - minVal

  var trackWidthPx by remember { mutableIntStateOf(0) }
  var isLocalDragging by remember { mutableStateOf(false) }
  var dragFraction by remember { mutableFloatStateOf(0f) }
  var activeDragValue by remember { mutableFloatStateOf(value.coerceIn(minVal, maxVal)) }
  var snapOnNextIdle by remember { mutableStateOf(false) }

  val currentTrackWidthPx by rememberUpdatedState(trackWidthPx)
  val currentOnValueChange by rememberUpdatedState(onValueChange)
  val currentOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)
  val currentOnDragStateChanged by rememberUpdatedState(onDragStateChanged)

  val clampedValue = value.coerceIn(minVal, maxVal)
  val targetFraction = if (enabled) ((clampedValue - minVal) / span).coerceIn(0f, 1f) else 0f

  val settledAnimatable = remember { Animatable(targetFraction) }

  LaunchedEffect(enabled) {
    if (!enabled) {
      isLocalDragging = false
      snapOnNextIdle = false
    }
  }

  LaunchedEffect(targetFraction, isLocalDragging, enabled) {
    if (!isLocalDragging) {
      activeDragValue = clampedValue
      if (snapOnNextIdle || !enabled) {
        settledAnimatable.snapTo(targetFraction)
        snapOnNextIdle = false
      } else {
        settledAnimatable.animateTo(
          targetValue = targetFraction,
          animationSpec = spring(stiffness = 700f, dampingRatio = 0.9f),
        )
      }
    }
  }

  val fillFraction = if (isLocalDragging || snapOnNextIdle) {
    dragFraction
  } else {
    settledAnimatable.value
  }
  val shape = RoundedCornerShape(cornerRadius)

  val gestureModifier = if (enabled) {
    Modifier.pointerInput(enabled, minVal, maxVal) {
      awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val widthPx = currentTrackWidthPx
        if (widthPx <= 0) return@awaitEachGesture

        val touchSlop = viewConfiguration.touchSlop
        val pointerId = down.id
        val downPos = down.position
        var dragStarted = false
        var dragFinished = false
        var cancelledByScroll = false

        try {
          while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == pointerId } ?: break

            if (!change.pressed) {
              if (!dragStarted && !cancelledByScroll && !change.isConsumed) {
                val tapWidth = currentTrackWidthPx.coerceAtLeast(1)
                val tapFraction = (change.position.x / tapWidth.toFloat()).coerceIn(0f, 1f)
                val tapValue = (minVal + tapFraction * span).coerceIn(minVal, maxVal)
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                currentOnValueChange(tapValue)
                currentOnValueChangeFinished(tapValue)
              }
              break
            }

            if (!dragStarted) {
              if (change.isConsumed) {
                cancelledByScroll = true
                break
              }
              val dx = change.position.x - downPos.x
              val dy = change.position.y - downPos.y
              if (abs(dy) > touchSlop && abs(dy) > abs(dx)) {
                cancelledByScroll = true
                break
              }
              if (abs(dx) > touchSlop || (abs(dx) >= abs(dy) && hypot(dx, dy) > touchSlop)) {
                dragStarted = true
                change.consume()
                val activeWidth = currentTrackWidthPx.coerceAtLeast(1)
                val fraction = (change.position.x / activeWidth.toFloat()).coerceIn(0f, 1f)
                val next = (minVal + fraction * span).coerceIn(minVal, maxVal)
                dragFraction = fraction
                activeDragValue = next
                snapOnNextIdle = true
                isLocalDragging = true
                currentOnDragStateChanged(true)
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                currentOnValueChange(next)
              }
            } else {
              change.consume()
              val activeWidth = currentTrackWidthPx.coerceAtLeast(1)
              val fraction = (change.position.x / activeWidth.toFloat()).coerceIn(0f, 1f)
              val next = (minVal + fraction * span).coerceIn(minVal, maxVal)
              dragFraction = fraction
              activeDragValue = next
              currentOnValueChange(next)
            }
          }

          if (dragStarted) {
            dragFinished = true
            val committed = activeDragValue
            isLocalDragging = false
            currentOnDragStateChanged(false)
            currentOnValueChangeFinished(committed)
          }
        } finally {
          if (dragStarted && !dragFinished) {
            isLocalDragging = false
            currentOnDragStateChanged(false)
            currentOnValueChangeFinished(activeDragValue)
          }
        }
      }
    }
  } else {
    Modifier
  }

  Box(
    modifier = modifier
      .height(height)
      .clip(shape)
      .background(trackColor)
      .onSizeChanged { trackWidthPx = it.width }
      .then(gestureModifier),
  ) {
    if (fillFraction > 0.005f) {
      val fillBrush = if (isMuted) {
        Brush.horizontalGradient(
          colors = listOf(AexDeckColors.SlateSurfaceHigh, AexDeckColors.SlateSurfaceHigh),
        )
      } else if (activeColors.size >= 2) {
        Brush.horizontalGradient(colors = activeColors)
      } else {
        val single = activeColors.firstOrNull() ?: AexDeckColors.AccentBlue
        Brush.horizontalGradient(colors = listOf(single, single))
      }

      Box(
        modifier = Modifier
          .fillMaxHeight()
          .fillMaxWidth(fraction = fillFraction.coerceIn(0f, 1f))
          .background(fillBrush),
      ) {
        if (fillFraction >= 0.12f && !isMuted) {
          Box(
            modifier = Modifier
              .align(Alignment.CenterEnd)
              .padding(end = 6.dp)
              .width(3.dp)
              .height((height * 0.38f).coerceIn(14.dp, 20.dp))
              .clip(CircleShape)
              .background(Color.White.copy(alpha = if (isLocalDragging) 0.92f else 0.55f)),
          )
        }
      }
    }

    if (valueLabel.isNotBlank()) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .padding(horizontal = 11.dp),
        contentAlignment = Alignment.CenterEnd,
      ) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
              if (fillFraction > 0.72f && !isMuted && enabled) {
                Color.Black.copy(alpha = 0.28f)
              } else {
                Color.Transparent
              },
            )
            .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
          Text(
            text = valueLabel,
            style = MaterialTheme.typography.labelMedium.copy(
              fontFamily = UbuntuMonoFontFamily,
              fontWeight = FontWeight.Bold,
              letterSpacing = 0.35.sp,
            ),
            color = when {
              !enabled -> AexDeckColors.TextMuted
              isMuted -> AexDeckColors.TextSecondary
              fillFraction > 0.72f -> Color.White
              else -> AexDeckColors.TextPrimary
            },
            maxLines = 1,
          )
        }
      }
    }
  }
}
