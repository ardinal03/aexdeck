package com.aexdeck.client.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.aexdeck.client.data.notifications.DesktopNotificationPoster
import com.aexdeck.client.domain.repository.NotificationMirrorRepository
import com.aexdeck.client.domain.repository.PreferencesRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

@AndroidEntryPoint
class NotificationMuteActionReceiver : BroadcastReceiver() {

  @Inject lateinit var preferencesRepository: PreferencesRepository
  @Inject lateinit var notificationMirrorRepository: NotificationMirrorRepository
  @Inject lateinit var poster: DesktopNotificationPoster

  override fun onReceive(context: Context?, intent: Intent?) {
    if (intent?.action != ACTION_MUTE_APP) return
    val appName = intent.getStringExtra(EXTRA_APP_NAME)?.trim().orEmpty()
    val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
    if (notifId >= 0) {
      poster.cancel(notifId)
    }
    if (appName.isEmpty()) return

    val pendingResult = goAsync()
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
      try {
        withTimeoutOrNull(MUTE_ACTION_TIMEOUT_MS) {
          try {
            preferencesRepository.setNotificationAppMuted(appName, true)
            notificationMirrorRepository.removeAppFromHistory(appName)
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            Timber.w(e, "Failed to mute notification app %s", appName)
          }
        }
      } finally {
        pendingResult.finish()
      }
    }
  }

  companion object {
    const val ACTION_MUTE_APP = "com.aexdeck.client.action.MUTE_DESKTOP_NOTIFICATION_APP"
    const val EXTRA_APP_NAME = "extra_app_name"
    const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    private const val MUTE_ACTION_TIMEOUT_MS = 5_000L
  }
}
