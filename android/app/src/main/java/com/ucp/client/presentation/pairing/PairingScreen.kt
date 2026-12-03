package com.ucp.client.presentation.pairing

import android.Manifest
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.presentation.theme.UcpColors
import kotlinx.coroutines.delay

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun PairingScreen(
  manageMode: Boolean,
  windowWidthSizeClass: WindowWidthSizeClass,
  onNavigateToDashboard: () -> Unit,
  onNavigateBack: () -> Unit,
  onManualDisconnect: () -> Unit,
  viewModel: PairingViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()

  var showManualIpSheet by remember { mutableStateOf(false) }
  var showSettingsSheet by remember { mutableStateOf(false) }
  var showHostListSheet by remember { mutableStateOf(false) }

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

  val isConnected = state.connectionState is ConnectionState.Connected
  val connectedHostKey = (state.connectionState as? ConnectionState.Connected)?.let {
    "${it.host.address}:${it.host.tcpPort}"
  }
  val selectedHostKey = state.selectedHost?.let { "${it.address}:${it.tcpPort}" }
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
    val key = "${host.address}:${host.tcpPort}"
    if (manageMode && key == connectedHostKey) {
      onNavigateBack()
    } else {
      viewModel.connect(host)
    }
  }

  val isWideLayout = windowWidthSizeClass != WindowWidthSizeClass.Compact

  Scaffold(
    containerColor = UcpColors.SlateBg,
    topBar = {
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
              .background(UcpColors.SlateSurface)
              .border(1.dp, UcpColors.SlateBorder, CircleShape),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
              contentDescription = "Back to Dashboard",
              tint = UcpColors.TextPrimary,
              modifier = Modifier.size(20.dp),
            )
          }
          Spacer(modifier = Modifier.width(12.dp))
        }

        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = if (manageMode) "Manage Connection" else "Ubuntu Control",
            style = MaterialTheme.typography.titleLarge,
            color = UcpColors.TextPrimary,
          )
          Text(
            text = "Tap an Ubuntu host on the radar to connect",
            style = MaterialTheme.typography.bodySmall,
            color = UcpColors.TextSecondary,
          )
        }

        if (state.devMode) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(50))
              .background(UcpColors.AmberPending.copy(alpha = 0.16f))
              .border(1.dp, UcpColors.AmberPending.copy(alpha = 0.55f), RoundedCornerShape(50))
              .clickable { showSettingsSheet = true }
              .padding(horizontal = 9.dp, vertical = 4.dp),
          ) {
            Text(
              text = "DEV",
              style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
              ),
              color = UcpColors.AmberPending,
            )
          }
          Spacer(modifier = Modifier.width(8.dp))
        }

        IconButton(
          onClick = { showSettingsSheet = true },
          modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(UcpColors.SlateSurface)
            .border(1.dp, UcpColors.SlateBorder, CircleShape),
        ) {
          Icon(
            imageVector = Icons.Rounded.Settings,
            contentDescription = "Connection Settings",
            tint = UcpColors.TextPrimary,
            modifier = Modifier.size(20.dp),
          )
        }
      }
    },
  ) { innerPadding ->
    if (isWideLayout) {
      Row(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding)
          .padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .padding(vertical = 8.dp),
          contentAlignment = Alignment.Center,
        ) {
          RadarPairingCanvas(
            deviceName = state.identity?.deviceName ?: "Android",
            hosts = state.hosts,
            isDiscovering = state.isDiscovering,
            connectionState = state.connectionState,
            onHostClick = handleHostTap,
            onCenterClick = viewModel::discoverHosts,
            modifier = Modifier
              .sizeIn(maxWidth = 340.dp, maxHeight = 340.dp)
              .aspectRatio(1f, matchHeightConstraintsFirst = true),
          )
        }

        Column(
          modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 12.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
          if (!state.isLocalNetworkAvailable) {
            LocalNetworkOfflineBanner()
          }

          PairingStatusSection(
            state = state,
            onOpenHostList = { showHostListSheet = true },
          )

          PairingActionButtons(
            isDiscovering = state.isDiscovering,
            isLocalNetworkAvailable = state.isLocalNetworkAvailable,
            onScanClick = viewModel::discoverHosts,
            onManualIpClick = { showManualIpSheet = true },
          )
        }
      }
    } else {
      BoxWithConstraints(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding)
          .padding(horizontal = 20.dp),
      ) {
        val isShortPortrait = maxHeight < 460.dp
        if (isShortPortrait) {
          Column(
            modifier = Modifier
              .fillMaxSize()
              .verticalScroll(rememberScrollState())
              .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            if (!state.isLocalNetworkAvailable) {
              LocalNetworkOfflineBanner()
            }

            RadarPairingCanvas(
              deviceName = state.identity?.deviceName ?: "Android",
              hosts = state.hosts,
              isDiscovering = state.isDiscovering,
              connectionState = state.connectionState,
              onHostClick = handleHostTap,
              onCenterClick = viewModel::discoverHosts,
              modifier = Modifier.sizeIn(maxWidth = 260.dp, maxHeight = 260.dp),
            )

            PairingStatusSection(
              state = state,
              onOpenHostList = { showHostListSheet = true },
            )

            PairingActionButtons(
              isDiscovering = state.isDiscovering,
              isLocalNetworkAvailable = state.isLocalNetworkAvailable,
              onScanClick = viewModel::discoverHosts,
              onManualIpClick = { showManualIpSheet = true },
            )
          }
        } else {
          Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            if (!state.isLocalNetworkAvailable) {
              LocalNetworkOfflineBanner()
            }

            Box(
              modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(vertical = 8.dp),
              contentAlignment = Alignment.Center,
            ) {
              RadarPairingCanvas(
                deviceName = state.identity?.deviceName ?: "Android",
                hosts = state.hosts,
                isDiscovering = state.isDiscovering,
                connectionState = state.connectionState,
                onHostClick = handleHostTap,
                onCenterClick = viewModel::discoverHosts,
                modifier = Modifier.sizeIn(maxWidth = 340.dp, maxHeight = 340.dp),
              )
            }

            PairingStatusSection(
              state = state,
              onOpenHostList = { showHostListSheet = true },
            )

            Spacer(modifier = Modifier.height(18.dp))

            PairingActionButtons(
              isDiscovering = state.isDiscovering,
              isLocalNetworkAvailable = state.isLocalNetworkAvailable,
              onScanClick = viewModel::discoverHosts,
              onManualIpClick = { showManualIpSheet = true },
              modifier = Modifier.padding(bottom = 18.dp),
            )
          }
        }
      }
    }
  }

  if (state.showPairingSheet) {
    PairingProgressSheet(
      connectionState = state.connectionState,
      selectedHost = state.selectedHost,
      identity = state.identity,
      onCancel = {
        onManualDisconnect()
        viewModel.disconnect()
      },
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
      onToggleDevMode = viewModel::toggleDevMode,
      onDismiss = { showSettingsSheet = false },
    )
  }

  if (showHostListSheet) {
    HostListSheet(
      hosts = state.hosts,
      savedHosts = state.savedHosts,
      connectedHostKey = connectedHostKey,
      onHostClick = handleHostTap,
      onDismiss = { showHostListSheet = false },
    )
  }
}

