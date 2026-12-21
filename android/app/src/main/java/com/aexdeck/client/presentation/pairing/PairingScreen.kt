package com.aexdeck.client.presentation.pairing

import android.Manifest
import android.os.Build
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DiscoveredHost
import com.aexdeck.client.domain.model.ReconnectingState
import com.aexdeck.client.domain.model.SavedHost
import com.aexdeck.client.presentation.common.AexDeckScrollbarOverlay
import com.aexdeck.client.presentation.theme.UbuntuMonoFontFamily
import com.aexdeck.client.presentation.theme.AexDeckColors
import kotlinx.coroutines.delay

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun PairingScreen(
  manageMode: Boolean,
  windowWidthSizeClass: WindowWidthSizeClass,
  onNavigateToDashboard: () -> Unit,
  onNavigateBack: () -> Unit,
  onManualDisconnect: () -> Unit,
  reconnectingState: ReconnectingState = ReconnectingState(),
  onCancelReconnect: () -> Unit = {},
  viewModel: PairingViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()

  var showManualIpSheet by remember { mutableStateOf(false) }
  var showSettingsSheet by remember { mutableStateOf(false) }
  var hostPendingForget by remember { mutableStateOf<SavedHost?>(null) }

  // Request POST_NOTIFICATIONS gracefully on Android 13+ so the lockscreen-safe Foreground Service
  // notification displays cleanly when connected.
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    val notifPermission = rememberPermissionState(Manifest.permission.POST_NOTIFICATIONS)
    LaunchedEffect(Unit) {
      if (!notifPermission.status.isGranted) {
        notifPermission.launchPermissionRequest()
      }
    }
  }

  // Auto-scan nearby Ubuntu hosts when entering Pairing screen.
  LaunchedEffect(state.isLocalNetworkAvailable) {
    if (state.isLocalNetworkAvailable && !state.isDiscovering && state.hosts.isEmpty()) {
      viewModel.discoverHosts()
    }
  }

  val connectedState = state.connectionState as? ConnectionState.Connected
  val isConnected = connectedState != null
  val connectedHostKey = connectedState?.let { hostKey(it.host.address, it.host.tcpPort) }
  val connectingHostKey = when (val cs = state.connectionState) {
    is ConnectionState.Connecting -> hostKey(cs.host.address, cs.host.tcpPort)
    is ConnectionState.PendingApproval -> hostKey(cs.host.address, cs.host.tcpPort)
    else -> null
  }
  val selectedHostKey = state.selectedHost?.let { hostKey(it.address, it.tcpPort) }
  val isSelectedHostConnected = isConnected &&
    (selectedHostKey == null || connectedHostKey == selectedHostKey)

  val latestShowPairingSheet by rememberUpdatedState(state.showPairingSheet)
  val latestOnNavigateToDashboard by rememberUpdatedState(onNavigateToDashboard)
  val latestOnNavigateBack by rememberUpdatedState(onNavigateBack)

  // Track whether a pairing flow sheet was opened on this screen so manageMode auto-closes
  // after switching hosts without immediately closing when entered while already connected.
  var hasActivePairingFlow by remember { mutableStateOf(false) }
  LaunchedEffect(state.showPairingSheet, state.connectionState) {
    if (state.showPairingSheet) {
      hasActivePairingFlow = true
    } else if (state.connectionState !is ConnectionState.Connected) {
      hasActivePairingFlow = false
    }
  }

  // Smart Entry: transition smoothly to Dashboard (or return in manageMode) after a connection
  // succeeds. Do not key directly on state.showPairingSheet because dismissing the sheet mutates
  // it and would cancel this effect mid-transition.
  val shouldAutoComplete = isSelectedHostConnected && (!manageMode || hasActivePairingFlow)
  LaunchedEffect(shouldAutoComplete, selectedHostKey, manageMode) {
    if (!shouldAutoComplete) return@LaunchedEffect
    if (latestShowPairingSheet) {
      delay(800L)
      viewModel.dismissPairingSheet()
    }
    hasActivePairingFlow = false
    if (manageMode) {
      latestOnNavigateBack()
    } else {
      latestOnNavigateToDashboard()
    }
  }

  val handleHostTap: (DiscoveredHost) -> Unit = { host ->
    val key = hostKey(host.address, host.tcpPort)
    if (manageMode && key == connectedHostKey) {
      onNavigateBack()
    } else {
      viewModel.connect(host)
    }
  }

  val handleDisconnect: () -> Unit = {
    onManualDisconnect()
    viewModel.disconnect()
  }

  val stageAccent = when {
    !state.isLocalNetworkAvailable -> AexDeckColors.RoseError
    isConnected -> AexDeckColors.EmeraldConnected
    state.isDiscovering -> AexDeckColors.UbuntuCoral
    else -> AexDeckColors.UbuntuOrange
  }

  Surface(
    modifier = Modifier.fillMaxSize(),
    color = AexDeckColors.SlateBg,
  ) {
    BoxWithConstraints(
      modifier = Modifier.fillMaxSize(),
    ) {
      val isSideBySideLayout = windowWidthSizeClass != WindowWidthSizeClass.Compact &&
        maxWidth > maxHeight

      Box(
        modifier = Modifier
          .fillMaxSize()
          .drawBehind {
            val glowCenter = if (isSideBySideLayout) {
              Offset(size.width * 0.28f, size.height * 0.42f)
            } else {
              Offset(size.width * 0.5f, size.height * 0.26f)
            }
            val glowRadius = maxOf(size.width, size.height) * 0.62f
            drawRect(
              brush = Brush.radialGradient(
                colors = listOf(
                  stageAccent.copy(alpha = if (state.isDiscovering) 0.20f else 0.14f),
                  stageAccent.copy(alpha = 0.05f),
                  Color.Transparent,
                ),
                center = glowCenter,
                radius = glowRadius,
              ),
            )
          },
      ) {
        Column(modifier = Modifier.fillMaxSize()) {
          PairingTopBar(
            manageMode = manageMode,
            devMode = state.devMode,
            onNavigateBack = onNavigateBack,
            onOpenSettings = { showSettingsSheet = true },
          )

          if (reconnectingState.active) {
            ReconnectingBanner(
              state = reconnectingState,
              onCancel = onCancelReconnect,
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp),
            )
          }

          if (isSideBySideLayout) {
            Row(
              modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp),
              horizontalArrangement = Arrangement.spacedBy(24.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              HorizonSignalStage(
                state = state,
                stageAccent = stageAccent,
                onStageClick = viewModel::discoverHosts,
                modifier = Modifier
                  .weight(0.95f)
                  .fillMaxHeight(),
              )

              RaisedDevicePanel(
                state = state,
                stageAccent = stageAccent,
                manageMode = manageMode,
                isConnected = isConnected,
                connectedHostKey = connectedHostKey,
                connectingHostKey = connectingHostKey,
                onHostClick = handleHostTap,
                onForgetSavedHost = { hostPendingForget = it },
                onManualIpClick = { showManualIpSheet = true },
                onDisconnectClick = handleDisconnect,
                isWideCard = true,
                modifier = Modifier
                  .weight(1.15f)
                  .fillMaxHeight(),
              )
            }
          } else {
            BoxWithConstraints(
              modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            ) {
              val maxPanelHeight = (maxHeight * 0.60f).coerceAtLeast(220.dp)
              Column(modifier = Modifier.fillMaxSize()) {
                HorizonSignalStage(
                  state = state,
                  stageAccent = stageAccent,
                  onStageClick = viewModel::discoverHosts,
                  modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                )

                RaisedDevicePanel(
                  state = state,
                  stageAccent = stageAccent,
                  manageMode = manageMode,
                  isConnected = isConnected,
                  connectedHostKey = connectedHostKey,
                  connectingHostKey = connectingHostKey,
                  onHostClick = handleHostTap,
                  onForgetSavedHost = { hostPendingForget = it },
                  onManualIpClick = { showManualIpSheet = true },
                  onDisconnectClick = handleDisconnect,
                  isWideCard = false,
                  modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxPanelHeight),
                )
              }
            }
          }
        }
      }
    }
  }

  val forgetTarget = hostPendingForget
  if (forgetTarget != null) {
    AlertDialog(
      onDismissRequest = { hostPendingForget = null },
      containerColor = AexDeckColors.SlateSurface,
      titleContentColor = AexDeckColors.TextPrimary,
      textContentColor = AexDeckColors.TextSecondary,
      shape = RoundedCornerShape(22.dp),
      title = {
        Text(
          text = "Forget Saved Host?",
          style = MaterialTheme.typography.titleMedium,
        )
      },
      text = {
        Text(
          text = "Remove ${forgetTarget.name} (${formatHostEndpoint(forgetTarget.address, forgetTarget.tcpPort)}) from your saved PCs? You can reconnect anytime via scan or manual IP.",
          style = MaterialTheme.typography.bodyMedium,
        )
      },
      dismissButton = {
        TextButton(onClick = { hostPendingForget = null }) {
          Text("Cancel", color = AexDeckColors.TextSecondary)
        }
      },
      confirmButton = {
        Button(
          onClick = {
            val targetKey = hostKey(forgetTarget.address, forgetTarget.tcpPort)
            if (targetKey.equals(connectedHostKey, ignoreCase = true) ||
              targetKey.equals(connectingHostKey, ignoreCase = true)
            ) {
              onManualDisconnect()
            }
            viewModel.forgetSavedHost(forgetTarget.address, forgetTarget.tcpPort)
            hostPendingForget = null
          },
          shape = RoundedCornerShape(12.dp),
          colors = ButtonDefaults.buttonColors(
            containerColor = AexDeckColors.RoseError,
            contentColor = Color.White,
          ),
        ) {
          Text("Forget")
        }
      },
    )
  }

  if (state.showPairingSheet) {
    PairingProgressSheet(
      connectionState = state.connectionState,
      selectedHost = state.selectedHost,
      identity = state.identity,
      onCancel = handleDisconnect,
      onRetry = viewModel::retryLastConnection,
      onDismiss = {
        if (state.connectionState is ConnectionState.Connecting ||
          state.connectionState is ConnectionState.PendingApproval
        ) {
          onManualDisconnect()
        }
        viewModel.dismissPairingSheet()
      },
      onContinue = {
        hasActivePairingFlow = false
        viewModel.dismissPairingSheet()
        if (manageMode) {
          onNavigateBack()
        } else {
          onNavigateToDashboard()
        }
      },
    )
  }

  if (showManualIpSheet) {
    ManualIpSheet(
      manualAddress = state.manualAddress,
      defaultTcpPort = state.defaultTcpPort,
      onAddressChange = viewModel::updateManualAddress,
      onConnect = {
        if (viewModel.connectManual()) {
          showManualIpSheet = false
        }
      },
      onDismiss = { showManualIpSheet = false },
    )
  }

  if (showSettingsSheet) {
    PairingSettingsSheet(
      devMode = state.devMode,
      identity = state.identity,
      connectionState = state.connectionState,
      isLocalNetworkAvailable = state.isLocalNetworkAvailable,
      onToggleDevMode = viewModel::toggleDevMode,
      onDismiss = { showSettingsSheet = false },
    )
  }
}

