package com.ubuntucontrolpanel.core.network

import com.ubuntucontrolpanel.core.database.KeystoreStorage
import com.ubuntucontrolpanel.core.database.UserPreferencesRepository
import com.ubuntucontrolpanel.core.database.UserSettings
import com.ubuntucontrolpanel.core.network.di.NetworkModule
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SseClientTest {

    private val userPreferencesRepository: UserPreferencesRepository = mockk()
    private val keystoreStorage: KeystoreStorage = mockk()
    private val json = NetworkModule.provideJson()
    private val okHttpClient = OkHttpClient()

    private lateinit var sseClient: SseClient

    @Before
    fun setUp() {
        every { userPreferencesRepository.userSettingsFlow } returns flowOf(
            UserSettings(hostIp = "127.0.0.1", port = 8080, isPaired = true, clientId = "test-client", tlsFingerprint = null)
        )
        sseClient = SseClient(okHttpClient, userPreferencesRepository, keystoreStorage, json)
    }

    @Test
    fun `observeSystemMetrics emits error when auth token is missing`() = runTest {
        every { keystoreStorage.getAuthToken() } returns null

        val items = sseClient.observeSystemMetrics().take(2).toList()

        assertEquals(2, items.size)
        assertEquals(SseConnectionState.Connecting, items[0].first)
        assertTrue(items[1].first is SseConnectionState.Error)
        assertEquals(
            "Auth token tidak ditemukan. Silakan lakukan pairing terlebih dahulu.",
            (items[1].first as SseConnectionState.Error).message
        )
    }
}