package com.aexdeck.client.presentation.dashboard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.NotificationsPaused
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aexdeck.client.domain.model.DesktopNotification
import com.aexdeck.client.presentation.theme.UbuntuMonoFontFamily
import com.aexdeck.client.presentation.theme.AexDeckColors

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NotificationHistorySheet(
  notifications: List<DesktopNotification>,
  notificationsEnabled: Boolean,
  mutedApps: Set<String>,
  onToggleEnabled: (Boolean) -> Unit,
  onMuteApp: (String) -> Unit,
  onUnmuteApp: (String) -> Unit,
  onClearAll: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val haptics = LocalHapticFeedback.current
  val sortedMutedApps = mutedApps.sortedBy { it.lowercase() }
  var isSystemPermissionDenied by remember(context) {
    mutableStateOf(isSystemNotificationPermissionDenied(context))
  }
  DisposableEffect(lifecycleOwner, context) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        isSystemPermissionDenied = isSystemNotificationPermissionDenied(context)
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = AexDeckColors.SlateSurface,
    contentColor = AexDeckColors.TextPrimary,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 22.dp)
        .padding(bottom = 26.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      // Header row with Pause/Resume & Clear
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "Ubuntu Notifications",
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = AexDeckColors.TextPrimary,
        )

        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          val pillColor = if (notificationsEnabled) AexDeckColors.EmeraldConnected else AexDeckColors.AmberPending
          Row(
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .background(pillColor.copy(alpha = 0.14f))
              .border(1.dp, pillColor.copy(alpha = 0.36f), RoundedCornerShape(10.dp))
              .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onToggleEnabled(!notificationsEnabled)
              }
              .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
          ) {
            Icon(
              imageVector = if (notificationsEnabled) {
                Icons.Rounded.NotificationsPaused
              } else {
                Icons.Rounded.Notifications
              },
              contentDescription = null,
              tint = pillColor,
              modifier = Modifier.size(14.dp),
            )
            Text(
              text = if (notificationsEnabled) "Pause" else "Resume",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
              color = pillColor,
            )
          }

          if (notifications.isNotEmpty()) {
            Box(
              modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(AexDeckColors.SlateBg)
                .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(10.dp))
                .clickable {
                  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  onClearAll()
                },
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = Icons.Rounded.DeleteSweep,
                contentDescription = "Clear notification history",
                tint = AexDeckColors.TextSecondary,
                modifier = Modifier.size(16.dp),
              )
            }
          }
        }
      }

      // Android 13+ notification permission reminder (non-blocking; history still works)
      if (isSystemPermissionDenied) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(AexDeckColors.AmberPending.copy(alpha = 0.12f))
            .border(1.dp, AexDeckColors.AmberPending.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = "Android notifications disabled",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
              color = AexDeckColors.AmberPending,
            )
            Text(
              text = "History still updates here, or allow notifications in system settings.",
              style = MaterialTheme.typography.labelSmall,
              color = AexDeckColors.TextSecondary,
            )
          }
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(9.dp))
              .background(AexDeckColors.AmberPending.copy(alpha = 0.22f))
              .clickable {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                  putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
                runCatching { context.startActivity(intent) }
              }
              .padding(horizontal = 10.dp, vertical = 6.dp),
          ) {
            Text(
              text = "Enable",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              color = AexDeckColors.AmberPending,
            )
          }
        }
      }

      // Muted Apps 1-tap unmute chips
      if (sortedMutedApps.isNotEmpty()) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(AexDeckColors.SlateBg)
            .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(14.dp))
            .padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = "MUTED APPS (${sortedMutedApps.size})",
            style = MaterialTheme.typography.labelSmall,
            color = AexDeckColors.TextMuted,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            sortedMutedApps.forEach { app ->
              Row(
                modifier = Modifier
                  .clip(CircleShape)
                  .background(AexDeckColors.SlateSurface)
                  .border(1.dp, AexDeckColors.SlateBorder, CircleShape)
                  .clickable {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUnmuteApp(app)
                  }
                  .padding(start = 10.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Text(
                  text = app,
                  style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                  color = AexDeckColors.TextPrimary,
                  maxLines = 1,
                )
                Icon(
                  imageVector = Icons.Rounded.Close,
                  contentDescription = "Unmute $app",
                  tint = AexDeckColors.TextMuted,
                  modifier = Modifier.size(13.dp),
                )
              }
            }
          }
        }
      }

      // History items or empty state
      if (notifications.isEmpty()) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AexDeckColors.SlateBg)
            .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(16.dp))
            .padding(horizontal = 18.dp, vertical = 24.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = if (notificationsEnabled) {
              Icons.Rounded.Notifications
            } else {
              Icons.Rounded.NotificationsOff
            },
            contentDescription = null,
            tint = if (notificationsEnabled) AexDeckColors.TextMuted else AexDeckColors.AmberPending,
            modifier = Modifier.size(24.dp),
          )
          Text(
            text = if (notificationsEnabled) {
              "No desktop notifications yet"
            } else {
              "Notification mirroring is paused"
            },
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = AexDeckColors.TextPrimary,
          )
          Text(
            text = if (notificationsEnabled) {
              "New alerts from Ubuntu will appear here and in your Android shade."
            } else {
              "Tap Resume above to start receiving Ubuntu notifications again."
            },
            style = MaterialTheme.typography.bodySmall,
            color = AexDeckColors.TextSecondary,
          )
        }
      } else {
        LazyColumn(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 380.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(notifications, key = { it.id }) { item ->
            NotificationHistoryRow(
              item = item,
              onMuteApp = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onMuteApp(item.appName)
              },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun NotificationHistoryRow(
  item: DesktopNotification,
  onMuteApp: () -> Unit,
) {
  val isCritical = item.urgency == "critical"
  val borderColor = if (isCritical) {
    AexDeckColors.RoseError.copy(alpha = 0.4f)
  } else {
    AexDeckColors.SlateBorder
  }
  val relTime = formatNotificationRelativeTime(item.timestampSec)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(AexDeckColors.SlateBg)
      .border(1.dp, borderColor, RoundedCornerShape(14.dp))
      .padding(horizontal = 13.dp, vertical = 11.dp),
    verticalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.weight(1f),
      ) {
        Text(
          text = item.appName,
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
          color = if (isCritical) AexDeckColors.RoseError else AexDeckColors.UbuntuCoral,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (relTime != null) {
          Text(
            text = "· $relTime",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = UbuntuMonoFontFamily,
            color = AexDeckColors.TextMuted,
            maxLines = 1,
          )
        }
      }

      Row(
        modifier = Modifier
          .clip(RoundedCornerShape(8.dp))
          .clickable(onClick = onMuteApp)
          .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.NotificationsOff,
          contentDescription = "Mute ${item.appName}",
          tint = AexDeckColors.TextMuted,
          modifier = Modifier.size(13.dp),
        )
        Text(
          text = "Mute",
          style = MaterialTheme.typography.labelSmall,
          color = AexDeckColors.TextMuted,
        )
      }
    }

    if (item.summary.isNotBlank()) {
      Text(
        text = item.summary,
        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
        color = AexDeckColors.TextPrimary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }

    if (item.body.isNotBlank()) {
      Text(
        text = item.body,
        style = MaterialTheme.typography.bodySmall,
        color = AexDeckColors.TextSecondary,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

private fun formatNotificationRelativeTime(
  timestampSec: Long,
  nowEpochSec: Long = System.currentTimeMillis() / 1_000L,
): String? {
  if (timestampSec <= 0L) return null
  val delta = (nowEpochSec - timestampSec).coerceAtLeast(0L)
  return when {
    delta < 45L -> "just now"
    delta < 3_600L -> "${delta / 60L}m ago"
    delta < 86_400L -> "${delta / 3_600L}h ago"
    else -> "${delta / 86_400L}d ago"
  }
}

private fun isSystemNotificationPermissionDenied(context: Context): Boolean =
  !NotificationManagerCompat.from(context).areNotificationsEnabled() ||
    (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(
          context,
          Manifest.permission.POST_NOTIFICATIONS,
        ) != PackageManager.PERMISSION_GRANTED
      )