@Composable
private fun ReconnectingBanner(
  state: ReconnectingState,
  onCancel: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val label = state.hostName.ifBlank { "saved PC" }
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      CircularProgressIndicator(
        modifier = Modifier.size(16.dp),
        strokeWidth = 2.dp,
        color = MaterialTheme.colorScheme.primary,
      )
      Text(
        text = "Reconnecting to $label… (${state.attempt}/${state.maxAttempts})",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      TextButton(
        onClick = onCancel,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
      ) {
        Text(
          text = "Cancel",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.primary,
        )
      }
    }
  }
}

@Composable
private fun PairingTopBar(
  manageMode: Boolean,
  devMode: Boolean,
  onNavigateBack: () -> Unit,
  onOpenSettings: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .statusBarsPadding()
      .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (manageMode) {
      IconButton(
        onClick = onNavigateBack,
        modifier = Modifier
          .size(40.dp)
          .clip(CircleShape)
          .background(AexDeckColors.SlateSurface.copy(alpha = 0.85f))
          .border(1.dp, AexDeckColors.SlateBorder, CircleShape),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
          contentDescription = "Back to Dashboard",
          tint = AexDeckColors.TextPrimary,
          modifier = Modifier.size(20.dp),
        )
      }
      Spacer(modifier = Modifier.width(12.dp))
    }

    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = if (manageMode) "Manage Connection" else "AEXDeck",
        style = MaterialTheme.typography.titleLarge,
        color = AexDeckColors.TextPrimary,
      )
      Text(
        text = if (manageMode) {
          "Switch host or manage saved PCs"
        } else {
          "Connect to your Ubuntu PC on local Wi-Fi"
        },
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    if (devMode) {
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(50))
          .background(AexDeckColors.AmberPending.copy(alpha = 0.16f))
          .border(1.dp, AexDeckColors.AmberPending.copy(alpha = 0.55f), RoundedCornerShape(50))
          .clickable(onClick = onOpenSettings)
          .padding(horizontal = 9.dp, vertical = 4.dp),
      ) {
        Text(
          text = "DEV",
          style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
          ),
          color = AexDeckColors.AmberPending,
        )
      }
      Spacer(modifier = Modifier.width(8.dp))
    }

    IconButton(
      onClick = onOpenSettings,
      modifier = Modifier
        .size(40.dp)
        .clip(CircleShape)
        .background(AexDeckColors.SlateSurface.copy(alpha = 0.85f))
        .border(1.dp, AexDeckColors.SlateBorder, CircleShape),
    ) {
      Icon(
        imageVector = Icons.Rounded.Settings,
        contentDescription = "Connection Settings",
        tint = AexDeckColors.TextPrimary,
        modifier = Modifier.size(20.dp),
      )
    }
  }
}

