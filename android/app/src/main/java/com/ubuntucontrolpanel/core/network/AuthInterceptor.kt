package com.ubuntucontrolpanel.core.network

import com.ubuntucontrolpanel.core.database.KeystoreStorage
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthInterceptor @Inject constructor(
    private val keystoreStorage: KeystoreStorage
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        val path = originalRequest.url.encodedPath

        // Skip adding header for unauthenticated endpoints
        if (path.endsWith("/health") || path.endsWith("/pair")) {
            return chain.proceed(originalRequest)
        }

        val token = keystoreStorage.getAuthToken()
        return if (!token.isNullOrEmpty()) {
            val authenticatedRequest = originalRequest.newBuilder()
                .header("Authorization", "Bearer $token")
                .build()
            chain.proceed(authenticatedRequest)
        } else {
            chain.proceed(originalRequest)
        }
    }
}
