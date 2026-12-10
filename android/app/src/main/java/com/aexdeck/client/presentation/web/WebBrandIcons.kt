package com.aexdeck.client.presentation.web

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aexdeck.client.domain.model.ChromeProfile
import com.aexdeck.client.domain.model.WebCategory
import com.aexdeck.client.domain.model.WebLinkUtils
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

const val DEFAULT_BROWSER_SUBLABEL = "System default"
const val LOCAL_CHROME_PROFILE_SUBLABEL = "Local profile"

enum class WebBrandKey(val displayName: String) {
  YOUTUBE("YouTube"),
  FACEBOOK("Facebook"),
  X("X"),
  INSTAGRAM("Instagram"),
  GITHUB("GitHub"),
  CHATGPT("ChatGPT"),
  GEMINI("Gemini"),
  GMAIL("Gmail"),
  WHATSAPP("WhatsApp"),
  LINKEDIN("LinkedIn"),
  REDDIT("Reddit"),
  DISCORD("Discord"),
  SPOTIFY("Spotify"),
  NOTION("Notion"),
  FIGMA("Figma"),
  NETFLIX("Netflix"),
  TWITCH("Twitch"),
  CLAUDE("Claude"),
  GOOGLE_DRIVE("Google Drive"),
  GOOGLE("Google"),
}

/**
 * Extracts and normalizes the host component from a full URL or bare domain string
 * (stripping common mobile/www prefixes) for offline brand icon matching.
 */
fun normalizeBrandHost(rawUrl: String): String {
  val trimmed = rawUrl.trim()
  if (trimmed.isEmpty()) return ""
  val candidate = if (trimmed.contains("://")) trimmed else "https://$trimmed"
  val parsedHost = runCatching { java.net.URI(candidate).host }.getOrNull()
    ?.trim()
    ?.lowercase()
    .orEmpty()
  if (parsedHost.isEmpty()) return ""
  return parsedHost
    .removePrefix("www.")
    .removePrefix("m.")
    .removePrefix("mobile.")
}

private fun String.matchesDomain(domain: String): Boolean =
  this == domain || this.endsWith(".$domain")

/**
 * Resolves a built-in 100% offline brand vector glyph from a link URL.
 * Returns null for unrecognized/custom domains so callers render the gradient monogram fallback.
 */
fun resolveWebBrandKey(url: String): WebBrandKey? {
  val host = normalizeBrandHost(url)
  if (host.isEmpty()) return null

  return when {
    host == "mail.google.com" || host.matchesDomain("gmail.com") -> WebBrandKey.GMAIL
    host == "gemini.google.com" -> WebBrandKey.GEMINI
    host == "drive.google.com" -> WebBrandKey.GOOGLE_DRIVE
    host.matchesDomain("youtube.com") || host == "youtu.be" -> WebBrandKey.YOUTUBE
    host.matchesDomain("facebook.com") || host.matchesDomain("fb.com") -> WebBrandKey.FACEBOOK
    host.matchesDomain("x.com") || host.matchesDomain("twitter.com") -> WebBrandKey.X
    host.matchesDomain("instagram.com") -> WebBrandKey.INSTAGRAM
    host.matchesDomain("github.com") -> WebBrandKey.GITHUB
    host.matchesDomain("chatgpt.com") || host == "chat.openai.com" || host.matchesDomain("openai.com") -> WebBrandKey.CHATGPT
    host.matchesDomain("whatsapp.com") -> WebBrandKey.WHATSAPP
    host.matchesDomain("linkedin.com") -> WebBrandKey.LINKEDIN
    host.matchesDomain("reddit.com") || host == "redd.it" -> WebBrandKey.REDDIT
    host.matchesDomain("discord.com") || host.matchesDomain("discord.gg") -> WebBrandKey.DISCORD
    host.matchesDomain("spotify.com") -> WebBrandKey.SPOTIFY
    host.matchesDomain("notion.so") || host.matchesDomain("notion.site") -> WebBrandKey.NOTION
    host.matchesDomain("figma.com") -> WebBrandKey.FIGMA
    host.matchesDomain("netflix.com") -> WebBrandKey.NETFLIX
    host.matchesDomain("twitch.tv") -> WebBrandKey.TWITCH
    host.matchesDomain("claude.ai") -> WebBrandKey.CLAUDE
    host.matchesDomain("google.com") -> WebBrandKey.GOOGLE
    else -> null
  }
}

fun resolveProfileSublabel(profile: ChromeProfile): String {
  val email = profile.userName.trim()
  return if (email.isNotEmpty() && !email.equals(profile.displayLabel.trim(), ignoreCase = true)) {
    email
  } else {
    LOCAL_CHROME_PROFILE_SUBLABEL
  }
}

