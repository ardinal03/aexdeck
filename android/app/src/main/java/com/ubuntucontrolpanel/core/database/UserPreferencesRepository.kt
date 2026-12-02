package com.ubuntucontrolpanel.core.database

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "user_settings")

data class UserSettings(
    val hostIp: String,
    val port: Int,
    val isPaired: Boolean,
    val clientId: String?,
    val tlsFingerprint: String?
)

@Singleton
class UserPreferencesRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private object Keys {
        val HOST_IP = stringPreferencesKey("host_ip")
        val SERVER_PORT = intPreferencesKey("server_port")
        val IS_PAIRED = booleanPreferencesKey("is_paired")
        val CLIENT_ID = stringPreferencesKey("client_id")
        val TLS_FINGERPRINT = stringPreferencesKey("tls_fingerprint")
    }

    val userSettingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        UserSettings(
            hostIp = prefs[Keys.HOST_IP] ?: "192.168.1.10",
            port = prefs[Keys.SERVER_PORT] ?: 8080,
            isPaired = prefs[Keys.IS_PAIRED] ?: false,
            clientId = prefs[Keys.CLIENT_ID],
            tlsFingerprint = prefs[Keys.TLS_FINGERPRINT]
        )
    }

    suspend fun updateConnectionConfig(hostIp: String, port: Int) {
        context.dataStore.edit { prefs ->
            prefs[Keys.HOST_IP] = hostIp
            prefs[Keys.SERVER_PORT] = port
        }
    }

    suspend fun setPaired(isPaired: Boolean, clientId: String? = null) {
        context.dataStore.edit { prefs ->
            prefs[Keys.IS_PAIRED] = isPaired
            if (clientId != null) {
                prefs[Keys.CLIENT_ID] = clientId
            } else if (!isPaired) {
                prefs.remove(Keys.CLIENT_ID)
            }
        }
    }

    suspend fun updateTlsFingerprint(tlsFingerprint: String?) {
        context.dataStore.edit { prefs ->
            if (tlsFingerprint.isNullOrBlank()) prefs.remove(Keys.TLS_FINGERPRINT)
            else prefs[Keys.TLS_FINGERPRINT] = tlsFingerprint
        }
    }
}