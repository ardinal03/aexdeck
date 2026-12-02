package com.ubuntucontrolpanel.core.network

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import com.ubuntucontrolpanel.core.network.di.NetworkModule
import okhttp3.MediaType.Companion.toMediaType
import org.junit.Assert.assertNotNull
import org.junit.Test
import retrofit2.Retrofit

class UcpApiServiceTest {

    @Test
    fun `Retrofit creates UcpApiService interface without converter exception`() {
        val json = NetworkModule.provideJson()
        val contentType = "application/json".toMediaType()

        val retrofit = Retrofit.Builder()
            .baseUrl("http://127.0.0.1:8080/api/v1/")
            .addConverterFactory(json.asConverterFactory(contentType))
            .build()

        val apiService = retrofit.create(UcpApiService::class.java)
        assertNotNull(apiService)
    }
}
