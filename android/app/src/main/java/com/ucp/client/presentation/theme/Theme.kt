package com.ucp.client.presentation.theme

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
import com.ucp.client.R

object UcpColors {
  val SlateBg = Color(0xFF0F1115)
  val SlateSurface = Color(0xFF171A21)
  val SlateSurfaceHigh = Color(0xFF1F242E)
  val SlateBorder = Color(0xFF2A303D)
  val UbuntuOrange = Color(0xFFE95420)
  val UbuntuCoral = Color(0xFFFF6B35)
  val EmeraldConnected = Color(0xFF10B981)
  val AmberPending = Color(0xFFF59E0B)
  val RoseError = Color(0xFFEF4444)
  val TextPrimary = Color(0xFFF3F4F6)
  val TextSecondary = Color(0xFF9CA3AF)
  val TextMuted = Color(0xFF6B7280)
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

private val UcpDarkColorScheme = darkColorScheme(
  primary = UcpColors.UbuntuOrange,
  onPrimary = Color.White,
  primaryContainer = Color(0xFF3A1D14),
  onPrimaryContainer = UcpColors.UbuntuCoral,
  secondary = UcpColors.UbuntuCoral,
  onSecondary = Color.White,
  secondaryContainer = UcpColors.SlateSurfaceHigh,
  onSecondaryContainer = UcpColors.TextPrimary,
  tertiary = UcpColors.EmeraldConnected,
  onTertiary = Color(0xFF04261B),
  background = UcpColors.SlateBg,
  onBackground = UcpColors.TextPrimary,
  surface = UcpColors.SlateSurface,
  onSurface = UcpColors.TextPrimary,
  surfaceVariant = UcpColors.SlateSurfaceHigh,
  onSurfaceVariant = UcpColors.TextSecondary,
  outline = UcpColors.SlateBorder,
  outlineVariant = Color(0xFF222733),
  error = UcpColors.RoseError,
  onError = Color.White,
  errorContainer = Color(0xFF3B1519),
  onErrorContainer = Color(0xFFFCA5A5),
)

private val UcpTypography = Typography(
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
fun UcpTheme(
  content: @Composable () -> Unit,
) {
  MaterialTheme(
    colorScheme = UcpDarkColorScheme,
    typography = UcpTypography,
    content = content,
  )
}
