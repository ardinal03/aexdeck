package com.ucp.client.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ucp.client.BuildConfig
import com.ucp.client.domain.model.AppPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.ucpDataStore: DataStore<Preferences> by preferencesDataStore(name = "ucp_settings")

@Singleton
class AppPreferencesDataSource @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  val preferencesFlow: Flow<AppPreferences> = context.ucpDataStore.data.map { prefs ->
    AppPreferences(
      devMode = prefs[KEY_DEV_MODE] ?: BuildConfig.DEBUG,
      manualAddress = prefs[KEY_MANUAL_ADDRESS] ?: "",
      linkDisplays = prefs[KEY_LINK_DISPLAYS] ?: true,
    )
  }

  suspend fun setDevMode(enabled: Boolean) {
    context.ucpDataStore.edit { it[KEY_DEV_MODE] = enabled }
  }

  suspend fun setManualAddress(address: String) {
    context.ucpDataStore.edit { it[KEY_MANUAL_ADDRESS] = address }
  }

  suspend fun setLinkDisplays(enabled: Boolean) {
    context.ucpDataStore.edit { it[KEY_LINK_DISPLAYS] = enabled }
  }

  private companion object {
    val KEY_DEV_MODE = booleanPreferencesKey("dev_mode")
    val KEY_MANUAL_ADDRESS = stringPreferencesKey("manual_address")
    val KEY_LINK_DISPLAYS = booleanPreferencesKey("link_displays")
  }
}