@Composable
private fun HorizonSignalStage(
  state: PairingUiState,
  stageAccent: Color,
  onStageClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val connectedHost = (state.connectionState as? ConnectionState.Connected)?.host
  val canTapToRescan = state.isLocalNetworkAvailable && !state.isDiscovering

  // Animate pulse waves ONLY while actively scanning (zero idle recomposition/draw overhead).
  val pulse1State: State<Float>
  val pulse2State: State<Float>
  val pulse3State: State<Float>
  if (state.isDiscovering) {
    val transition = rememberInfiniteTransition(label = "horizonSignalPulse")
    pulse1State = transition.animateFloat(
      initialValue = 0f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
        repeatMode = RepeatMode.Restart,
      ),
      label = "pulse1",
    )
    pulse2State = transition.animateFloat(
      initialValue = 0f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 2400, delayMillis = 800, easing = FastOutSlowInEasing),
        repeatMode = RepeatMode.Restart,
      ),
      label = "pulse2",
    )
    pulse3State = transition.animateFloat(
      initialValue = 0f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 2400, delayMillis = 1600, easing = FastOutSlowInEasing),
        repeatMode = RepeatMode.Restart,
      ),
      label = "pulse3",
    )
  } else {
    pulse1State = remember { mutableFloatStateOf(0f) }
    pulse2State = remember { mutableFloatStateOf(0f) }
    pulse3State = remember { mutableFloatStateOf(0f) }
  }

  val deviceName = state.identity?.deviceName?.ifBlank { "This Device" } ?: "This Device"
  val envPort = if (state.devMode) "Dev :${state.defaultTcpPort}" else "Prod :${state.defaultTcpPort}"

  val headline = when {
    !state.isLocalNetworkAvailable -> "Local Wi-Fi or LAN Offline"
    state.isDiscovering -> "Scanning Local Network..."
    connectedHost != null -> "Linked to ${connectedHost.name}"
    state.hosts.size == 1 -> "Ubuntu PC Ready"
    state.hosts.size > 1 -> "${state.hosts.size} Ubuntu PCs Ready"
    state.savedHosts.isNotEmpty() -> "No Live PCs · ${state.savedHosts.size} Saved"
    else -> "No Ubuntu PCs Found"
  }

  val subHint = when {
    !state.isLocalNetworkAvailable -> "Connect both devices to the same Wi-Fi or LAN"
    state.isDiscovering -> "Listening via mDNS & UDP :${state.udpDiscoveryPort}"
    connectedHost != null -> "Encrypted Ed25519 TLS session active"
    else -> "Tap signal area to scan again"
  }

  BoxWithConstraints(
    modifier = modifier
      .clipToBounds()
      .clickable(
        enabled = canTapToRescan,
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClick = onStageClick,
      ),
    contentAlignment = Alignment.Center,
  ) {
    val isCompactStage = maxHeight < 180.dp
    val arcMaxRadius = minOf(maxWidth * 0.46f, maxHeight * 0.48f).coerceIn(72.dp, 180.dp)

    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(if (isCompactStage) 6.dp else 10.dp),
      modifier = Modifier.padding(vertical = if (isCompactStage) 4.dp else 12.dp),
    ) {
      Box(
        modifier = Modifier.drawBehind {
          val maxRadius = arcMaxRadius.toPx()
          val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 12f), 0f)
          val ringFractions = floatArrayOf(0.50f, 0.76f, 1.0f)
          ringFractions.forEachIndexed { index, frac ->
            val r = maxRadius * frac
            drawArc(
              color = if (index == 0) {
                stageAccent.copy(alpha = 0.22f)
              } else {
                AexDeckColors.SlateBorder.copy(alpha = if (index == 1) 0.55f else 0.32f)
              },
              startAngle = 155f,
              sweepAngle = 230f,
              useCenter = false,
              topLeft = Offset(center.x - r, center.y - r),
              size = Size(r * 2f, r * 2f),
              style = Stroke(
                width = if (index == 0) 1.6.dp.toPx() else 1.dp.toPx(),
                cap = StrokeCap.Round,
                pathEffect = if (index == 1) dashEffect else null,
              ),
            )
          }

          if (state.isDiscovering) {
            val startRadius = size.minDimension * 0.5f
            val travelRadius = (maxRadius - startRadius).coerceAtLeast(24.dp.toPx())
            val pulses = floatArrayOf(pulse1State.value, pulse2State.value, pulse3State.value)
            for (progress in pulses) {
              val ringRadius = startRadius + travelRadius * progress
              val alpha = (1f - progress).coerceIn(0f, 1f) * 0.52f
              drawCircle(
                color = stageAccent.copy(alpha = alpha),
                radius = ringRadius,
                center = center,
                style = Stroke(width = 2.dp.toPx()),
              )
            }
          } else {
            drawCircle(
              brush = Brush.radialGradient(
                colors = listOf(
                  stageAccent.copy(alpha = 0.18f),
                  stageAccent.copy(alpha = 0.04f),
                  Color.Transparent,
                ),
                center = center,
                radius = maxRadius * 0.72f,
              ),
              radius = maxRadius * 0.72f,
              center = center,
            )
          }
        },
        contentAlignment = Alignment.Center,
      ) {
        if (connectedHost != null && !state.isDiscovering) {
          ConnectedBridgeVisual(
            deviceName = deviceName,
            hostName = connectedHost.name,
          )
        } else {
          SignalHubOrb(
            accent = stageAccent,
            isOffline = !state.isLocalNetworkAvailable,
            compact = isCompactStage,
          )
        }
      }

      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = headline,
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = AexDeckColors.TextPrimary,
          textAlign = TextAlign.Center,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (!isCompactStage) {
          Text(
            text = subHint,
            style = MaterialTheme.typography.bodySmall,
            color = if (!state.isLocalNetworkAvailable) Color(0xFFFCA5A5) else AexDeckColors.TextSecondary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      Row(
        modifier = Modifier
          .clip(RoundedCornerShape(50))
          .background(AexDeckColors.SlateSurface.copy(alpha = 0.88f))
          .border(1.dp, AexDeckColors.SlateBorder.copy(alpha = 0.85f), RoundedCornerShape(50))
          .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Box(
          modifier = Modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(stageAccent),
        )
        Text(
          text = "$deviceName · $envPort",
          style = MaterialTheme.typography.labelSmall,
          fontFamily = UbuntuMonoFontFamily,
          color = if (state.devMode) AexDeckColors.AmberPending else AexDeckColors.TextSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
private fun SignalHubOrb(
  accent: Color,
  isOffline: Boolean,
  compact: Boolean = false,
) {
  Box(
    modifier = Modifier
      .size(if (compact) 52.dp else 66.dp)
      .clip(CircleShape)
      .background(
        Brush.linearGradient(
          colors = listOf(AexDeckColors.SlateSurfaceHigh, AexDeckColors.SlateSurface),
        ),
      )
      .border(
        width = 1.8.dp,
        brush = Brush.linearGradient(
          colors = listOf(accent, accent.copy(alpha = 0.45f)),
        ),
        shape = CircleShape,
      ),
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier = Modifier
        .size(if (compact) 38.dp else 48.dp)
        .clip(CircleShape)
        .background(accent.copy(alpha = 0.14f)),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = if (isOffline) Icons.Rounded.WifiOff else Icons.Rounded.Radar,
        contentDescription = null,
        tint = accent,
        modifier = Modifier.size(if (compact) 21.dp else 26.dp),
      )
    }
  }
}

@Composable
private fun ConnectedBridgeVisual(
  deviceName: String,
  hostName: String,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    modifier = Modifier.padding(vertical = 4.dp),
  ) {
    BridgeNodeBadge(
      icon = Icons.Rounded.Smartphone,
      contentDescription = deviceName,
      accent = AexDeckColors.TextSecondary,
      borderColor = AexDeckColors.SlateBorder,
    )

    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Box(
        modifier = Modifier
          .width(26.dp)
          .height(2.dp)
          .clip(RoundedCornerShape(50))
          .background(
            Brush.horizontalGradient(
              colors = listOf(AexDeckColors.SlateBorder, AexDeckColors.EmeraldConnected),
            ),
          ),
      )
      Box(
        modifier = Modifier
          .size(26.dp)
          .clip(CircleShape)
          .background(AexDeckColors.EmeraldConnected.copy(alpha = 0.16f))
          .border(1.dp, AexDeckColors.EmeraldConnected.copy(alpha = 0.65f), CircleShape),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.Lock,
          contentDescription = "Encrypted TLS Link",
          tint = AexDeckColors.EmeraldConnected,
          modifier = Modifier.size(13.dp),
        )
      }
      Box(
        modifier = Modifier
          .width(26.dp)
          .height(2.dp)
          .clip(RoundedCornerShape(50))
          .background(
            Brush.horizontalGradient(
              colors = listOf(AexDeckColors.EmeraldConnected, AexDeckColors.EmeraldConnected.copy(alpha = 0.7f)),
            ),
          ),
      )
    }

    BridgeNodeBadge(
      icon = Icons.Rounded.Computer,
      contentDescription = hostName,
      accent = AexDeckColors.EmeraldConnected,
      borderColor = AexDeckColors.EmeraldConnected.copy(alpha = 0.75f),
    )
  }
}

