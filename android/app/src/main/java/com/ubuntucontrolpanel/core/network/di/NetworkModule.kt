package com.ubuntucontrolpanel.core.network.di

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import com.ubuntucontrolpanel.core.database.UserPreferencesRepository
import com.ubuntucontrolpanel.core.network.AuthInterceptor
import com.ubuntucontrolpanel.core.network.DynamicHostInterceptor
import com.ubuntucontrolpanel.core.network.TlsIdentityTrustManager
import com.ubuntucontrolpanel.core.network.UcpApiService
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(
        dynamicHostInterceptor: DynamicHostInterceptor,
        authInterceptor: AuthInterceptor,
        userPreferencesRepository: UserPreferencesRepository
    ): OkHttpClient {
        val loggingInterceptor = Interceptor { chain ->
            val request = chain.request()
            val isSse = request.header("Accept") == "text/event-stream" ||
                    request.url.encodedPath.endsWith("/events")

            val level = if (isSse) {
                HttpLoggingInterceptor.Level.HEADERS
            } else {
                HttpLoggingInterceptor.Level.BODY
            }

            HttpLoggingInterceptor().apply { this.level = level }.intercept(chain)
        }

        val trustManager = TlsIdentityTrustManager(userPreferencesRepository)
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf(trustManager), SecureRandom())

        return OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .hostnameVerifier { _, _ -> true }
            .addInterceptor(dynamicHostInterceptor)
            .addInterceptor(authInterceptor)
            .addInterceptor(loggingInterceptor)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS) // Read timeout 0 for SSE support
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    @Provides
    @Singleton
    fun provideUcpApiService(
        okHttpClient: OkHttpClient,
        userPreferencesRepository: UserPreferencesRepository,
        json: Json
    ): UcpApiService {
        val settings = runBlocking { userPreferencesRepository.userSettingsFlow.first() }
        val baseUrl = "https://${settings.hostIp}:${settings.port}/api/v1/"
        val contentType = "application/json".toMediaType()

        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttpClient)
            .addConverterFactory(json.asConverterFactory(contentType))
            .build()
            .create(UcpApiService::class.java)
    }
}