@Composable
private fun LocalNetworkOfflineBanner() {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(UcpColors.RoseError.copy(alpha = 0.14f))
      .border(1.dp, UcpColors.RoseError.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
      .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icon(
      imageVector = Icons.Rounded.WifiOff,
      contentDescription = null,
      tint = UcpColors.RoseError,
      modifier = Modifier.size(18.dp),
    )
    Text(
      text = "Wi-Fi or LAN required to discover your Ubuntu PC",
      style = MaterialTheme.typography.bodySmall,
      color = Color(0xFFFCA5A5),
    )
  }
}

@Composable
private fun PairingStatusSection(
  state: PairingUiState,
  onOpenHostList: () -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      val dotColor = when {
        !state.isLocalNetworkAvailable -> UcpColors.RoseError
        state.isDiscovering -> UcpColors.UbuntuCoral
        state.hosts.isNotEmpty() -> UcpColors.EmeraldConnected
        else -> UcpColors.TextMuted
      }
      Box(
        modifier = Modifier
          .size(8.dp)
          .clip(CircleShape)
          .background(dotColor),
      )
      Text(
        text = state.lastMessage,
        style = MaterialTheme.typography.bodyMedium,
        color = UcpColors.TextSecondary,
        textAlign = TextAlign.Center,
      )
    }

    val totalChoices = state.hosts.size + state.savedHosts.size
    if (totalChoices > 0) {
      Row(
        modifier = Modifier
          .clip(RoundedCornerShape(50))
          .background(UcpColors.SlateSurface)
          .border(1.dp, UcpColors.SlateBorder, RoundedCornerShape(50))
          .clickable(onClick = onOpenHostList)
          .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = if (state.hosts.isNotEmpty()) {
            "View hosts (${state.hosts.size} nearby)"
          } else {
            "Recent hosts (${state.savedHosts.size})"
          },
          style = MaterialTheme.typography.labelMedium,
          color = UcpColors.TextPrimary,
        )
        Icon(
          imageVector = Icons.Rounded.ChevronRight,
          contentDescription = null,
          tint = UcpColors.TextSecondary,
          modifier = Modifier.size(16.dp),
        )
      }
    }
  }
}

@Composable
private fun PairingActionButtons(
  isDiscovering: Boolean,
  isLocalNetworkAvailable: Boolean,
  onScanClick: () -> Unit,
  onManualIpClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Button(
      onClick = onScanClick,
      enabled = !isDiscovering && isLocalNetworkAvailable,
      modifier = Modifier
        .weight(1.25f)
        .height(52.dp),
      shape = RoundedCornerShape(16.dp),
      colors = ButtonDefaults.buttonColors(
        containerColor = UcpColors.UbuntuOrange,
        contentColor = Color.White,
        disabledContainerColor = UcpColors.UbuntuOrange.copy(alpha = 0.4f),
        disabledContentColor = Color.White.copy(alpha = 0.8f),
      ),
    ) {
      if (isDiscovering) {
        CircularProgressIndicator(
          modifier = Modifier.size(18.dp),
          color = Color.White,
          strokeWidth = 2.dp,
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text("Scanning...", style = MaterialTheme.typography.labelLarge)
      } else {
        Icon(
          imageVector = Icons.Rounded.Radar,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text("Scan Again", style = MaterialTheme.typography.labelLarge)
      }
    }

    OutlinedButton(
      onClick = onManualIpClick,
      modifier = Modifier
        .weight(1f)
        .height(52.dp),
      shape = RoundedCornerShape(16.dp),
    ) {
      Icon(
        imageVector = Icons.Rounded.Terminal,
        contentDescription = null,
        tint = UcpColors.TextPrimary,
        modifier = Modifier.size(18.dp),
      )
      Spacer(modifier = Modifier.width(6.dp))
      Text("Manual IP", color = UcpColors.TextPrimary, style = MaterialTheme.typography.labelLarge)
    }
  }
}
