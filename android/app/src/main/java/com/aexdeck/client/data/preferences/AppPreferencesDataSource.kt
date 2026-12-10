package com.aexdeck.client.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aexdeck.client.BuildConfig
import com.aexdeck.client.domain.model.AppPreferences
import com.aexdeck.client.domain.model.KeepScreenAwakePolicy
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.aexDeckDataStore: DataStore<Preferences> by preferencesDataStore(
  name = "aexdeck_settings",
  corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

@Singleton
class AppPreferencesDataSource @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  val preferencesFlow: Flow<AppPreferences> = context.aexDeckDataStore.data
    .catch { err ->
      if (err is IOException) {
        emit(emptyPreferences())
      } else {
        throw err
      }
    }
    .map { prefs ->
      AppPreferences(
        devMode = prefs[KEY_DEV_MODE] ?: BuildConfig.DEBUG,
        manualAddress = prefs[KEY_MANUAL_ADDRESS] ?: "",
        linkDisplays = prefs[KEY_LINK_DISPLAYS] ?: true,
        selectedChromeProfile = prefs[KEY_SELECTED_CHROME_PROFILE] ?: "",
        lastWebOpenMode = prefs[KEY_LAST_WEB_OPEN_MODE] ?: "new_tab",
        webLinksSeeded = prefs[KEY_WEB_LINKS_SEEDED] ?: false,
        manualDisconnect = prefs[KEY_MANUAL_DISCONNECT] ?: false,
        keepScreenAwake = prefs[KEY_KEEP_SCREEN_AWAKE] ?: KeepScreenAwakePolicy.DEFAULT_ENABLED,
        keepScreenAwakeMinBatteryPercent = KeepScreenAwakePolicy.sanitizeMinBatteryPercent(
          prefs[KEY_KEEP_SCREEN_AWAKE_MIN_BATTERY] ?: KeepScreenAwakePolicy.DEFAULT_MIN_BATTERY_PERCENT,
        ),
        notificationsEnabled = prefs[KEY_NOTIFICATIONS_ENABLED] ?: true,
        mutedNotificationApps = prefs[KEY_MUTED_NOTIFICATION_APPS]
          .orEmpty()
          .map { it.trim() }
          .filter { it.isNotEmpty() }
          .toSet(),
      )
    }

  suspend fun setDevMode(enabled: Boolean) {
    context.aexDeckDataStore.edit { it[KEY_DEV_MODE] = enabled }
  }

  suspend fun setManualAddress(address: String) {
    context.aexDeckDataStore.edit { it[KEY_MANUAL_ADDRESS] = address }
  }

  suspend fun setLinkDisplays(enabled: Boolean) {
    context.aexDeckDataStore.edit { it[KEY_LINK_DISPLAYS] = enabled }
  }

  suspend fun setSelectedChromeProfile(profileDir: String) {
    context.aexDeckDataStore.edit { it[KEY_SELECTED_CHROME_PROFILE] = profileDir }
  }

  suspend fun setLastWebOpenMode(openMode: String) {
    context.aexDeckDataStore.edit { it[KEY_LAST_WEB_OPEN_MODE] = openMode }
  }

  suspend fun setWebLinksSeeded(seeded: Boolean) {
    context.aexDeckDataStore.edit { it[KEY_WEB_LINKS_SEEDED] = seeded }
  }

  suspend fun setManualDisconnect(disconnected: Boolean) {
    context.aexDeckDataStore.edit { it[KEY_MANUAL_DISCONNECT] = disconnected }
  }

  suspend fun setKeepScreenAwake(enabled: Boolean) {
    context.aexDeckDataStore.edit { it[KEY_KEEP_SCREEN_AWAKE] = enabled }
  }

  suspend fun setKeepScreenAwakeMinBatteryPercent(percent: Int) {
    val sanitized = KeepScreenAwakePolicy.sanitizeMinBatteryPercent(percent)
    context.aexDeckDataStore.edit { it[KEY_KEEP_SCREEN_AWAKE_MIN_BATTERY] = sanitized }
  }

  suspend fun setNotificationsEnabled(enabled: Boolean) {
    context.aexDeckDataStore.edit { it[KEY_NOTIFICATIONS_ENABLED] = enabled }
  }

  suspend fun setNotificationAppMuted(appName: String, muted: Boolean) {
    val clean = appName.trim()
    if (clean.isEmpty()) return
    context.aexDeckDataStore.edit { prefs ->
      val current = prefs[KEY_MUTED_NOTIFICATION_APPS].orEmpty()
      val filtered = current.filterNot { it.equals(clean, ignoreCase = true) }.toMutableSet()
      if (muted) {
        filtered.add(clean)
      }
      prefs[KEY_MUTED_NOTIFICATION_APPS] = filtered
    }
  }

  private companion object {
    val KEY_DEV_MODE = booleanPreferencesKey("dev_mode")
    val KEY_MANUAL_ADDRESS = stringPreferencesKey("manual_address")
    val KEY_LINK_DISPLAYS = booleanPreferencesKey("link_displays")
    val KEY_SELECTED_CHROME_PROFILE = stringPreferencesKey("selected_chrome_profile")
    val KEY_LAST_WEB_OPEN_MODE = stringPreferencesKey("last_web_open_mode")
    val KEY_WEB_LINKS_SEEDED = booleanPreferencesKey("web_links_seeded")
    val KEY_MANUAL_DISCONNECT = booleanPreferencesKey("manual_disconnect")
    val KEY_KEEP_SCREEN_AWAKE = booleanPreferencesKey("keep_screen_awake")
    val KEY_KEEP_SCREEN_AWAKE_MIN_BATTERY = intPreferencesKey("keep_screen_awake_min_battery")
    val KEY_NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
    val KEY_MUTED_NOTIFICATION_APPS = stringSetPreferencesKey("muted_notification_apps")
  }
}