@Composable
private fun BridgeNodeBadge(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  contentDescription: String,
  accent: Color,
  borderColor: Color,
) {
  Box(
    modifier = Modifier
      .size(54.dp)
      .clip(CircleShape)
      .background(AexDeckColors.SlateSurface)
      .border(1.5.dp, borderColor, CircleShape),
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier = Modifier
        .size(40.dp)
        .clip(CircleShape)
        .background(accent.copy(alpha = 0.14f)),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = accent,
        modifier = Modifier.size(22.dp),
      )
    }
  }
}

@Composable
private fun RaisedDevicePanel(
  state: PairingUiState,
  stageAccent: Color,
  manageMode: Boolean,
  isConnected: Boolean,
  connectedHostKey: String?,
  connectingHostKey: String?,
  onHostClick: (DiscoveredHost) -> Unit,
  onForgetSavedHost: (SavedHost) -> Unit,
  onManualIpClick: () -> Unit,
  onDisconnectClick: () -> Unit,
  isWideCard: Boolean,
  modifier: Modifier = Modifier,
) {
  val savedKeys = remember(state.savedHosts) {
    state.savedHosts.map { hostKey(it.address, it.tcpPort) }.toSet()
  }
  val sortedNearbyHosts = remember(state.hosts, connectedHostKey) {
    state.hosts.sortedByDescending { hostKey(it.address, it.tcpPort) == connectedHostKey }
  }
  val savedOnlyHosts = remember(state.hosts, state.savedHosts, connectedHostKey) {
    val nearbyKeys = state.hosts.map { hostKey(it.address, it.tcpPort) }.toSet()
    state.savedHosts
      .filterNot { hostKey(it.address, it.tcpPort) in nearbyKeys }
      .sortedByDescending { hostKey(it.address, it.tcpPort) == connectedHostKey }
  }

  val panelShape = if (isWideCard) {
    RoundedCornerShape(26.dp)
  } else {
    RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
  }

  val panelTitle = when {
    sortedNearbyHosts.isNotEmpty() -> "DISCOVERED NEARBY (${sortedNearbyHosts.size})"
    savedOnlyHosts.isNotEmpty() -> "SAVED HOSTS (${savedOnlyHosts.size})"
    else -> "NEARBY UBUNTU PCS"
  }

  Column(
    modifier = modifier
      .clip(panelShape)
      .background(AexDeckColors.SlateSurface)
      .border(
        width = 1.dp,
        brush = Brush.verticalGradient(
          colors = listOf(
            stageAccent.copy(alpha = 0.34f),
            AexDeckColors.SlateBorder.copy(alpha = 0.65f),
            if (isWideCard) AexDeckColors.SlateBorder.copy(alpha = 0.25f) else Color.Transparent,
          ),
        ),
        shape = panelShape,
      ),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    val innerWidthModifier = if (isWideCard) {
      Modifier.fillMaxWidth()
    } else {
      Modifier
        .widthIn(max = 640.dp)
        .fillMaxWidth()
    }

    if (!isWideCard) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 10.dp),
        contentAlignment = Alignment.Center,
      ) {
        Box(
          modifier = Modifier
            .width(36.dp)
            .height(4.dp)
            .clip(RoundedCornerShape(50))
            .background(AexDeckColors.SlateBorder),
        )
      }
    }

    // Panel header
    Text(
      text = panelTitle,
      style = MaterialTheme.typography.labelSmall.copy(
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.9.sp,
      ),
      color = AexDeckColors.TextSecondary,
      modifier = innerWidthModifier.padding(
        start = 20.dp,
        end = 20.dp,
        top = if (isWideCard) 18.dp else 14.dp,
        bottom = 10.dp,
      ),
    )

    val hostListState = rememberLazyListState()
    Box(
      modifier = innerWidthModifier
        .weight(1f, fill = isWideCard),
    ) {
      LazyColumn(
        state = hostListState,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (sortedNearbyHosts.isNotEmpty()) {
          items(
            items = sortedNearbyHosts,
            key = { "nearby:${hostKey(it.address, it.tcpPort)}" },
          ) { host ->
            val key = hostKey(host.address, host.tcpPort)
            DiscoveredHostCard(
              host = host,
              isConnected = key == connectedHostKey,
              isConnecting = key == connectingHostKey,
              isSaved = key in savedKeys,
              onClick = { onHostClick(host) },
            )
          }
        }

        if (savedOnlyHosts.isNotEmpty()) {
          if (sortedNearbyHosts.isNotEmpty()) {
            item(key = "hdr_saved") {
              Text(
                text = "SAVED HOSTS (${savedOnlyHosts.size})",
                style = MaterialTheme.typography.labelSmall.copy(
                  fontWeight = FontWeight.Bold,
                  letterSpacing = 0.9.sp,
                ),
                color = AexDeckColors.TextMuted,
                modifier = Modifier.padding(start = 2.dp, top = 6.dp),
              )
            }
          }
          items(
            items = savedOnlyHosts,
            key = { "saved:${hostKey(it.address, it.tcpPort)}" },
          ) { saved ->
            val key = hostKey(saved.address, saved.tcpPort)
            SavedHostCard(
              savedHost = saved,
              isConnected = key == connectedHostKey,
              isConnecting = key == connectingHostKey,
              onClick = { onHostClick(saved.toDiscoveredHost()) },
              onForgetClick = { onForgetSavedHost(saved) },
            )
          }
        }

        if (sortedNearbyHosts.isEmpty() && savedOnlyHosts.isEmpty()) {
          item(key = "empty_state") {
            if (state.isDiscovering) {
              ScanningPlaceholderCard(udpDiscoveryPort = state.udpDiscoveryPort)
            } else {
              EmptyHostsCard(isLocalNetworkAvailable = state.isLocalNetworkAvailable)
            }
          }
        }
      }

      Box(modifier = Modifier.matchParentSize()) {
        AexDeckScrollbarOverlay(
          listState = hostListState,
          modifier = Modifier.align(Alignment.CenterEnd),
        )
      }
    }

    HorizontalDivider(color = AexDeckColors.SlateBorder.copy(alpha = 0.65f))

    PairingBottomDock(
      showDisconnect = manageMode && isConnected,
      onDisconnectClick = onDisconnectClick,
      onManualIpClick = onManualIpClick,
      modifier = innerWidthModifier
        .then(if (isWideCard) Modifier else Modifier.navigationBarsPadding())
        .padding(horizontal = 18.dp, vertical = 14.dp),
    )
  }
}

