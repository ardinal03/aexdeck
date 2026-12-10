package com.aexdeck.client.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.aexdeck.client.MainActivity
import com.aexdeck.client.R
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.repository.ConnectionRepository
import com.aexdeck.client.domain.repository.PreferencesRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Connected-only Foreground Service that keeps the local TLS connection alive while the device
 * screen is locked, and stops immediately once disconnected.
 */
@AndroidEntryPoint
class AexDeckConnectionService : Service() {

  @Inject lateinit var connectionRepository: ConnectionRepository
  @Inject lateinit var preferencesRepository: PreferencesRepository

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var connectionObserverJob: Job? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    ensureNotificationChannel()
  }

  private fun foregroundServiceType(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
    } else {
      0
    }

  private fun stopGracefullyAfterForegroundStart(hostName: String, startId: Int) {
    val notification = buildNotification(hostName)
    runCatching {
      ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, foregroundServiceType())
    }.onFailure { err ->
      Timber.w(err, "Unable to promote AexDeckConnectionService to foreground before stopping")
    }
    runCatching {
      ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }
    stopSelf(startId)
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent == null) {
      stopGracefullyAfterForegroundStart(hostName = "Ubuntu Host", startId = startId)
      return START_NOT_STICKY
    }

    when (intent.action) {
      ACTION_DISCONNECT -> {
        Timber.d("Disconnect triggered from foreground notification")
        connectionRepository.markManualDisconnect()
        serviceScope.launch {
          runCatching { preferencesRepository.setManualDisconnect(true) }
          connectionRepository.disconnect()
          stopSelf(startId)
        }
        return START_NOT_STICKY
      }
      ACTION_STOP -> {
        stopSelf(startId)
        return START_NOT_STICKY
      }
    }

    val hostName = intent.getStringExtra(EXTRA_HOST_NAME).orEmpty().ifBlank { "Ubuntu Host" }
    if (connectionRepository.connectionState.value !is ConnectionState.Connected) {
      stopGracefullyAfterForegroundStart(hostName = hostName, startId = startId)
      return START_NOT_STICKY
    }

    val notification = buildNotification(hostName)
    val promoted = runCatching {
      ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, foregroundServiceType())
      true
    }.onFailure { err ->
      Timber.w(err, "Unable to promote AexDeckConnectionService to foreground; stopping service")
    }.getOrDefault(false)

    if (!promoted) {
      stopSelf(startId)
      return START_NOT_STICKY
    }

    observeConnectionState()
    return START_NOT_STICKY
  }

  override fun onTimeout(startId: Int, fgsType: Int) {
    Timber.w("AexDeckConnectionService hit Android FGS timeout (type=%d); stopping cleanly", fgsType)
    stopSelf(startId)
  }

  private fun observeConnectionState() {
    if (connectionObserverJob?.isActive == true) return
    connectionObserverJob = serviceScope.launch {
      connectionRepository.connectionState.collect { state ->
        if (state is ConnectionState.Disconnected || state is ConnectionState.Error) {
          stopSelf()
        }
      }
    }
  }

  override fun onDestroy() {
    serviceScope.cancel()
    super.onDestroy()
  }

  private fun ensureNotificationChannel() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val channel = NotificationChannel(
      CHANNEL_ID,
      "Active Ubuntu Connection",
      NotificationManager.IMPORTANCE_LOW,
    ).apply {
      description = "Keeps your AEXDeck macropad connected while screen is locked"
      setShowBadge(false)
    }
    manager.createNotificationChannel(channel)
  }

  private fun buildNotification(hostName: String): Notification {
    val openIntent = Intent(this, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val openPending = PendingIntent.getActivity(
      this,
      0,
      openIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val disconnectIntent = Intent(this, AexDeckConnectionService::class.java).apply {
      action = ACTION_DISCONNECT
    }
    val disconnectPending = PendingIntent.getService(
      this,
      1,
      disconnectIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_aexdeck)
      .setContentTitle("Connected to $hostName")
      .setContentText("Ubuntu Macropad session active")
      .setOngoing(true)
      .setSilent(true)
      .setContentIntent(openPending)
      .addAction(0, "Disconnect", disconnectPending)
      .build()
  }

  companion object {
    private const val CHANNEL_ID = "aexdeck_active_session"
    private const val NOTIFICATION_ID = 4101
    private const val ACTION_START = "com.aexdeck.client.action.START_SESSION"
    private const val ACTION_STOP = "com.aexdeck.client.action.STOP_SESSION"
    private const val ACTION_DISCONNECT = "com.aexdeck.client.action.DISCONNECT_SESSION"
    private const val EXTRA_HOST_NAME = "extra_host_name"

    fun start(context: Context, hostName: String) {
      val intent = Intent(context, AexDeckConnectionService::class.java).apply {
        action = ACTION_START
        putExtra(EXTRA_HOST_NAME, hostName)
      }
      runCatching {
        ContextCompat.startForegroundService(context, intent)
      }.onFailure { err ->
        Timber.w(err, "Failed to start AexDeckConnectionService")
      }
    }

    fun stop(context: Context) {
      val intent = Intent(context, AexDeckConnectionService::class.java).apply {
        action = ACTION_STOP
      }
      runCatching {
        context.stopService(intent)
      }.onFailure { err ->
        Timber.w(err, "Failed to stop AexDeckConnectionService")
      }
    }
  }
}
