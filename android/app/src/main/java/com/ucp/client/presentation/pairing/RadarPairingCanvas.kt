package com.ucp.client.presentation.pairing

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.presentation.theme.UcpColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.collections.immutable.ImmutableList

private data class OrbitSlot(
  val angleDeg: Float,
  val radiusFraction: Float,
)

private val OrbitSlots = listOf(
  OrbitSlot(angleDeg = -55f, radiusFraction = 0.68f),
  OrbitSlot(angleDeg = 210f, radiusFraction = 0.72f),
  OrbitSlot(angleDeg = 35f, radiusFraction = 0.72f),
  OrbitSlot(angleDeg = 145f, radiusFraction = 0.66f),
  OrbitSlot(angleDeg = -120f, radiusFraction = 0.74f),
  OrbitSlot(angleDeg = 90f, radiusFraction = 0.72f),
)

@Composable
fun RadarPairingCanvas(
  deviceName: String,
  hosts: ImmutableList<DiscoveredHost>,
  isDiscovering: Boolean,
  connectionState: ConnectionState,
  onHostClick: (DiscoveredHost) -> Unit,
  onCenterClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val sweepAngleState: State<Float>
  val pulse1State: State<Float>
  val pulse2State: State<Float>
  val pulse3State: State<Float>
  val idleBreathState: State<Float>

  if (isDiscovering) {
    val scanTransition = rememberInfiniteTransition(label = "radarScan")
    sweepAngleState = scanTransition.animateFloat(
      initialValue = 0f,
      targetValue = 360f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 2800, easing = LinearEasing),
        repeatMode = RepeatMode.Restart,
      ),
      label = "sweep",
    )
    pulse1State = scanTransition.animateFloat(
      initialValue = 0f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 2600, easing = FastOutSlowInEasing),
        repeatMode = RepeatMode.Restart,
      ),
      label = "pulse1",
    )
    pulse2State = scanTransition.animateFloat(
      initialValue = 0f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 2600, delayMillis = 860, easing = FastOutSlowInEasing),
        repeatMode = RepeatMode.Restart,
      ),
      label = "pulse2",
    )
    pulse3State = scanTransition.animateFloat(
      initialValue = 0f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 2600, delayMillis = 1720, easing = FastOutSlowInEasing),
        repeatMode = RepeatMode.Restart,
      ),
      label = "pulse3",
    )
    idleBreathState = remember { mutableFloatStateOf(1f) }
  } else {
    val idleTransition = rememberInfiniteTransition(label = "radarIdle")
    sweepAngleState = remember { mutableFloatStateOf(0f) }
    pulse1State = remember { mutableFloatStateOf(0f) }
    pulse2State = remember { mutableFloatStateOf(0f) }
    pulse3State = remember { mutableFloatStateOf(0f) }
    idleBreathState = idleTransition.animateFloat(
      initialValue = 0.96f,
      targetValue = 1.04f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 1800, easing = FastOutSlowInEasing),
        repeatMode = RepeatMode.Reverse,
      ),
      label = "idleBreath",
    )
  }

  val connectedHostKey = (connectionState as? ConnectionState.Connected)?.let {
    "${it.host.address}:${it.host.tcpPort}"
  }
  val activeAttemptKey = when (connectionState) {
    is ConnectionState.Connecting -> "${connectionState.host.address}:${connectionState.host.tcpPort}"
    is ConnectionState.PendingApproval -> "${connectionState.host.address}:${connectionState.host.tcpPort}"
    else -> null
  }

  BoxWithConstraints(
    modifier = modifier.aspectRatio(1f),
    contentAlignment = Alignment.Center,
  ) {
    val density = LocalDensity.current
    val widthPx = with(density) { maxWidth.toPx() }
    val heightPx = with(density) { maxHeight.toPx() }
    val maxRadiusPx = min(widthPx, heightPx) * 0.45f

    Canvas(modifier = Modifier.fillMaxSize()) {
      val center = Offset(size.width / 2f, size.height / 2f)
      val radius = min(size.width, size.height) * 0.45f

      drawCircle(
        brush = Brush.radialGradient(
          colors = listOf(
            UcpColors.UbuntuOrange.copy(alpha = if (isDiscovering) 0.22f else 0.12f),
            UcpColors.UbuntuOrange.copy(alpha = 0.04f),
            Color.Transparent,
          ),
          center = center,
          radius = radius * 0.95f,
        ),
        radius = radius * 0.95f,
        center = center,
      )

      val guideColor = UcpColors.SlateBorder.copy(alpha = 0.45f)
      drawLine(
        color = guideColor,
        start = Offset(center.x - radius, center.y),
        end = Offset(center.x + radius, center.y),
        strokeWidth = 1f,
      )
      drawLine(
        color = guideColor,
        start = Offset(center.x, center.y - radius),
        end = Offset(center.x, center.y + radius),
        strokeWidth = 1f,
      )

      val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 10f), 0f)
      listOf(0.36f, 0.68f, 0.98f).forEachIndexed { idx, frac ->
        drawCircle(
          color = UcpColors.SlateBorder.copy(alpha = if (idx == 2) 0.55f else 0.7f),
          radius = radius * frac,
          center = center,
          style = Stroke(
            width = 1.2f,
            pathEffect = if (idx == 1) dashEffect else null,
          ),
        )
      }

      if (isDiscovering) {
        rotate(degrees = sweepAngleState.value, pivot = center) {
          drawCircle(
            brush = Brush.sweepGradient(
              0.0f to Color.Transparent,
              0.72f to Color.Transparent,
              0.92f to UcpColors.UbuntuOrange.copy(alpha = 0.16f),
              1.0f to UcpColors.UbuntuCoral.copy(alpha = 0.42f),
              center = center,
            ),
            radius = radius * 0.98f,
            center = center,
          )
        }

        val pulses = floatArrayOf(pulse1State.value, pulse2State.value, pulse3State.value)
        for (progress in pulses) {
          val ringRadius = radius * (0.18f + 0.82f * progress)
          val alpha = (1f - progress).coerceIn(0f, 1f) * 0.48f
          drawCircle(
            color = UcpColors.UbuntuCoral.copy(alpha = alpha),
            radius = ringRadius,
            center = center,
            style = Stroke(width = 2.2f),
          )
        }
      } else {
        drawCircle(
          color = UcpColors.UbuntuOrange.copy(alpha = 0.24f),
          radius = radius * 0.36f * idleBreathState.value,
          center = center,
          style = Stroke(width = 1.8f),
        )
      }
    }

    // Center hub (this Android phone) — tap to trigger a fresh scan
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier = Modifier
        .graphicsLayer {
          val s = if (isDiscovering) 1f else idleBreathState.value
          scaleX = s
          scaleY = s
        }
        .clickable(
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
          onClick = onCenterClick,
        ),
    ) {
      Box(
        modifier = Modifier
          .size(68.dp)
          .clip(CircleShape)
          .background(
            Brush.linearGradient(
              colors = listOf(UcpColors.SlateSurfaceHigh, UcpColors.SlateSurface),
            ),
          )
          .border(
            width = 2.dp,
            brush = Brush.linearGradient(
              colors = listOf(UcpColors.UbuntuCoral, UcpColors.UbuntuOrange),
            ),
            shape = CircleShape,
          ),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.Smartphone,
          contentDescription = "This Android device",
          tint = UcpColors.TextPrimary,
          modifier = Modifier.size(28.dp),
        )
      }
      Spacer(modifier = Modifier.height(6.dp))
      Text(
        text = deviceName.ifBlank { "This Device" },
        style = MaterialTheme.typography.labelSmall,
        color = UcpColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
          .widthIn(max = 110.dp)
          .clip(RoundedCornerShape(50))
          .background(UcpColors.SlateBg.copy(alpha = 0.85f))
          .padding(horizontal = 8.dp, vertical = 2.dp),
      )
    }

    // Orbit host bubbles (up to 6 placed cleanly around radar)
    hosts.take(OrbitSlots.size).forEachIndexed { index, host ->
      val slot = OrbitSlots[index]
      val rad = slot.angleDeg * PI / 180.0
      val offsetX = (cos(rad) * maxRadiusPx * slot.radiusFraction).roundToInt()
      val offsetY = (sin(rad) * maxRadiusPx * slot.radiusFraction).roundToInt()
      val hostKey = "${host.address}:${host.tcpPort}"

      OrbitHostBubble(
        host = host,
        isConnected = hostKey == connectedHostKey,
        isConnecting = hostKey == activeAttemptKey,
        onClick = { onHostClick(host) },
        modifier = Modifier.offset { IntOffset(offsetX, offsetY) },
      )
    }
  }
}

