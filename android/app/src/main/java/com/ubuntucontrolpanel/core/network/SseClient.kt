package com.ubuntucontrolpanel.core.network

import com.ubuntucontrolpanel.core.database.KeystoreStorage
import com.ubuntucontrolpanel.core.database.UserPreferencesRepository
import com.ubuntucontrolpanel.core.model.SystemMetricsDto
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import kotlin.random.Random
import javax.inject.Inject
import javax.inject.Singleton

sealed interface SseConnectionState {
    data object Disconnected : SseConnectionState
    data object Connecting : SseConnectionState
    data object Connected : SseConnectionState
    data class Error(val message: String) : SseConnectionState
}

@Singleton
class SseClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val keystoreStorage: KeystoreStorage,
    private val json: Json
) {
    fun observeSystemMetrics(): Flow<Pair<SseConnectionState, SystemMetricsDto?>> = callbackFlow {
        trySend(Pair(SseConnectionState.Connecting, null))
        val token = keystoreStorage.getAuthToken()
        if (token.isNullOrEmpty()) {
            trySend(Pair(SseConnectionState.Error("Auth token tidak ditemukan. Silakan lakukan pairing terlebih dahulu."), null))
            close()
            return@callbackFlow
        }

        val factory = EventSources.createFactory(okHttpClient)
        var eventSource: EventSource? = null
        var retryAttempt = 0

        suspend fun connect() {
            if (!isActive) return
            val settings = userPreferencesRepository.userSettingsFlow.first()
            val url = "https://${settings.hostIp}:${settings.port}/api/v1/events"
            val request = Request.Builder()
                .url(url)
                .header("Accept", "text/event-stream")
                .header("Authorization", "Bearer $token")
                .build()

            trySend(Pair(SseConnectionState.Connecting, null))
            eventSource = factory.newEventSource(request, object : EventSourceListener() {
                override fun onOpen(source: EventSource, response: Response) {
                    retryAttempt = 0
                    trySend(Pair(SseConnectionState.Connected, null))
                }

                override fun onEvent(source: EventSource, id: String?, type: String?, data: String) {
                    if (type == "system.metrics") {
                        try {
                            val metrics = json.decodeFromString<SystemMetricsDto>(data)
                            trySend(Pair(SseConnectionState.Connected, metrics))
                        } catch (_: Exception) {
                            // Ignore malformed or unknown SSE payloads.
                        }
                    }
                }

                override fun onClosed(source: EventSource) {
                    trySend(Pair(SseConnectionState.Disconnected, null))
                }

                override fun onFailure(source: EventSource, t: Throwable?, response: Response?) {
                    val message = when {
                        response != null -> "Gagal terhubung ke Ubuntu Agent (HTTP ${response.code})"
                        t != null -> t.localizedMessage ?: "Koneksi SSE gagal"
                        else -> "Koneksi SSE terputus"
                    }
                    trySend(Pair(SseConnectionState.Error(message), null))
                }
            })
        }

        while (isActive) {
            connect()
            val baseDelay = (1000L * (1L shl retryAttempt.coerceAtMost(6)))
            val jitter = Random.nextLong(0, 500)
            retryAttempt = (retryAttempt + 1).coerceAtMost(7)
            delay(baseDelay + jitter)
            eventSource?.cancel()
        }

        awaitClose { eventSource?.cancel() }
    }
}