package com.aexdeck.client.data.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.aexdeck.client.MainActivity
import com.aexdeck.client.R
import com.aexdeck.client.data.remote.AexDeckTlsClient
import com.aexdeck.client.domain.model.AppPreferences
import com.aexdeck.client.domain.model.DesktopNotification
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.repository.NotificationMirrorRepository
import com.aexdeck.client.domain.repository.PreferencesRepository
import com.aexdeck.client.service.NotificationMuteActionReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

interface DesktopNotificationPoster {
  fun post(notification: DesktopNotification)
  fun cancel(notificationId: Int)
  fun cancelAll() = Unit
}

@Singleton
class AndroidDesktopNotificationPoster @Inject constructor(
  @ApplicationContext private val context: Context,
) : DesktopNotificationPoster {

  private val nextId = AtomicInteger(SEQUENTIAL_ID_MIN)

  override fun post(notification: DesktopNotification) {
    if (!canPostNotifications()) {
      Timber.d("POST_NOTIFICATIONS denied; skipping native notification for %s", notification.appName)
      return
    }
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    ensureChannel(manager)

    val notifId = resolveAndroidNotificationId(notification)
    val openIntent = Intent(context, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      putExtra(MainActivity.EXTRA_OPEN_NOTIFICATION_HISTORY, true)
    }
    val openPending = PendingIntent.getActivity(
      context,
      notifId,
      openIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val muteIntent = Intent(context, NotificationMuteActionReceiver::class.java).apply {
      action = NotificationMuteActionReceiver.ACTION_MUTE_APP
      putExtra(NotificationMuteActionReceiver.EXTRA_APP_NAME, notification.appName)
      putExtra(NotificationMuteActionReceiver.EXTRA_NOTIFICATION_ID, notifId)
    }
    val mutePending = PendingIntent.getBroadcast(
      context,
      notifId + MUTE_ACTION_REQUEST_OFFSET,
      muteIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val title = notification.summary.ifBlank { notification.appName }
    val body = notification.body
    val publicVersion = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_aexdeck)
      .setContentTitle("Ubuntu notification")
      .setContentText("Unlock to view details")
      .build()

    val priority = when (notification.urgency) {
      "critical" -> NotificationCompat.PRIORITY_HIGH
      "low" -> NotificationCompat.PRIORITY_LOW
      else -> NotificationCompat.PRIORITY_DEFAULT
    }

    val builder = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_aexdeck)
      .setSubText(notification.appName)
      .setContentTitle(title)
      .setContentText(body.ifBlank { notification.appName })
      .setAutoCancel(true)
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(publicVersion)
      .setPriority(priority)
      .setGroup(GROUP_KEY)
      .setContentIntent(openPending)
      .addAction(0, "Mute ${notification.appName.take(18)}", mutePending)

    if (body.length > 48) {
      builder.setStyle(NotificationCompat.BigTextStyle().bigText(body))
    }
    if (notification.timestampSec > 0L) {
      builder.setWhen(notification.timestampSec * 1_000L)
      builder.setShowWhen(true)
    }

    runCatching {
      manager.notify(notifId, builder.build())
      val summary = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_aexdeck)
        .setContentTitle("Ubuntu Notifications")
        .setContentText("Desktop notifications mirrored from Ubuntu")
        .setGroup(GROUP_KEY)
        .setGroupSummary(true)
        .setAutoCancel(true)
        .setSilent(true)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setContentIntent(openPending)
        .build()
      manager.notify(SUMMARY_NOTIFICATION_ID, summary)
    }.onFailure { err ->
      Timber.w(err, "Failed to post mirrored desktop notification")
    }
  }

  override fun cancel(notificationId: Int) {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    runCatching {
      manager.cancel(notificationId)
      val hasRemainingMirroredChild = manager.activeNotifications.any { sbn ->
        sbn.id != SUMMARY_NOTIFICATION_ID &&
          sbn.id != notificationId &&
          isMirroredNotification(sbn.id, sbn.notification?.group)
      }
      if (!hasRemainingMirroredChild) {
        manager.cancel(SUMMARY_NOTIFICATION_ID)
      }
    }
  }

  override fun cancelAll() {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    runCatching {
      manager.activeNotifications
        .filter { sbn ->
          sbn.id == SUMMARY_NOTIFICATION_ID || isMirroredNotification(sbn.id, sbn.notification?.group)
        }
        .forEach { sbn ->
          manager.cancel(sbn.id)
        }
      manager.cancel(SUMMARY_NOTIFICATION_ID)
    }
  }

  private fun isMirroredNotification(id: Int, group: String?): Boolean =
    group == GROUP_KEY || id in NOTIFICATION_ID_MIN until NOTIFICATION_ID_MAX

  private fun canPostNotifications(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(
      context,
      Manifest.permission.POST_NOTIFICATIONS,
    ) == PackageManager.PERMISSION_GRANTED
  }

  private fun ensureChannel(manager: NotificationManager) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val channel = NotificationChannel(
      CHANNEL_ID,
      "Ubuntu Notifications",
      NotificationManager.IMPORTANCE_DEFAULT,
    ).apply {
      description = "Mirrored notifications from your Ubuntu desktop"
    }
    manager.createNotificationChannel(channel)
  }

  internal fun resolveAndroidNotificationId(notification: DesktopNotification): Int {
    if (notification.replacesId > 0L) {
      val key = "${notification.appName.trim().lowercase()}:${notification.replacesId}"
      val bucket = (key.hashCode() and 0x7fffffff) % REPLACEABLE_ID_SPAN
      return REPLACEABLE_ID_MIN + bucket
    }
    val candidate = nextId.getAndIncrement()
    if (candidate >= NOTIFICATION_ID_MAX) {
      nextId.set(SEQUENTIAL_ID_MIN)
      return SEQUENTIAL_ID_MIN
    }
    return candidate
  }

  companion object {
    const val CHANNEL_ID = "aexdeck_desktop_notifications"
    private const val GROUP_KEY = "com.aexdeck.client.DESKTOP_NOTIFICATIONS"
    private const val SUMMARY_NOTIFICATION_ID = 5100
    internal const val REPLACEABLE_ID_MIN = 5200
    internal const val REPLACEABLE_ID_SPAN = 20_000
    internal const val SEQUENTIAL_ID_MIN = REPLACEABLE_ID_MIN + REPLACEABLE_ID_SPAN
    private const val SEQUENTIAL_ID_SPAN = 20_000
    private const val NOTIFICATION_ID_MIN = REPLACEABLE_ID_MIN
    internal const val NOTIFICATION_ID_MAX = SEQUENTIAL_ID_MIN + SEQUENTIAL_ID_SPAN
    private const val MUTE_ACTION_REQUEST_OFFSET = 100_000
  }
}

