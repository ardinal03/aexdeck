package com.ucp.client.presentation.connection

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DiscoveredHost

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionScreen(
  viewModel: ConnectionViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text("UCP Client (ucp-1)") },
        actions = {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(end = 12.dp),
          ) {
            Text(
              text = if (state.devMode) "Dev" else "Prod",
              style = MaterialTheme.typography.labelLarge,
              modifier = Modifier.padding(end = 6.dp),
            )
            Switch(
              checked = state.devMode,
              onCheckedChange = viewModel::toggleDevMode,
            )
          }
        },
      )
    },
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      StatusCard(
        state = state,
        onPing = viewModel::ping,
        onLockScreen = viewModel::sendLockScreenMacro,
        onDisconnect = viewModel::disconnect,
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Button(
          onClick = viewModel::discoverHosts,
          enabled = !state.isDiscovering,
          modifier = Modifier.weight(1f),
        ) {
          Text(if (state.isDiscovering) "Scanning..." else "Discover Ubuntu")
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        OutlinedTextField(
          value = state.manualAddress,
          onValueChange = viewModel::updateManualAddress,
          label = { Text("Fallback IP (port ${state.defaultTcpPort})") },
          singleLine = true,
          modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = viewModel::connectManual) {
          Text("Connect")
        }
      }

      HorizontalDivider()

      Text(
        text = "Discovered Hosts (${state.hosts.size})",
        style = MaterialTheme.typography.titleSmall,
      )

      LazyColumn(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        items(state.hosts, key = { "${it.address}:${it.tcpPort}" }) { host ->
          HostItem(host = host, onConnect = { viewModel.connect(host) })
        }
      }
    }
  }
}

@Composable
private fun StatusCard(
  state: ConnectionUiState,
  onPing: () -> Unit,
  onLockScreen: () -> Unit,
  onDisconnect: () -> Unit,
) {
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      val identity = state.identity
      if (identity != null) {
        Text(
          text = "Device: ${identity.deviceName}",
          style = MaterialTheme.typography.titleSmall,
        )
        Text(
          text = "ID: ${identity.deviceId.take(16)}...",
          style = MaterialTheme.typography.bodySmall,
          fontFamily = FontFamily.Monospace,
        )
      }

      Text(
        text = "Status: ${formatConnectionState(state.connectionState)}",
        style = MaterialTheme.typography.bodyMedium,
      )
      Text(
        text = state.lastMessage,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      if (state.connectionState is ConnectionState.Connected) {
        Spacer(modifier = Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(onClick = onPing) {
            Text("Ping")
          }
          Button(onClick = onLockScreen) {
            Text("Lock Screen")
          }
          OutlinedButton(onClick = onDisconnect) {
            Text("Disconnect")
          }
        }
      }
    }
  }
}

@Composable
private fun HostItem(
  host: DiscoveredHost,
  onConnect: () -> Unit,
) {
  Card(modifier = Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(12.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(text = host.name, style = MaterialTheme.typography.titleSmall)
        Text(
          text = "${host.address}:${host.tcpPort} (${host.source})",
          style = MaterialTheme.typography.bodySmall,
          fontFamily = FontFamily.Monospace,
        )
        if (host.hostId.isNotBlank()) {
          Text(
            text = "Host: ${host.hostId.take(12)}...",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
          )
        }
      }
      Button(onClick = onConnect) {
        Text("Connect")
      }
    }
  }
}

private fun formatConnectionState(state: ConnectionState): String = when (state) {
  ConnectionState.Disconnected -> "Disconnected"
  is ConnectionState.Connecting -> "Connecting to ${state.host.address}:${state.host.tcpPort}..."
  is ConnectionState.PendingApproval -> "Waiting for approval on Ubuntu (${state.hostId.take(10)}...)"
  is ConnectionState.Connected -> "Connected to ${state.host.address}:${state.host.tcpPort}"
  is ConnectionState.Error -> "Error: ${state.message}"
}
