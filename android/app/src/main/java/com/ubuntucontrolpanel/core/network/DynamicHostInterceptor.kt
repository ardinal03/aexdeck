package com.ubuntucontrolpanel.core.network

import com.ubuntucontrolpanel.core.database.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DynamicHostInterceptor @Inject constructor(
    private val userPreferencesRepository: UserPreferencesRepository
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        val settings = runBlocking { userPreferencesRepository.userSettingsFlow.first() }

        val newHost = settings.hostIp
        val newPort = settings.port

        if (newHost.isNotBlank()) {
            val newUrl = originalRequest.url.newBuilder()
                .scheme("https")
                .host(newHost)
                .port(newPort)
                .build()

            val newRequest = originalRequest.newBuilder()
                .url(newUrl)
                .build()

            return chain.proceed(newRequest)
        }

        return chain.proceed(originalRequest)
    }
}