@Composable
private fun OrbitHostBubble(
  host: DiscoveredHost,
  isConnected: Boolean,
  isConnecting: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var visible by remember(host.address, host.tcpPort) { mutableStateOf(false) }
  LaunchedEffect(host.address, host.tcpPort) {
    visible = true
  }

  val scale by animateFloatAsState(
    targetValue = if (visible) 1f else 0.25f,
    animationSpec = spring(
      dampingRatio = Spring.DampingRatioMediumBouncy,
      stiffness = Spring.StiffnessMediumLow,
    ),
    label = "nodeAppear",
  )

  val ringColor = when {
    isConnected -> UcpColors.EmeraldConnected
    isConnecting -> UcpColors.AmberPending
    else -> UcpColors.UbuntuCoral
  }

  val badgeBg = when {
    isConnected -> UcpColors.EmeraldConnected.copy(alpha = 0.18f)
    isConnecting -> UcpColors.AmberPending.copy(alpha = 0.18f)
    else -> UcpColors.UbuntuOrange.copy(alpha = 0.16f)
  }

  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier = modifier
      .scale(scale)
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClick = onClick,
      ),
  ) {
    Box(
      modifier = Modifier
        .size(56.dp)
        .clip(CircleShape)
        .background(UcpColors.SlateSurface)
        .border(width = 2.dp, color = ringColor, shape = CircleShape)
        .padding(4.dp)
        .clip(CircleShape)
        .background(badgeBg),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Rounded.Computer,
        contentDescription = host.name,
        tint = if (isConnected) UcpColors.EmeraldConnected else UcpColors.TextPrimary,
        modifier = Modifier.size(24.dp),
      )
    }

    Spacer(modifier = Modifier.height(5.dp))

    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier = Modifier
        .widthIn(max = 114.dp)
        .clip(RoundedCornerShape(10.dp))
        .background(UcpColors.SlateSurface.copy(alpha = 0.94f))
        .border(
          width = 1.dp,
          color = if (isConnected) UcpColors.EmeraldConnected.copy(alpha = 0.6f) else UcpColors.SlateBorder,
          shape = RoundedCornerShape(10.dp),
        )
        .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
      Text(
        text = host.name,
        style = MaterialTheme.typography.labelSmall.copy(
          fontWeight = FontWeight.Bold,
          fontSize = 11.sp,
        ),
        color = UcpColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
      )
      Text(
        text = if (isConnected) "Connected" else host.source.uppercase(),
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
        color = if (isConnected) UcpColors.EmeraldConnected else UcpColors.TextSecondary,
        maxLines = 1,
      )
    }
  }
}
