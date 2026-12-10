package com.aexdeck.client.presentation.common

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.aexdeck.client.domain.model.DeviceBatterySnapshot

fun Intent?.toDeviceBatterySnapshot(): DeviceBatterySnapshot {
  if (this == null) return DeviceBatterySnapshot()
  val level = getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
  val scale = getIntExtra(BatteryManager.EXTRA_SCALE, -1)
  val percent = if (level >= 0 && scale > 0) {
    ((level * 100f) / scale).toInt().coerceIn(0, 100)
  } else {
    null
  }
  val status = getIntExtra(BatteryManager.EXTRA_STATUS, -1)
  val plugged = getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
  val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
    status == BatteryManager.BATTERY_STATUS_FULL ||
    plugged != 0
  return DeviceBatterySnapshot(percent = percent, isCharging = isCharging)
}

@Composable
fun rememberDeviceBatterySnapshot(): State<DeviceBatterySnapshot> {
  val context = LocalContext.current
  val state = remember {
    val sticky = runCatching {
      ContextCompat.registerReceiver(
        context,
        null,
        IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        ContextCompat.RECEIVER_NOT_EXPORTED,
      )
    }.getOrNull()
    mutableStateOf(sticky.toDeviceBatterySnapshot())
  }

  DisposableEffect(context) {
    val receiver = object : BroadcastReceiver() {
      override fun onReceive(ctx: Context?, intent: Intent?) {
        state.value = intent.toDeviceBatterySnapshot()
      }
    }
    val sticky = runCatching {
      ContextCompat.registerReceiver(
        context,
        receiver,
        IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        ContextCompat.RECEIVER_NOT_EXPORTED,
      )
    }.getOrNull()
    if (sticky != null) {
      state.value = sticky.toDeviceBatterySnapshot()
    }
    onDispose {
      runCatching { context.unregisterReceiver(receiver) }
    }
  }

  return state
}