@Composable
private fun DiscoveredHostCard(
  host: DiscoveredHost,
  isConnected: Boolean,
  isConnecting: Boolean,
  isSaved: Boolean,
  onClick: () -> Unit,
) {
  val accent = when {
    isConnected -> AexDeckColors.EmeraldConnected
    isConnecting -> AexDeckColors.AmberPending
    else -> AexDeckColors.UbuntuCoral
  }
  val borderColor = when {
    isConnected -> AexDeckColors.EmeraldConnected.copy(alpha = 0.65f)
    isConnecting -> AexDeckColors.AmberPending.copy(alpha = 0.6f)
    else -> AexDeckColors.SlateBorder
  }
  val sourceLabel = when (host.source.lowercase()) {
    "mdns" -> "mDNS"
    else -> host.source.uppercase()
  }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(AexDeckColors.SlateBg)
      .border(1.dp, borderColor, RoundedCornerShape(16.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 14.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(
      modifier = Modifier
        .size(40.dp)
        .clip(CircleShape)
        .background(accent.copy(alpha = 0.14f)),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Rounded.Computer,
        contentDescription = host.name,
        tint = accent,
        modifier = Modifier.size(20.dp),
      )
    }

    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = host.name,
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = AexDeckColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        if (isSaved) {
          BadgePill(
            text = "Saved",
            textColor = AexDeckColors.EmeraldConnected,
            backgroundColor = AexDeckColors.EmeraldConnected.copy(alpha = 0.14f),
          )
        }
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = formatHostEndpoint(host.address, host.tcpPort),
          style = MaterialTheme.typography.bodySmall,
          fontFamily = UbuntuMonoFontFamily,
          color = AexDeckColors.TextSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        if (sourceLabel.isNotBlank()) {
          BadgePill(
            text = sourceLabel,
            textColor = AexDeckColors.TextSecondary,
            backgroundColor = AexDeckColors.SlateSurfaceHigh,
          )
        }
      }
    }

    when {
      isConnected -> {
        BadgePill(
          text = "Active",
          textColor = AexDeckColors.EmeraldConnected,
          backgroundColor = AexDeckColors.EmeraldConnected.copy(alpha = 0.16f),
          horizontalPadding = 9.dp,
          verticalPadding = 4.dp,
        )
      }
      isConnecting -> {
        BadgePill(
          text = "Connecting",
          textColor = AexDeckColors.AmberPending,
          backgroundColor = AexDeckColors.AmberPending.copy(alpha = 0.16f),
          horizontalPadding = 9.dp,
          verticalPadding = 4.dp,
        )
      }
      else -> {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Text(
            text = "Connect",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = AexDeckColors.UbuntuCoral,
          )
          Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = AexDeckColors.UbuntuCoral,
            modifier = Modifier.size(18.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun SavedHostCard(
  savedHost: SavedHost,
  isConnected: Boolean,
  isConnecting: Boolean,
  onClick: () -> Unit,
  onForgetClick: () -> Unit,
) {
  val borderColor = when {
    isConnected -> AexDeckColors.EmeraldConnected.copy(alpha = 0.65f)
    isConnecting -> AexDeckColors.AmberPending.copy(alpha = 0.6f)
    else -> AexDeckColors.SlateBorder
  }
  val badgeBg = when {
    isConnected -> AexDeckColors.EmeraldConnected.copy(alpha = 0.14f)
    isConnecting -> AexDeckColors.AmberPending.copy(alpha = 0.14f)
    else -> AexDeckColors.SlateSurfaceHigh
  }
  val iconTint = when {
    isConnected -> AexDeckColors.EmeraldConnected
    isConnecting -> AexDeckColors.AmberPending
    else -> AexDeckColors.TextSecondary
  }
  val subtitle = if (isConnected) {
    "${formatHostEndpoint(savedHost.address, savedHost.tcpPort)} · SAVED"
  } else {
    "${formatHostEndpoint(savedHost.address, savedHost.tcpPort)} · OFFLINE / SAVED"
  }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(AexDeckColors.SlateBg)
      .border(1.dp, borderColor, RoundedCornerShape(16.dp))
      .clickable(onClick = onClick)
      .padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(
      modifier = Modifier
        .size(40.dp)
        .clip(CircleShape)
        .background(badgeBg),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Rounded.History,
        contentDescription = savedHost.name,
        tint = iconTint,
        modifier = Modifier.size(20.dp),
      )
    }

    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Text(
        text = savedHost.name,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        color = AexDeckColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        fontFamily = UbuntuMonoFontFamily,
        color = AexDeckColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      when {
        isConnected -> {
          BadgePill(
            text = "Active",
            textColor = AexDeckColors.EmeraldConnected,
            backgroundColor = AexDeckColors.EmeraldConnected.copy(alpha = 0.16f),
            horizontalPadding = 8.dp,
            verticalPadding = 4.dp,
          )
        }
        isConnecting -> {
          BadgePill(
            text = "Connecting",
            textColor = AexDeckColors.AmberPending,
            backgroundColor = AexDeckColors.AmberPending.copy(alpha = 0.16f),
            horizontalPadding = 8.dp,
            verticalPadding = 4.dp,
          )
        }
        else -> {
          Text(
            text = "Connect",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = AexDeckColors.UbuntuCoral,
          )
        }
      }

      val canForget = !isConnected && !isConnecting
      IconButton(
        onClick = onForgetClick,
        enabled = canForget,
        modifier = Modifier.size(36.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.DeleteOutline,
          contentDescription = "Forget ${savedHost.name}",
          tint = if (canForget) AexDeckColors.TextMuted else AexDeckColors.TextMuted.copy(alpha = 0.32f),
          modifier = Modifier.size(19.dp),
        )
      }
    }
  }
}

@Composable
private fun BadgePill(
  text: String,
  textColor: Color,
  backgroundColor: Color,
  horizontalPadding: Dp = 7.dp,
  verticalPadding: Dp = 2.dp,
) {
  Box(
    modifier = Modifier
      .clip(RoundedCornerShape(50))
      .background(backgroundColor)
      .padding(horizontal = horizontalPadding, vertical = verticalPadding),
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
      color = textColor,
      maxLines = 1,
      softWrap = false,
    )
  }
}

