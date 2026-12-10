package com.aexdeck.client.presentation.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aexdeck.client.presentation.theme.AexDeckColors
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

@Composable
fun AexDeckFloatingBannerHost(
  banner: InAppBanner?,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var lastRenderedBanner by remember { mutableStateOf(banner) }
  if (banner != null) {
    lastRenderedBanner = banner
  }

  AnimatedVisibility(
    visible = banner != null,
    modifier = modifier,
    enter = fadeIn(animationSpec = tween(durationMillis = 180)) +
      slideInVertically(animationSpec = tween(durationMillis = 200)) { it / 2 },
    exit = fadeOut(animationSpec = tween(durationMillis = 160)) +
      slideOutVertically(animationSpec = tween(durationMillis = 180)) { it / 2 },
  ) {
    lastRenderedBanner?.let { activeBanner ->
      FloatingBannerPill(
        banner = activeBanner,
        onDismiss = onDismiss,
      )
    }
  }
}

@Composable
private fun FloatingBannerPill(
  banner: InAppBanner,
  onDismiss: () -> Unit,
) {
  val coroutineScope = rememberCoroutineScope()
  val currentOnDismiss by rememberUpdatedState(onDismiss)
  val density = LocalDensity.current
  val dismissThresholdPx = with(density) { 48.dp.toPx() }
  val dismissVelocityThresholdPx = with(density) { 600.dp.toPx() }
  val targetHorizontalDismissPx = with(density) { 500.dp.toPx() }
  val targetVerticalDismissPx = with(density) { 200.dp.toPx() }

  val offsetX = remember { Animatable(0f) }
  val offsetY = remember { Animatable(0f) }
  var isDismissing by remember { mutableStateOf(false) }

  LaunchedEffect(banner.id) {
    offsetX.snapTo(0f)
    offsetY.snapTo(0f)
    isDismissing = false
  }

  val shape = RoundedCornerShape(14.dp)
  val backgroundColor = when (banner.severity) {
    BannerSeverity.SUCCESS -> AexDeckColors.SlateSurfaceHigh
    BannerSeverity.INFO -> AexDeckColors.SlateSurfaceHigh
    BannerSeverity.ERROR -> AexDeckColors.RoseError.copy(alpha = 0.16f).compositeOver(AexDeckColors.SlateSurface)
  }
  val borderColor = when (banner.severity) {
    BannerSeverity.SUCCESS -> AexDeckColors.EmeraldConnected.copy(alpha = 0.45f)
    BannerSeverity.INFO -> AexDeckColors.SlateBorder
    BannerSeverity.ERROR -> AexDeckColors.RoseError.copy(alpha = 0.55f)
  }

  val dragDistance = hypot(offsetX.value, offsetY.value)
  val dragAlpha = if (isDismissing) {
    (1f - (dragDistance / (dismissThresholdPx * 2.5f))).coerceIn(0f, 1f)
  } else {
    (1f - (dragDistance / (dismissThresholdPx * 3f))).coerceIn(0.35f, 1f)
  }

  Box(
    modifier = Modifier
      .widthIn(max = 520.dp)
      .fillMaxWidth()
      .semantics { liveRegion = LiveRegionMode.Polite }
      .pointerInput(banner.id) {
        var lockedHorizontal: Boolean? = null
        val velocityTracker = VelocityTracker()
        detectDragGestures(
          onDragStart = {
            if (isDismissing) return@detectDragGestures
            lockedHorizontal = null
            velocityTracker.resetTracking()
          },
          onDragCancel = {
            if (isDismissing) return@detectDragGestures
            coroutineScope.launch {
              launch { offsetX.animateTo(0f, animationSpec = spring()) }
              launch { offsetY.animateTo(0f, animationSpec = spring()) }
            }
          },
          onDragEnd = {
            if (isDismissing) return@detectDragGestures
            val velocity = velocityTracker.calculateVelocity()
            val isHorizontalDismiss = (lockedHorizontal == true && abs(velocity.x) >= dismissVelocityThresholdPx) ||
              (lockedHorizontal != false && abs(offsetX.value) >= dismissThresholdPx)
            val isVerticalDismiss = (lockedHorizontal == false && velocity.y >= dismissVelocityThresholdPx) ||
              (lockedHorizontal != true && offsetY.value >= dismissThresholdPx)
            val shouldDismiss = isHorizontalDismiss || isVerticalDismiss

            if (shouldDismiss) {
              isDismissing = true
              coroutineScope.launch {
                val targetX = when {
                  isHorizontalDismiss && offsetX.value >= 0f -> targetHorizontalDismissPx
                  isHorizontalDismiss && offsetX.value < 0f -> -targetHorizontalDismissPx
                  else -> offsetX.value
                }
                val targetY = when {
                  isVerticalDismiss -> targetVerticalDismissPx
                  else -> offsetY.value
                }
                val animX = launch { offsetX.animateTo(targetX, animationSpec = tween(durationMillis = 160)) }
                val animY = launch { offsetY.animateTo(targetY, animationSpec = tween(durationMillis = 160)) }
                animX.join()
                animY.join()
                currentOnDismiss()
              }
            } else {
              coroutineScope.launch {
                launch { offsetX.animateTo(0f, animationSpec = spring()) }
                launch { offsetY.animateTo(0f, animationSpec = spring()) }
              }
            }
          },
          onDrag = { change, dragAmount ->
            if (isDismissing) return@detectDragGestures
            change.consume()
            velocityTracker.addPosition(change.uptimeMillis, change.position)
            if (lockedHorizontal == null) {
              lockedHorizontal = abs(dragAmount.x) >= abs(dragAmount.y)
            }
            coroutineScope.launch {
              if (lockedHorizontal == true) {
                offsetX.snapTo(offsetX.value + dragAmount.x)
              } else {
                offsetY.snapTo((offsetY.value + dragAmount.y).coerceAtLeast(0f))
              }
            }
          },
        )
      }
      .graphicsLayer {
        translationX = offsetX.value
        translationY = offsetY.value
        alpha = dragAlpha
      },
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .shadow(elevation = 8.dp, shape = shape, clip = false)
        .clip(shape)
        .background(backgroundColor)
        .border(width = 1.dp, color = borderColor, shape = shape)
        .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      when (banner.severity) {
        BannerSeverity.SUCCESS -> {
          Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = AexDeckColors.EmeraldConnected,
            modifier = Modifier.size(16.dp),
          )
        }
        BannerSeverity.INFO -> {
          Box(
            modifier = Modifier
              .size(8.dp)
              .clip(CircleShape)
              .background(AexDeckColors.UbuntuCoral),
          )
        }
        BannerSeverity.ERROR -> {
          Icon(
            imageVector = Icons.Rounded.WarningAmber,
            contentDescription = null,
            tint = AexDeckColors.RoseError,
            modifier = Modifier.size(16.dp),
          )
        }
      }

      Text(
        text = banner.message,
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextPrimary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )

      Box(
        modifier = Modifier
          .size(32.dp)
          .clip(CircleShape)
          .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.Close,
          contentDescription = "Dismiss notification",
          tint = AexDeckColors.TextSecondary,
          modifier = Modifier.size(16.dp),
        )
      }
    }
  }
}
