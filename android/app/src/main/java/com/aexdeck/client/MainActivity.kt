package com.aexdeck.client

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DeviceBatterySnapshot
import com.aexdeck.client.domain.model.KeepScreenAwakePolicy
import com.aexdeck.client.domain.repository.NotificationMirrorRepository
import com.aexdeck.client.presentation.common.toDeviceBatterySnapshot
import com.aexdeck.client.presentation.navigation.AexDeckNavHost
import com.aexdeck.client.presentation.session.AppSessionViewModel
import com.aexdeck.client.presentation.theme.AexDeckTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

  @Inject lateinit var notificationMirrorRepository: NotificationMirrorRepository

  private val sessionViewModel: AppSessionViewModel by viewModels()
  private val deviceBatteryFlow = MutableStateFlow(DeviceBatterySnapshot())
  private var batteryReceiverRegistered = false

  private val batteryReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
      deviceBatteryFlow.value = intent.toDeviceBatterySnapshot()
    }
  }

  @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
  override fun onCreate(savedInstanceState: Bundle?) {
    val splashScreen = installSplashScreen()
    splashScreen.setKeepOnScreenCondition { !sessionViewModel.isReady.value }

    super.onCreate(savedInstanceState)
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
    )

    observeKeepScreenAwake()
    handleNotificationIntent(intent)

    setContent {
      val windowSizeClass = calculateWindowSizeClass(this)
      AexDeckTheme {
        AexDeckNavHost(
          sessionViewModel = sessionViewModel,
          windowWidthSizeClass = windowSizeClass.widthSizeClass,
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleNotificationIntent(intent)
  }

  override fun onStart() {
    super.onStart()
    registerBatteryReceiver()
  }

  override fun onStop() {
    unregisterBatteryReceiver()
    applyKeepScreenOn(false)
    super.onStop()
  }

  private fun observeKeepScreenAwake() {
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.STARTED) {
        combine(
          sessionViewModel.connectionState,
          sessionViewModel.preferences,
          deviceBatteryFlow,
        ) { connectionState, prefs, battery ->
          KeepScreenAwakePolicy.shouldKeepScreenAwake(
            enabled = prefs.keepScreenAwake,
            isConnected = connectionState is ConnectionState.Connected,
            batteryPercent = battery.percent,
            isCharging = battery.isCharging,
            minBatteryPercent = prefs.keepScreenAwakeMinBatteryPercent,
          )
        }
          .distinctUntilChanged()
          .collect { shouldKeepAwake ->
            applyKeepScreenOn(shouldKeepAwake)
          }
      }
    }
  }

  private fun registerBatteryReceiver() {
    if (batteryReceiverRegistered) return
    val sticky = runCatching {
      ContextCompat.registerReceiver(
        this,
        batteryReceiver,
        IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        ContextCompat.RECEIVER_NOT_EXPORTED,
      )
    }.getOrNull()
    batteryReceiverRegistered = true
    if (sticky != null) {
      deviceBatteryFlow.value = sticky.toDeviceBatterySnapshot()
    }
  }

  private fun unregisterBatteryReceiver() {
    if (!batteryReceiverRegistered) return
    batteryReceiverRegistered = false
    runCatching { unregisterReceiver(batteryReceiver) }
  }

  private fun applyKeepScreenOn(keepOn: Boolean) {
    if (keepOn) {
      window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    } else {
      window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
  }

  private fun handleNotificationIntent(intent: Intent?) {
    if (intent?.getBooleanExtra(EXTRA_OPEN_NOTIFICATION_HISTORY, false) == true) {
      intent.removeExtra(EXTRA_OPEN_NOTIFICATION_HISTORY)
      notificationMirrorRepository.requestOpenHistorySheet()
    }
  }

  companion object {
    const val EXTRA_OPEN_NOTIFICATION_HISTORY = "extra_open_notification_history"
  }
}