@Composable
private fun ScanningPlaceholderCard(udpDiscoveryPort: Int) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(AexDeckColors.SlateBg)
      .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(16.dp))
      .padding(horizontal = 16.dp, vertical = 18.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    CircularProgressIndicator(
      modifier = Modifier.size(22.dp),
      color = AexDeckColors.UbuntuCoral,
      strokeWidth = 2.4.dp,
    )
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = "Looking for AEXDeck...",
        style = MaterialTheme.typography.titleSmall,
        color = AexDeckColors.TextPrimary,
      )
      Text(
        text = "Listening via mDNS & UDP :$udpDiscoveryPort",
        style = MaterialTheme.typography.bodySmall,
        fontFamily = UbuntuMonoFontFamily,
        color = AexDeckColors.TextSecondary,
      )
    }
  }
}

@Composable
private fun EmptyHostsCard(isLocalNetworkAvailable: Boolean) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(AexDeckColors.SlateBg)
      .border(
        width = 1.dp,
        color = if (isLocalNetworkAvailable) AexDeckColors.SlateBorder else AexDeckColors.RoseError.copy(alpha = 0.45f),
        shape = RoundedCornerShape(16.dp),
      )
      .padding(horizontal = 16.dp, vertical = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Box(
      modifier = Modifier
        .size(40.dp)
        .clip(CircleShape)
        .background(
          if (isLocalNetworkAvailable) AexDeckColors.SlateSurfaceHigh else AexDeckColors.RoseError.copy(alpha = 0.14f),
        ),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = if (isLocalNetworkAvailable) Icons.Rounded.Radar else Icons.Rounded.WifiOff,
        contentDescription = null,
        tint = if (isLocalNetworkAvailable) AexDeckColors.TextSecondary else AexDeckColors.RoseError,
        modifier = Modifier.size(20.dp),
      )
    }

    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Text(
        text = if (isLocalNetworkAvailable) "No Ubuntu hosts found" else "Wi-Fi or LAN required",
        style = MaterialTheme.typography.titleSmall,
        color = AexDeckColors.TextPrimary,
      )
      Text(
        text = "Make sure AEXDeck is running on your PC and both devices share the same Wi-Fi or LAN.",
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextSecondary,
      )
    }
  }
}

