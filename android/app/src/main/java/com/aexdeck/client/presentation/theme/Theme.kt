package com.aexdeck.client.presentation.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.aexdeck.client.R

object AexDeckColors {
  val SlateBg = Color(0xFF0D1017)
  val SlateSurface = Color(0xFF151A24)
  val SlateSurfaceHigh = Color(0xFF1D2433)
  val SlateBorder = Color(0xFF283142)
  // Soft Periwinkle / Sky Blue primary accents (alias names kept for cross-module stability)
  val AccentBlue = Color(0xFF4F8CFF)
  val AccentSky = Color(0xFF82B6FF)
  val UbuntuOrange = AccentBlue
  val UbuntuCoral = AccentSky
  val EmeraldConnected = Color(0xFF10B981)
  val AmberPending = Color(0xFFF59E0B)
  val RoseError = Color(0xFFEF4444)
  val TextPrimary = Color(0xFFF3F5F9)
  val TextSecondary = Color(0xFF9AA5B8)
  val TextMuted = Color(0xFF6B768A)
}

val UbuntuFontFamily = FontFamily(
  Font(R.font.ubuntu_regular, FontWeight.Normal),
  Font(R.font.ubuntu_medium, FontWeight.Medium),
  Font(R.font.ubuntu_medium, FontWeight.SemiBold),
  Font(R.font.ubuntu_bold, FontWeight.Bold),
)

val UbuntuMonoFontFamily = FontFamily(
  Font(R.font.ubuntu_mono_regular, FontWeight.Normal),
  Font(R.font.ubuntu_mono_regular, FontWeight.Medium),
  Font(R.font.ubuntu_mono_regular, FontWeight.Bold),
)

private val AexDeckDarkColorScheme = darkColorScheme(
  primary = AexDeckColors.AccentBlue,
  onPrimary = Color.White,
  primaryContainer = Color(0xFF172742),
  onPrimaryContainer = AexDeckColors.AccentSky,
  secondary = AexDeckColors.AccentSky,
  onSecondary = Color(0xFF09162B),
  secondaryContainer = AexDeckColors.SlateSurfaceHigh,
  onSecondaryContainer = AexDeckColors.TextPrimary,
  tertiary = AexDeckColors.EmeraldConnected,
  onTertiary = Color(0xFF04261B),
  background = AexDeckColors.SlateBg,
  onBackground = AexDeckColors.TextPrimary,
  surface = AexDeckColors.SlateSurface,
  onSurface = AexDeckColors.TextPrimary,
  surfaceVariant = AexDeckColors.SlateSurfaceHigh,
  onSurfaceVariant = AexDeckColors.TextSecondary,
  outline = AexDeckColors.SlateBorder,
  outlineVariant = Color(0xFF202838),
  error = AexDeckColors.RoseError,
  onError = Color.White,
  errorContainer = Color(0xFF3B1519),
  onErrorContainer = Color(0xFFFCA5A5),
)

private val AexDeckTypography = Typography(
  headlineSmall = TextStyle(
    fontFamily = UbuntuFontFamily,
    fontWeight = FontWeight.Bold,
    fontSize = 22.sp,
    lineHeight = 28.sp,
    letterSpacing = (-0.2).sp,
  ),
  titleLarge = TextStyle(
    fontFamily = UbuntuFontFamily,
    fontWeight = FontWeight.Bold,
    fontSize = 20.sp,
    lineHeight = 26.sp,
    letterSpacing = (-0.2).sp,
  ),
  titleMedium = TextStyle(
    fontFamily = UbuntuFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 16.sp,
    lineHeight = 22.sp,
  ),
  titleSmall = TextStyle(
    fontFamily = UbuntuFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 14.sp,
    lineHeight = 20.sp,
  ),
  bodyMedium = TextStyle(
    fontFamily = UbuntuFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 14.sp,
    lineHeight = 20.sp,
  ),
  bodySmall = TextStyle(
    fontFamily = UbuntuFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 12.sp,
    lineHeight = 16.sp,
  ),
  labelLarge = TextStyle(
    fontFamily = UbuntuFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 14.sp,
    lineHeight = 18.sp,
  ),
  labelMedium = TextStyle(
    fontFamily = UbuntuFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 12.sp,
    lineHeight = 16.sp,
  ),
  labelSmall = TextStyle(
    fontFamily = UbuntuFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 11.sp,
    lineHeight = 14.sp,
    letterSpacing = 0.4.sp,
  ),
)

@Composable
fun AexDeckTheme(
  content: @Composable () -> Unit,
) {
  MaterialTheme(
    colorScheme = AexDeckDarkColorScheme,
    typography = AexDeckTypography,
    content = content,
  )
}
