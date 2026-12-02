package com.ucp.client.presentation.pairing

import android.Manifest
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.ucp.client.presentation.theme.UcpColors
import kotlinx.coroutines.delay

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun PairingScreen(
  manageMode: Boolean,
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

  // Smart Entry: transition smoothly to Dashboard after a connection succeeds
  // (skipped when intentionally opened in manageMode while already connected).
  val isConnected = state.connectionState is ConnectionState.Connected
  LaunchedEffect(isConnected, manageMode, state.showPairingSheet) {
    if (isConnected && !manageMode) {
      if (state.showPairingSheet) {
        delay(800L)
        viewModel.dismissPairingSheet()
      }
      onNavigateToDashboard()
    }
  }

  val connectedHostKey = (state.connectionState as? ConnectionState.Connected)?.let {
    "${it.host.address}:${it.host.tcpPort}"
  }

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
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .navigationBarsPadding()
        .padding(horizontal = 20.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      if (!state.isLocalNetworkAvailable) {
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

      Spacer(modifier = Modifier.weight(0.55f))

      RadarPairingCanvas(
        deviceName = state.identity?.deviceName ?: "Android",
        hosts = state.hosts,
        isDiscovering = state.isDiscovering,
        connectionState = state.connectionState,
        onHostClick = { host ->
          val key = "${host.address}:${host.tcpPort}"
          if (manageMode && key == connectedHostKey) {
            onNavigateBack()
          } else {
            viewModel.connect(host)
          }
        },
        onCenterClick = viewModel::discoverHosts,
      )

      Spacer(modifier = Modifier.weight(0.45f))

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
              .clickable { showHostListSheet = true }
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

      Spacer(modifier = Modifier.height(18.dp))

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Button(
          onClick = viewModel::discoverHosts,
          enabled = !state.isDiscovering && state.isLocalNetworkAvailable,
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
          if (state.isDiscovering) {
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
          onClick = { showManualIpSheet = true },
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
      onDismiss = viewModel::dismissPairingSheet,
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
      onHostClick = viewModel::connect,
      onDismiss = { showHostListSheet = false },
    )
  }
}