fun deriveProfileInitials(label: String): String {
  val words = label.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
  if (words.isEmpty()) return "C"
  if (words.size >= 2) {
    val first = words[0].firstOrNull { it.isLetterOrDigit() }
    val second = words[1].firstOrNull { it.isLetterOrDigit() }
    if (first != null && second != null) {
      return "${first.uppercaseChar()}${second.uppercaseChar()}"
    }
  }
  val clean = words[0].filter { it.isLetterOrDigit() }.uppercase()
  return clean.take(1).ifEmpty { "C" }
}

private val ProfileAvatarPalette = listOf(
  Color(0xFF4F8CFF),
  Color(0xFF10B981),
  Color(0xFF8B5CF6),
  Color(0xFFF59E0B),
  Color(0xFF06B6D4),
  Color(0xFFEC4899),
)

fun profileAvatarColor(seed: String): Color {
  val hash = seed.ifBlank { "default" }.hashCode() and 0x7fffffff
  return ProfileAvatarPalette[hash % ProfileAvatarPalette.size]
}

fun webCategoryDotColor(category: WebCategory): Color = when (category) {
  WebCategory.VIDEO -> Color(0xFFF43F5E)
  WebCategory.SOCIAL -> Color(0xFF38BDF8)
  WebCategory.WORK -> Color(0xFF818CF8)
  WebCategory.AI -> Color(0xFF10B981)
  WebCategory.OTHER, WebCategory.ALL -> Color(0xFF94A3B8)
}

@Composable
fun WebBrandBadge(
  url: String,
  title: String,
  badgeText: String,
  colorHex: Long,
  size: Dp,
  modifier: Modifier = Modifier,
) {
  val brandKey = remember(url) { resolveWebBrandKey(url) }
  val baseColor = Color(colorHex)
  val topLeftHighlight = remember(colorHex) {
    lerp(baseColor, Color.White, 0.22f)
  }
  val bottomRightShade = remember(colorHex) {
    lerp(baseColor, Color.Black, 0.22f)
  }
  val cornerRadius = (size.value * 0.30f).dp
  val shape = RoundedCornerShape(cornerRadius)

  val bgBrush = remember(colorHex) {
    Brush.linearGradient(
      colors = listOf(topLeftHighlight, baseColor, bottomRightShade),
    )
  }
  val rimBrush = remember {
    Brush.linearGradient(
      colors = listOf(
        Color.White.copy(alpha = 0.28f),
        Color.White.copy(alpha = 0.07f),
      ),
    )
  }

  Box(
    modifier = modifier
      .size(size)
      .clip(shape)
      .background(bgBrush)
      .border(1.dp, rimBrush, shape),
    contentAlignment = Alignment.Center,
  ) {
    if (brandKey != null) {
      Canvas(
        modifier = Modifier
          .fillMaxSize()
          .padding((size.value * 0.22f).dp),
      ) {
        drawBrandGlyph(brandKey)
      }
    } else {
      val resolvedText = badgeText.trim().take(2).uppercase()
        .ifBlank { WebLinkUtils.deriveMonogram(title, url) }
      val fontSize = (size.value * 0.36f).coerceIn(13f, 20f).sp
      Text(
        text = resolvedText,
        style = MaterialTheme.typography.titleSmall.copy(
          fontSize = fontSize,
          fontWeight = FontWeight.Bold,
          letterSpacing = 0.4.sp,
        ),
        color = Color.White,
        maxLines = 1,
      )
    }
  }
}

