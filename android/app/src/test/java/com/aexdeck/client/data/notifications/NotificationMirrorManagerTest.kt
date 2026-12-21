package com.aexdeck.client.data.notifications

import com.aexdeck.client.data.protocol.AexDeckProtocol
import com.aexdeck.client.data.remote.AexDeckTlsClient
import com.aexdeck.client.domain.model.AppPreferences
import com.aexdeck.client.domain.model.DesktopNotification
import com.aexdeck.client.domain.model.HostExtensionInfo
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.repository.PreferencesRepository
import com.aexdeck.client.presentation.power.formatNetworkSpeed
import com.aexdeck.client.presentation.power.formatResourceBytes
import com.aexdeck.client.presentation.power.formatSystemUptime
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NotificationMirrorManagerTest {

  private lateinit var tlsClient: AexDeckTlsClient
  private lateinit var prefsRepo: PreferencesRepository
  private lateinit var poster: DesktopNotificationPoster
  private lateinit var extensionsFlow: MutableStateFlow<HostExtensionsState>
  private lateinit var repo: NotificationMirrorRepositoryImpl

  @Before
  fun setUp() {
    tlsClient = mockk(relaxed = true)
    prefsRepo = mockk(relaxed = true)
    poster = mockk(relaxed = true)
    extensionsFlow = MutableStateFlow(HostExtensionsState())
    every { tlsClient.notificationEvents } returns MutableSharedFlow()
    every { tlsClient.extensionsState } returns extensionsFlow
    every { prefsRepo.preferences } returns emptyFlow()
    repo = NotificationMirrorRepositoryImpl(tlsClient, prefsRepo, poster)
  }

  @Test
  fun skipsNotificationCompletelyWhenPausedOrAppMuted() {
    val notif = DesktopNotification(
      id = "n1",
      appName = "Discord",
      summary = "New message",
      body = "Hey",
      timestampSec = 1000L,
    )

    // Paused globally
    val acceptedPaused = repo.handleIncoming(notif, AppPreferences(notificationsEnabled = false))
    assertFalse(acceptedPaused)
    assertTrue(repo.history.value.isEmpty())
    assertFalse(repo.hasUnread.value)

    // App muted (case-insensitive)
    val acceptedMuted = repo.handleIncoming(
      notif,
      AppPreferences(notificationsEnabled = true, mutedNotificationApps = setOf("discord")),
    )
    assertFalse(acceptedMuted)
    assertTrue(repo.history.value.isEmpty())
    verify(exactly = 0) { poster.post(any()) }
  }

  @Test
  fun deduplicatesByReplacesIdAndCapsHistoryAtTwenty() {
    val prefs = AppPreferences(notificationsEnabled = true)
    val first = DesktopNotification(
      id = "n1",
      appName = "Slack",
      summary = "Initial",
      replacesId = 99L,
      timestampSec = 100L,
    )
    val updated = DesktopNotification(
      id = "n2",
      appName = "Slack",
      summary = "Updated",
      replacesId = 99L,
      timestampSec = 105L,
    )

    assertTrue(repo.handleIncoming(first, prefs))
    assertTrue(repo.handleIncoming(updated, prefs))
    assertEquals(1, repo.history.value.size)
    assertEquals("Updated", repo.history.value.single().summary)
    assertTrue(repo.hasUnread.value)
    verify(exactly = 2) { poster.post(any()) }

    repo.markAllRead()
    assertFalse(repo.hasUnread.value)

    // Cap at MAX_HISTORY_ITEMS (20)
    for (i in 1..25) {
      repo.handleIncoming(
        DesktopNotification(id = "bulk-$i", appName = "Mail", summary = "Msg $i"),
        prefs,
      )
    }
    assertEquals(NotificationMirrorRepositoryImpl.MAX_HISTORY_ITEMS, repo.history.value.size)
    assertEquals("Msg 25", repo.history.value.first().summary)

    repo.removeAppFromHistory("mail")
    assertTrue(repo.history.value.isEmpty())
  }

  @Test
  fun formatsSystemResourceMetricsCleanly() {
    assertEquals("512 B", formatResourceBytes(512L))
    assertEquals("2 KiB", formatResourceBytes(2048L))
    assertEquals("512 MiB", formatResourceBytes(512L * 1024L * 1024L))
    assertEquals("8.0 GiB", formatResourceBytes(8L * 1024L * 1024L * 1024L))

    assertEquals("--", formatNetworkSpeed(null))
    assertEquals("400 B/s", formatNetworkSpeed(400L))
    assertEquals("125 KB/s", formatNetworkSpeed(128_000L))
    assertEquals("1.5 MB/s", formatNetworkSpeed((1.5 * 1024.0 * 1024.0).toLong()))

    assertEquals("Up <1m", formatSystemUptime(30L))
    assertEquals("Up 45m", formatSystemUptime(45L * 60L))
    assertEquals("Up 3h 15m", formatSystemUptime((3L * 3600L) + (15L * 60L)))
    assertEquals("Up 2d 4h", formatSystemUptime((2L * 86400L) + (4L * 3600L)))
  }

  @Test
  fun removeAppFromHistoryClearsHasUnreadWhenEmptyAndClearHistoryCancelsShade() {
    val prefs = AppPreferences(notificationsEnabled = true)
    assertTrue(
      repo.handleIncoming(
        DesktopNotification(id = "n-only", appName = "Slack", summary = "Hello"),
        prefs,
      ),
    )
    assertTrue(repo.hasUnread.value)

    // Removing the only app clears history AND resets hasUnread.
    repo.removeAppFromHistory("slack")
    assertTrue(repo.history.value.isEmpty())
    assertFalse(repo.hasUnread.value)

    // clearHistory cancels mirrored notifications in shade.
    repo.clearHistory()
    verify(exactly = 1) { poster.cancelAll() }
  }

  @Test
  fun replaceableAndSequentialNotificationIdsUseDisjointRanges() {
    val androidPoster = AndroidDesktopNotificationPoster(mockk(relaxed = true))
    val replaceableId = androidPoster.resolveAndroidNotificationId(
      DesktopNotification(id = "r1", appName = "Slack", summary = "Msg", replacesId = 42L),
    )
    val seqId1 = androidPoster.resolveAndroidNotificationId(
      DesktopNotification(id = "s1", appName = "Slack", summary = "Msg", replacesId = 0L),
    )
    val seqId2 = androidPoster.resolveAndroidNotificationId(
      DesktopNotification(id = "s2", appName = "Slack", summary = "Msg", replacesId = 0L),
    )

    assertTrue(
      replaceableId in AndroidDesktopNotificationPoster.REPLACEABLE_ID_MIN until AndroidDesktopNotificationPoster.SEQUENTIAL_ID_MIN,
    )
    assertTrue(
      seqId1 in AndroidDesktopNotificationPoster.SEQUENTIAL_ID_MIN until AndroidDesktopNotificationPoster.NOTIFICATION_ID_MAX,
    )
    assertTrue(
      seqId2 in AndroidDesktopNotificationPoster.SEQUENTIAL_ID_MIN until AndroidDesktopNotificationPoster.NOTIFICATION_ID_MAX,
    )
    assertFalse(seqId1 == seqId2)
  }

  @Test
  fun parseNotificationEventGeneratesUniqueFallbackIdsWithinSameMillisecond() {
    val rawJson = """{"app_name":"Slack","summary":"Ping"}"""
    val first = AexDeckProtocol.parseNotificationEventJson(rawJson)
    val second = AexDeckProtocol.parseNotificationEventJson(rawJson)

    assertTrue(first != null && first.id.isNotBlank())
    assertTrue(second != null && second.id.isNotBlank())
    assertFalse(first!!.id == second!!.id)
  }

  @Test
  fun suppressesNotificationWhenNotificationsExtensionDisabledOnHost() {
    val prefs = AppPreferences(notificationsEnabled = true)
    val notif = DesktopNotification(id = "n-ext", appName = "Slack", summary = "Hello")

    val disabledState = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "notifications", name = "Notifications", version = "2.2.0", status = "disabled"),
      ),
    )
    assertFalse(repo.handleIncoming(notif, prefs, disabledState))
    assertTrue(repo.history.value.isEmpty())
    verify(exactly = 0) { poster.post(any()) }

    val absentState = HostExtensionsState(synced = true, extensions = emptyList())
    assertFalse(repo.handleIncoming(notif, prefs, absentState))
    assertTrue(repo.history.value.isEmpty())
    verify(exactly = 0) { poster.post(any()) }

    val runningState = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "notifications", name = "Notifications", version = "2.2.0", status = "running"),
      ),
    )
    assertTrue(repo.handleIncoming(notif, prefs, runningState))
    assertEquals(1, repo.history.value.size)
    verify(exactly = 1) { poster.post(notif) }
  }

  @Test
  fun disablingNotificationsExtensionClearsUnreadPendingSheetAndShade() {
    val prefs = AppPreferences(notificationsEnabled = true)
    val notif = DesktopNotification(id = "n-live", appName = "Slack", summary = "Ping")

    val runningState = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "notifications", name = "Notifications", version = "2.2.0", status = "running"),
      ),
    )
    extensionsFlow.value = runningState

    assertTrue(repo.handleIncoming(notif, prefs, runningState))
    repo.requestOpenHistorySheet()
    assertTrue(repo.hasUnread.value)
    assertTrue(repo.pendingOpenHistorySheet.value)

    // Disable notifications extension at runtime -> must clear history, unread, pending sheet, and shade.
    extensionsFlow.value = HostExtensionsState(
      synced = true,
      extensions = listOf(
        HostExtensionInfo(id = "notifications", name = "Notifications", version = "2.2.0", status = "disabled"),
      ),
    )

    verify(timeout = 2000, atLeast = 1) { poster.cancelAll() }
    assertTrue(repo.history.value.isEmpty())
    assertFalse(repo.hasUnread.value)
    assertFalse(repo.pendingOpenHistorySheet.value)

    // A racing/subsequent event arriving with a stale runningState snapshot must be dropped cleanly.
    val racing = DesktopNotification(id = "n-race", appName = "Slack", summary = "Late ping")
    assertFalse(repo.handleIncoming(racing, prefs, runningState))
    assertFalse(repo.handleIncoming(racing, prefs))
    assertTrue(repo.history.value.isEmpty())
    assertFalse(repo.hasUnread.value)
    verify(exactly = 1) { poster.post(any()) }
  }
}
