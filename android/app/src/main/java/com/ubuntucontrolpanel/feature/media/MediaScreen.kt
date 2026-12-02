package com.ubuntucontrolpanel.feature.media

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ubuntucontrolpanel.core.designsystem.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaScreen(
    viewModel: MediaViewModel,
    onNavigateBack: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Audio & Media Controller",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                actions = {
                    IconButton(onClick = { viewModel.refreshAll() }) {
                        Text("↻", color = AccentCyan, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = DarkSurface
                )
            )
        },
        containerColor = DarkBackground
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Master Volume Card
            val audio = uiState.audioStatus
            val volume = audio?.volumePercent ?: 50
            val isMuted = audio?.isMuted ?: false

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, DarkBorder, RoundedCornerShape(12.dp)),
                colors = CardDefaults.cardColors(containerColor = DarkSurface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                "Master Volume",
                                color = TextPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (audio?.activeSink != null) {
                                Text(
                                    "Sink: ${audio.activeSink}",
                                    color = TextMuted,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        Text(
                            if (isMuted) "MUTED (0%)" else "$volume%",
                            color = if (isMuted) AccentRed else AccentGreen,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Slider(
                        value = volume.toFloat(),
                        onValueChange = { viewModel.setVolume(it.toInt(), debounce = true) },
                        onValueChangeFinished = { viewModel.onVolumeChangeFinished() },
                        valueRange = 0f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = if (isMuted) AccentRed else AccentCyan,
                            activeTrackColor = if (isMuted) AccentRed else AccentCyan,
                            inactiveTrackColor = DarkSurfaceVariant
                        )
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = { viewModel.adjustVolume(-5) },
                            colors = ButtonDefaults.buttonColors(containerColor = DarkSurfaceVariant, contentColor = TextPrimary),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("-5%", fontWeight = FontWeight.Bold)
                        }

                        Button(
                            onClick = { viewModel.adjustVolume(+5) },
                            colors = ButtonDefaults.buttonColors(containerColor = DarkSurfaceVariant, contentColor = TextPrimary),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("+5%", fontWeight = FontWeight.Bold)
                        }

                        Button(
                            onClick = { viewModel.toggleMute() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isMuted) AccentRed else AccentYellow,
                                contentColor = Color.Black
                            ),
                            modifier = Modifier
                                .weight(1.5f)
                                .height(48.dp)
                        ) {
                            Text(if (isMuted) "🔇 Unmute" else "🔊 Mute", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // MPRIS Media Player Card
            val media = uiState.mediaStatus
            val track = media?.track
            val player = media?.playerName ?: "Media Player"
            val status = media?.playbackStatus ?: "Stopped"

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, DarkBorder, RoundedCornerShape(12.dp)),
                colors = CardDefaults.cardColors(containerColor = DarkSurface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Now Playing ($player)",
                            color = TextSecondary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )

                        Box(
                            modifier = Modifier
                                .background(
                                    if (status == "Playing") AccentGreen.copy(alpha = 0.2f) else DarkSurfaceVariant,
                                    RoundedCornerShape(4.dp)
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                status.uppercase(),
                                color = if (status == "Playing") AccentGreen else TextMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(vertical = 16.dp)
                    ) {
                        Text(
                            "🎵",
                            fontSize = 48.sp,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                        Text(
                            track?.title ?: "No Track Playing",
                            color = TextPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            track?.artist ?: "Unknown Artist",
                            color = AccentCyan,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                        if (!track?.album.isNullOrEmpty()) {
                            Text(
                                track?.album ?: "",
                                color = TextMuted,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    // Playback Controls Row
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.controlMedia("previous") },
                            modifier = Modifier
                                .weight(1f)
                                .height(56.dp),
                            border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(DarkBorder))
                        ) {
                            Text("⏮ Prev", color = TextPrimary, fontSize = 16.sp)
                        }

                        Button(
                            onClick = { viewModel.controlMedia("play-pause") },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black),
                            modifier = Modifier
                                .weight(1.5f)
                                .height(56.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                if (status == "Playing") "⏸ Pause" else "▶ Play",
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp
                            )
                        }

                        OutlinedButton(
                            onClick = { viewModel.controlMedia("next") },
                            modifier = Modifier
                                .weight(1f)
                                .height(56.dp),
                            border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(DarkBorder))
                        ) {
                            Text("Next ⏭", color = TextPrimary, fontSize = 16.sp)
                        }

                        OutlinedButton(
                            onClick = { viewModel.controlMedia("stop") },
                            modifier = Modifier.height(56.dp),
                            border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(DarkBorder))
                        ) {
                            Text("⏹", color = AccentRed, fontSize = 18.sp)
                        }
                    }
                }
            }
        }
    }
}
