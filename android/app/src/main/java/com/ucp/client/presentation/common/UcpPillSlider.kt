package com.ucp.client.presentation.common

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.ucp.client.presentation.theme.UbuntuMonoFontFamily
import com.ucp.client.presentation.theme.UcpColors

/**
 * Unified thick tactile horizontal pill-slider shared across Dashboard Volume, Display Brightness,
 * Night Light Color Temperature, Microphone Gain, and Audio Studio App Mixer.
 * Supports instant tap-to-set and zero-lag horizontal dragging without conflicting with vertical
 * screen scrolling.
 */
@Composable
fun UcpTactilePillSlider(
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
  trackColor: Color = UcpColors.SlateBg.copy(alpha = 0.88f),
  activeColors: List<Color> = listOf(
    UcpColors.AccentBlue.copy(alpha = 0.88f),
    UcpColors.AccentSky,
  ),
  onDragStateChanged: (Boolean) -> Unit = {},
) {
  val haptics = LocalHapticFeedback.current
  val minVal = valueRange.start
  val maxVal = valueRange.endInclusive.coerceAtLeast(minVal + 0.0001f)
  val span = maxVal - minVal

  var trackWidthPx by remember { mutableIntStateOf(0) }
  var isLocalDragging by remember { mutableStateOf(false) }
  var activeDragValue by remember { mutableFloatStateOf(value.coerceIn(minVal, maxVal)) }

  LaunchedEffect(value, isLocalDragging) {
    if (!isLocalDragging) {
      activeDragValue = value.coerceIn(minVal, maxVal)
    }
  }

  val clampedValue = value.coerceIn(minVal, maxVal)
  val targetFraction = if (enabled) ((clampedValue - minVal) / span).coerceIn(0f, 1f) else 0f
  val animatedFraction by animateFloatAsState(
    targetValue = targetFraction,
    animationSpec = spring(stiffness = 700f, dampingRatio = 0.9f),
    label = "ucpPillSliderFill",
  )
  val fillFraction = if (isLocalDragging) targetFraction else animatedFraction
  val shape = RoundedCornerShape(cornerRadius)

  fun pxToValue(xPx: Float): Float {
    if (trackWidthPx <= 0) return clampedValue
    val fraction = (xPx / trackWidthPx.toFloat()).coerceIn(0f, 1f)
    return (minVal + fraction * span).coerceIn(minVal, maxVal)
  }

  val gestureModifier = if (enabled) {
    Modifier
      .pointerInput(enabled, trackWidthPx, minVal, maxVal) {
        detectTapGestures { offset ->
          val next = pxToValue(offset.x)
          activeDragValue = next
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onValueChange(next)
          onValueChangeFinished(next)
        }
      }
      .pointerInput(enabled, trackWidthPx, minVal, maxVal) {
        detectHorizontalDragGestures(
          onDragStart = { startOffset ->
            isLocalDragging = true
            onDragStateChanged(true)
            val next = pxToValue(startOffset.x)
            activeDragValue = next
            onValueChange(next)
          },
          onHorizontalDrag = { change, _ ->
            change.consume()
            val next = pxToValue(change.position.x)
            activeDragValue = next
            onValueChange(next)
          },
          onDragEnd = {
            val committed = activeDragValue
            isLocalDragging = false
            onDragStateChanged(false)
            onValueChangeFinished(committed)
          },
          onDragCancel = {
            val committed = activeDragValue
            isLocalDragging = false
            onDragStateChanged(false)
            onValueChangeFinished(committed)
          },
        )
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
          colors = listOf(UcpColors.SlateSurfaceHigh, UcpColors.SlateSurfaceHigh),
        )
      } else if (activeColors.size >= 2) {
        Brush.horizontalGradient(colors = activeColors)
      } else {
        val single = activeColors.firstOrNull() ?: UcpColors.AccentBlue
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
              !enabled -> UcpColors.TextMuted
              isMuted -> UcpColors.TextSecondary
              fillFraction > 0.72f -> Color.White
              else -> UcpColors.TextPrimary
            },
            maxLines = 1,
          )
        }
      }
    }
  }
}