@Composable
private fun PairingBottomDock(
  showDisconnect: Boolean,
  onDisconnectClick: () -> Unit,
  onManualIpClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  if (showDisconnect) {
    Row(
      modifier = modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      OutlinedButton(
        onClick = onDisconnectClick,
        modifier = Modifier
          .weight(1f)
          .height(48.dp),
        shape = RoundedCornerShape(15.dp),
        border = BorderStroke(1.dp, AexDeckColors.RoseError.copy(alpha = 0.55f)),
        colors = ButtonDefaults.outlinedButtonColors(
          containerColor = AexDeckColors.RoseError.copy(alpha = 0.12f),
          contentColor = Color(0xFFFCA5A5),
        ),
      ) {
        Icon(
          imageVector = Icons.Rounded.PowerSettingsNew,
          contentDescription = null,
          tint = AexDeckColors.RoseError,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = "Disconnect",
          style = MaterialTheme.typography.labelLarge,
          color = Color(0xFFFCA5A5),
        )
      }

      OutlinedButton(
        onClick = onManualIpClick,
        modifier = Modifier
          .weight(1f)
          .height(48.dp),
        shape = RoundedCornerShape(15.dp),
        border = BorderStroke(1.dp, AexDeckColors.SlateBorder),
      ) {
        Icon(
          imageVector = Icons.Rounded.Terminal,
          contentDescription = null,
          tint = AexDeckColors.TextPrimary,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = "Manual IP",
          style = MaterialTheme.typography.labelLarge,
          color = AexDeckColors.TextPrimary,
        )
      }
    }
  } else {
    OutlinedButton(
      onClick = onManualIpClick,
      modifier = modifier
        .fillMaxWidth()
        .height(48.dp),
      shape = RoundedCornerShape(15.dp),
      border = BorderStroke(1.dp, AexDeckColors.SlateBorder),
    ) {
      Icon(
        imageVector = Icons.Rounded.Terminal,
        contentDescription = null,
        tint = AexDeckColors.TextPrimary,
        modifier = Modifier.size(18.dp),
      )
      Spacer(modifier = Modifier.width(8.dp))
      Text(
        text = "Connect via IP Address",
        style = MaterialTheme.typography.labelLarge,
        color = AexDeckColors.TextPrimary,
      )
    }
  }
}

private fun hostKey(address: String, tcpPort: Int): String = "$address:$tcpPort"

private fun formatHostEndpoint(address: String, tcpPort: Int): String =
  if (address.contains(':') && !address.startsWith('[')) {
    "[$address]:$tcpPort"
  } else {
    "$address:$tcpPort"
  }
