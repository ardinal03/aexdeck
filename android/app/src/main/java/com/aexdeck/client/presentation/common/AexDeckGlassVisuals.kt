package com.aexdeck.client.presentation.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.aexdeck.client.presentation.theme.AexDeckColors

/**
 * Clean dark atmospheric backdrop for connected screens (Dashboard, Display, Audio, Apps).
 * Renders soft periwinkle-blue and deep-indigo radial ambient glows cached via drawWithCache
 * (zero lines, zero per-frame allocations, 120fps scroll).
 */
fun Modifier.aexDeckAmbientBackdrop(
  primaryGlow: Color = AexDeckColors.AccentBlue,
  secondaryGlow: Color = AexDeckColors.AccentSky,
): Modifier = this.drawWithCache {
  val w = size.width
  val h = size.height
  val maxDim = maxOf(w, h).coerceAtLeast(1f)

  val topRightGlow = Brush.radialGradient(
    colors = listOf(
      primaryGlow.copy(alpha = 0.18f),
      primaryGlow.copy(alpha = 0.06f),
      Color.Transparent,
    ),
    center = Offset(w * 0.82f, h * 0.12f),
    radius = maxDim * 0.58f,
  )

  val midLeftGlow = Brush.radialGradient(
    colors = listOf(
      secondaryGlow.copy(alpha = 0.11f),
      secondaryGlow.copy(alpha = 0.03f),
      Color.Transparent,
    ),
    center = Offset(w * 0.14f, h * 0.48f),
    radius = maxDim * 0.50f,
  )

  val bottomRightGlow = Brush.radialGradient(
    colors = listOf(
      Color(0xFF2A4D9B).copy(alpha = 0.10f),
      Color(0xFF2A4D9B).copy(alpha = 0.025f),
      Color.Transparent,
    ),
    center = Offset(w * 0.86f, h * 0.86f),
    radius = maxDim * 0.46f,
  )

  onDrawBehind {
    drawRect(color = AexDeckColors.SlateBg)
    drawRect(brush = topRightGlow)
    drawRect(brush = midLeftGlow)
    drawRect(brush = bottomRightGlow)
  }
}

/**
 * Balanced subtle dark frosted glassmorphism surface for primary/hero cards.
 * Intentionally restrained (alpha ~0.68..0.74) with a delicate top-left specular rim border so it
 * pairs cleanly alongside simple non-glass tonal tiles without visual clutter.
 */
fun Modifier.aexDeckGlassSurface(
  shape: Shape = RoundedCornerShape(22.dp),
  accentTint: Color? = null,
  borderColor: Color? = null,
  surfaceAlpha: Float = 0.70f,
): Modifier {
  val topAlpha = surfaceAlpha.coerceIn(0.45f, 0.88f)
  val bottomAlpha = (topAlpha + 0.05f).coerceAtMost(0.92f)

  val baseGlassBrush = Brush.linearGradient(
    colors = listOf(
      AexDeckColors.SlateSurfaceHigh.copy(alpha = topAlpha),
      AexDeckColors.SlateSurface.copy(alpha = bottomAlpha),
    ),
  )

  val sheenBrush = Brush.linearGradient(
    colors = listOf(
      Color.White.copy(alpha = 0.065f),
      Color.White.copy(alpha = 0.015f),
      Color.Transparent,
    ),
  )

  val rimBrush = if (borderColor != null) {
    Brush.linearGradient(
      colors = listOf(
        borderColor.copy(alpha = 0.55f),
        borderColor.copy(alpha = 0.24f),
        borderColor.copy(alpha = 0.14f),
      ),
    )
  } else {
    Brush.linearGradient(
      colors = listOf(
        Color.White.copy(alpha = 0.16f),
        AexDeckColors.AccentSky.copy(alpha = 0.09f),
        Color.White.copy(alpha = 0.04f),
      ),
    )
  }

  val tintedModifier = if (accentTint != null) {
    Modifier.background(
      Brush.linearGradient(
        colors = listOf(
          accentTint.copy(alpha = 0.14f),
          accentTint.copy(alpha = 0.04f),
          Color.Transparent,
        ),
      ),
    )
  } else {
    Modifier
  }

  return this
    .clip(shape)
    .background(baseGlassBrush)
    .then(tintedModifier)
    .background(sheenBrush)
    .border(width = 1.dp, brush = rimBrush, shape = shape)
}