@Singleton
class NotificationMirrorRepositoryImpl @Inject constructor(
  private val tlsClient: AexDeckTlsClient,
  private val preferencesRepository: PreferencesRepository,
  private val poster: DesktopNotificationPoster,
) : NotificationMirrorRepository {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val mirrorLock = Any()

  private val _history = MutableStateFlow<List<DesktopNotification>>(emptyList())
  override val history: StateFlow<List<DesktopNotification>> = _history.asStateFlow()

  private val _hasUnread = MutableStateFlow(false)
  override val hasUnread: StateFlow<Boolean> = _hasUnread.asStateFlow()

  private val _pendingOpenHistorySheet = MutableStateFlow(false)
  override val pendingOpenHistorySheet: StateFlow<Boolean> = _pendingOpenHistorySheet.asStateFlow()

  @Volatile
  private var latestPreferences: AppPreferences = AppPreferences()
  @Volatile
  private var latestExtensionsState: HostExtensionsState =
    runCatching { tlsClient.extensionsState.value }.getOrDefault(HostExtensionsState())
  private val preferencesReady = CompletableDeferred<Unit>()

  init {
    scope.launch {
      try {
        preferencesRepository.preferences
          .catch { emit(AppPreferences()) }
          .collect { prefs ->
            latestPreferences = prefs
            preferencesReady.complete(Unit)
          }
      } finally {
        preferencesReady.complete(Unit)
      }
    }

    scope.launch {
      tlsClient.extensionsState.collect { state ->
        synchronized(mirrorLock) {
          latestExtensionsState = state
          if (state.synced && !state.isExtensionEnabled(HostExtensionsState.EXTENSION_NOTIFICATIONS)) {
            _history.value = emptyList()
            _hasUnread.value = false
            _pendingOpenHistorySheet.value = false
            poster.cancelAll()
          }
        }
      }
    }

    scope.launch {
      tlsClient.notificationEvents.collect { incoming ->
        preferencesReady.await()
        val extState = runCatching { tlsClient.extensionsState.value }.getOrDefault(latestExtensionsState)
        handleIncoming(incoming, latestPreferences, extState)
      }
    }
  }

  internal fun handleIncoming(
    incoming: DesktopNotification,
    prefs: AppPreferences,
    extensionsState: HostExtensionsState = latestExtensionsState,
  ): Boolean = synchronized(mirrorLock) {
    if (extensionsState.synced && !extensionsState.isExtensionEnabled(HostExtensionsState.EXTENSION_NOTIFICATIONS)) {
      return@synchronized false
    }
    val liveExtState = latestExtensionsState
    if (liveExtState.synced && !liveExtState.isExtensionEnabled(HostExtensionsState.EXTENSION_NOTIFICATIONS)) {
      return@synchronized false
    }
    val clientExtState = runCatching { tlsClient.extensionsState.value }.getOrNull()
    if (clientExtState != null &&
      clientExtState.synced &&
      !clientExtState.isExtensionEnabled(HostExtensionsState.EXTENSION_NOTIFICATIONS)
    ) {
      return@synchronized false
    }
    if (!prefs.notificationsEnabled) return@synchronized false
    if (isAppMuted(incoming.appName, prefs.mutedNotificationApps)) return@synchronized false

    _history.update { current ->
      upsertNotificationHistory(current, incoming, MAX_HISTORY_ITEMS)
    }
    _hasUnread.value = true
    poster.post(incoming)
    true
  }

  override fun markAllRead() {
    synchronized(mirrorLock) {
      _hasUnread.value = false
    }
  }

  override fun clearHistory() {
    synchronized(mirrorLock) {
      _history.value = emptyList()
      _hasUnread.value = false
      poster.cancelAll()
    }
  }

  override fun removeAppFromHistory(appName: String) {
    val clean = appName.trim()
    if (clean.isEmpty()) return
    synchronized(mirrorLock) {
      var isEmpty = false
      _history.update { list ->
        val next = list.filterNot { it.appName.equals(clean, ignoreCase = true) }
        isEmpty = next.isEmpty()
        next
      }
      if (isEmpty) {
        _hasUnread.value = false
      }
    }
  }

  override fun clearForHostChange() {
    clearHistory()
  }

  override fun requestOpenHistorySheet() {
    synchronized(mirrorLock) {
      _pendingOpenHistorySheet.value = true
    }
  }

  override fun consumeOpenHistorySheetRequest() {
    synchronized(mirrorLock) {
      _pendingOpenHistorySheet.value = false
    }
  }

  companion object {
    const val MAX_HISTORY_ITEMS = 20

    fun isAppMuted(appName: String, mutedApps: Set<String>): Boolean {
      val clean = appName.trim()
      if (clean.isEmpty()) return false
      return mutedApps.any { it.trim().equals(clean, ignoreCase = true) }
    }

    fun upsertNotificationHistory(
      current: List<DesktopNotification>,
      incoming: DesktopNotification,
      maxItems: Int = MAX_HISTORY_ITEMS,
    ): List<DesktopNotification> {
      val filtered = if (incoming.replacesId > 0L) {
        current.filterNot { existing ->
          existing.replacesId == incoming.replacesId &&
            existing.appName.equals(incoming.appName, ignoreCase = true)
        }
      } else {
        current
      }
      return (listOf(incoming) + filtered).take(maxItems.coerceAtLeast(1))
    }
  }
}