private fun DrawScope.drawBrandGlyph(brand: WebBrandKey) {
  val w = size.width
  val h = size.height
  val white = Color.White

  when (brand) {
    WebBrandKey.YOUTUBE -> {
      // Rounded play triangle optically centered
      val path = Path().apply {
        moveTo(w * 0.26f, h * 0.16f)
        lineTo(w * 0.86f, h * 0.50f)
        lineTo(w * 0.26f, h * 0.84f)
        close()
      }
      drawPath(path, color = white)
      drawPath(
        path = path,
        color = white,
        style = Stroke(width = w * 0.08f, join = StrokeJoin.Round, cap = StrokeCap.Round),
      )
    }

    WebBrandKey.FACEBOOK -> {
      val stroke = w * 0.16f
      val path = Path().apply {
        moveTo(w * 0.54f, h * 0.94f)
        lineTo(w * 0.54f, h * 0.30f)
        quadraticTo(w * 0.54f, h * 0.12f, w * 0.72f, h * 0.12f)
        lineTo(w * 0.82f, h * 0.12f)
      }
      drawPath(path, color = white, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
      drawLine(
        color = white,
        start = Offset(w * 0.32f, h * 0.50f),
        end = Offset(w * 0.76f, h * 0.50f),
        strokeWidth = stroke * 0.92f,
        cap = StrokeCap.Round,
      )
    }

    WebBrandKey.X -> {
      // Iconic X mark: double-edge diagonal ribbon + crisp cross slash
      val ribbon = Path().apply {
        moveTo(w * 0.12f, h * 0.12f)
        lineTo(w * 0.33f, h * 0.12f)
        lineTo(w * 0.88f, h * 0.88f)
        lineTo(w * 0.67f, h * 0.88f)
        close()
      }
      drawPath(
        path = ribbon,
        color = white,
        style = Stroke(width = w * 0.08f, join = StrokeJoin.Round),
      )
      drawLine(
        color = white,
        start = Offset(w * 0.84f, h * 0.12f),
        end = Offset(w * 0.16f, h * 0.88f),
        strokeWidth = w * 0.11f,
        cap = StrokeCap.Round,
      )
    }

    WebBrandKey.INSTAGRAM -> {
      val sw = w * 0.10f
      drawRoundRect(
        color = white,
        topLeft = Offset(w * 0.10f, h * 0.10f),
        size = Size(w * 0.80f, h * 0.80f),
        cornerRadius = CornerRadius(w * 0.24f, w * 0.24f),
        style = Stroke(width = sw),
      )
      drawCircle(
        color = white,
        radius = w * 0.19f,
        center = Offset(w * 0.50f, h * 0.50f),
        style = Stroke(width = sw),
      )
      drawCircle(
        color = white,
        radius = w * 0.06f,
        center = Offset(w * 0.72f, h * 0.28f),
      )
    }

    WebBrandKey.GITHUB -> {
      // Stylized Octocat silhouette (cat ears + rounded head + subtle torso)
      val head = Path().apply {
        moveTo(w * 0.30f, h * 0.32f)
        // Left ear
        lineTo(w * 0.24f, h * 0.12f)
        lineTo(w * 0.42f, h * 0.22f)
        // Top crown
        quadraticTo(w * 0.50f, h * 0.20f, w * 0.58f, h * 0.22f)
        // Right ear
        lineTo(w * 0.76f, h * 0.12f)
        lineTo(w * 0.70f, h * 0.32f)
        // Right cheek
        cubicTo(w * 0.86f, h * 0.44f, w * 0.84f, h * 0.72f, w * 0.62f, h * 0.76f)
        lineTo(w * 0.62f, h * 0.92f)
        lineTo(w * 0.38f, h * 0.92f)
        lineTo(w * 0.38f, h * 0.76f)
        // Left cheek
        cubicTo(w * 0.16f, h * 0.72f, w * 0.14f, h * 0.44f, w * 0.30f, h * 0.32f)
        close()
      }
      drawPath(head, color = white)
    }

    WebBrandKey.CHATGPT -> {
      // 6-petal interlocking rosette emblem
      val cx = w * 0.50f
      val cy = h * 0.50f
      val sw = w * 0.085f
      val orbit = w * 0.22f
      val petalRadius = w * 0.20f
      for (i in 0 until 6) {
        val angle = (i * 60.0) * PI / 180.0
        val px = cx + (cos(angle) * orbit).toFloat()
        val py = cy + (sin(angle) * orbit).toFloat()
        drawCircle(
          color = white,
          radius = petalRadius,
          center = Offset(px, py),
          style = Stroke(width = sw),
        )
      }
    }

    WebBrandKey.GEMINI -> {
      // 4-point concave sparkle star
      val star = Path().apply {
        moveTo(w * 0.50f, h * 0.06f)
        quadraticTo(w * 0.54f, h * 0.46f, w * 0.94f, h * 0.50f)
        quadraticTo(w * 0.54f, h * 0.54f, w * 0.50f, h * 0.94f)
        quadraticTo(w * 0.46f, h * 0.54f, w * 0.06f, h * 0.50f)
        quadraticTo(w * 0.46f, h * 0.46f, w * 0.50f, h * 0.06f)
        close()
      }
      drawPath(star, color = white)
    }

    WebBrandKey.GMAIL -> {
      val sw = w * 0.11f
      drawRoundRect(
        color = white,
        topLeft = Offset(w * 0.08f, h * 0.18f),
        size = Size(w * 0.84f, h * 0.64f),
        cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
        style = Stroke(width = sw),
      )
      val flap = Path().apply {
        moveTo(w * 0.12f, h * 0.24f)
        lineTo(w * 0.50f, h * 0.56f)
        lineTo(w * 0.88f, h * 0.24f)
      }
      drawPath(
        path = flap,
        color = white,
        style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round),
      )
    }

    WebBrandKey.WHATSAPP -> {
      val sw = w * 0.10f
      drawArc(
        color = white,
        startAngle = 145f,
        sweepAngle = 315f,
        useCenter = false,
        topLeft = Offset(w * 0.12f, h * 0.12f),
        size = Size(w * 0.76f, h * 0.76f),
        style = Stroke(width = sw, cap = StrokeCap.Round),
      )
      val tail = Path().apply {
        moveTo(w * 0.24f, h * 0.76f)
        lineTo(w * 0.12f, h * 0.90f)
        lineTo(w * 0.34f, h * 0.84f)
      }
      drawPath(tail, color = white, style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
      val handset = Path().apply {
        moveTo(w * 0.36f, h * 0.36f)
        quadraticTo(w * 0.38f, h * 0.62f, w * 0.64f, h * 0.64f)
      }
      drawPath(handset, color = white, style = Stroke(width = sw * 1.05f, cap = StrokeCap.Round))
    }

    WebBrandKey.LINKEDIN -> {
      val sw = w * 0.14f
      drawCircle(color = white, radius = w * 0.08f, center = Offset(w * 0.24f, h * 0.22f))
      drawLine(
        color = white,
        start = Offset(w * 0.24f, h * 0.42f),
        end = Offset(w * 0.24f, h * 0.84f),
        strokeWidth = sw,
        cap = StrokeCap.Round,
      )
      val nPath = Path().apply {
        moveTo(w * 0.48f, h * 0.84f)
        lineTo(w * 0.48f, h * 0.42f)
        moveTo(w * 0.48f, h * 0.56f)
        cubicTo(w * 0.52f, h * 0.38f, w * 0.80f, h * 0.38f, w * 0.80f, h * 0.58f)
        lineTo(w * 0.80f, h * 0.84f)
      }
      drawPath(nPath, color = white, style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    WebBrandKey.REDDIT -> {
      val sw = w * 0.09f
      drawOval(
        color = white,
        topLeft = Offset(w * 0.14f, h * 0.36f),
        size = Size(w * 0.72f, h * 0.50f),
        style = Stroke(width = sw),
      )
      val antenna = Path().apply {
        moveTo(w * 0.50f, h * 0.36f)
        lineTo(w * 0.58f, h * 0.14f)
        lineTo(w * 0.74f, h * 0.18f)
      }
      drawPath(antenna, color = white, style = Stroke(width = sw * 0.85f, cap = StrokeCap.Round, join = StrokeJoin.Round))
      drawCircle(color = white, radius = w * 0.07f, center = Offset(w * 0.78f, h * 0.19f))
      drawCircle(color = white, radius = w * 0.06f, center = Offset(w * 0.38f, h * 0.58f))
      drawCircle(color = white, radius = w * 0.06f, center = Offset(w * 0.62f, h * 0.58f))
    }

    WebBrandKey.DISCORD -> {
      val sw = w * 0.095f
      drawRoundRect(
        color = white,
        topLeft = Offset(w * 0.10f, h * 0.22f),
        size = Size(w * 0.80f, h * 0.56f),
        cornerRadius = CornerRadius(w * 0.22f, w * 0.22f),
        style = Stroke(width = sw),
      )
      drawCircle(color = white, radius = w * 0.075f, center = Offset(w * 0.37f, h * 0.50f))
      drawCircle(color = white, radius = w * 0.075f, center = Offset(w * 0.63f, h * 0.50f))
    }

    WebBrandKey.SPOTIFY -> {
      val sw = w * 0.105f
      val arcs = listOf(
        Triple(0.28f, 0.22f, 0.16f),
        Triple(0.49f, 0.26f, 0.20f),
        Triple(0.69f, 0.30f, 0.24f),
      )
      arcs.forEach { (y, inset, curve) ->
        val p = Path().apply {
          moveTo(w * inset, h * (y + 0.05f))
          quadraticTo(w * 0.50f, h * (y - curve * 0.55f), w * (1f - inset), h * (y + 0.08f))
        }
        drawPath(p, color = white, style = Stroke(width = sw, cap = StrokeCap.Round))
      }
    }

    WebBrandKey.NOTION -> {
      val sw = w * 0.10f
      drawRoundRect(
        color = white,
        topLeft = Offset(w * 0.10f, h * 0.10f),
        size = Size(w * 0.80f, h * 0.80f),
        cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
        style = Stroke(width = sw),
      )
      val nPath = Path().apply {
        moveTo(w * 0.34f, h * 0.72f)
        lineTo(w * 0.34f, h * 0.28f)
        lineTo(w * 0.66f, h * 0.72f)
        lineTo(w * 0.66f, h * 0.28f)
      }
      drawPath(nPath, color = white, style = Stroke(width = sw * 1.05f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    WebBrandKey.FIGMA -> {
      val r = w * 0.14f
      val leftX = w * 0.36f
      val rightX = w * 0.64f
      val sw = w * 0.085f
      drawCircle(color = white, radius = r, center = Offset(leftX, h * 0.22f), style = Stroke(width = sw))
      drawCircle(color = white, radius = r, center = Offset(rightX, h * 0.22f), style = Stroke(width = sw))
      drawCircle(color = white, radius = r, center = Offset(leftX, h * 0.50f), style = Stroke(width = sw))
      drawCircle(color = white, radius = r, center = Offset(rightX, h * 0.50f))
      drawCircle(color = white, radius = r, center = Offset(leftX, h * 0.78f), style = Stroke(width = sw))
    }

    WebBrandKey.NETFLIX -> {
      val sw = w * 0.15f
      drawLine(white, Offset(w * 0.26f, h * 0.86f), Offset(w * 0.26f, h * 0.14f), strokeWidth = sw, cap = StrokeCap.Round)
      drawLine(white, Offset(w * 0.74f, h * 0.86f), Offset(w * 0.74f, h * 0.14f), strokeWidth = sw, cap = StrokeCap.Round)
      drawLine(white, Offset(w * 0.26f, h * 0.14f), Offset(w * 0.74f, h * 0.86f), strokeWidth = sw, cap = StrokeCap.Round)
    }

    WebBrandKey.TWITCH -> {
      val sw = w * 0.10f
      val box = Path().apply {
        moveTo(w * 0.20f, h * 0.12f)
        lineTo(w * 0.86f, h * 0.12f)
        lineTo(w * 0.86f, h * 0.62f)
        lineTo(w * 0.66f, h * 0.80f)
        lineTo(w * 0.46f, h * 0.80f)
        lineTo(w * 0.32f, h * 0.90f)
        lineTo(w * 0.32f, h * 0.80f)
        lineTo(w * 0.16f, h * 0.80f)
        lineTo(w * 0.16f, h * 0.26f)
        close()
      }
      drawPath(box, color = white, style = Stroke(width = sw, join = StrokeJoin.Round))
      drawLine(white, Offset(w * 0.44f, h * 0.32f), Offset(w * 0.44f, h * 0.54f), strokeWidth = sw, cap = StrokeCap.Round)
      drawLine(white, Offset(w * 0.66f, h * 0.32f), Offset(w * 0.66f, h * 0.54f), strokeWidth = sw, cap = StrokeCap.Round)
    }

    WebBrandKey.CLAUDE -> {
      val cx = w * 0.50f
      val cy = h * 0.50f
      val sw = w * 0.10f
      for (i in 0 until 8) {
        rotate(degrees = i * 45f, pivot = Offset(cx, cy)) {
          drawLine(
            color = white,
            start = Offset(cx, cy - h * 0.12f),
            end = Offset(cx, h * 0.10f),
            strokeWidth = sw,
            cap = StrokeCap.Round,
          )
        }
      }
    }

    WebBrandKey.GOOGLE_DRIVE -> {
      val sw = w * 0.11f
      val tri = Path().apply {
        moveTo(w * 0.50f, h * 0.14f)
        lineTo(w * 0.88f, h * 0.80f)
        lineTo(w * 0.12f, h * 0.80f)
        close()
      }
      drawPath(tri, color = white, style = Stroke(width = sw, join = StrokeJoin.Round, cap = StrokeCap.Round))
    }

    WebBrandKey.GOOGLE -> {
      val sw = w * 0.14f
      val inset = w * 0.14f
      drawArc(
        color = white,
        startAngle = -35f,
        sweepAngle = 310f,
        useCenter = false,
        topLeft = Offset(inset, inset),
        size = Size(w - inset * 2f, h - inset * 2f),
        style = Stroke(width = sw, cap = StrokeCap.Round),
      )
      drawLine(
        color = white,
        start = Offset(w * 0.52f, h * 0.50f),
        end = Offset(w * 0.86f, h * 0.50f),
        strokeWidth = sw,
        cap = StrokeCap.Round,
      )
    }
  }
}
