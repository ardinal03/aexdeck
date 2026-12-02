package com.ubuntucontrolpanel.core.network

import com.ubuntucontrolpanel.core.model.ActivateTabIndexDto
import com.ubuntucontrolpanel.core.model.ApiResponse
import com.ubuntucontrolpanel.core.model.AppLaunchDto
import com.ubuntucontrolpanel.core.model.AudioStatusDto
import com.ubuntucontrolpanel.core.model.BrowserStatusDto
import com.ubuntucontrolpanel.core.model.ChromeTabDto
import com.ubuntucontrolpanel.core.model.MediaStatusDto
import com.ubuntucontrolpanel.core.model.NewTabRequest
import com.ubuntucontrolpanel.core.model.PairRequest
import com.ubuntucontrolpanel.core.model.PairResponse
import com.ubuntucontrolpanel.core.model.SetMuteRequest
import com.ubuntucontrolpanel.core.model.SetVolumeRequest
import com.ubuntucontrolpanel.core.model.SystemMetricsDto
import com.ubuntucontrolpanel.core.model.HealthDto
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path

interface UcpApiService {
    @GET("health")
    suspend fun getHealth(): Response<ApiResponse<HealthDto>>

    @POST("pair")
    suspend fun pair(@Body request: PairRequest): Response<ApiResponse<PairResponse>>

    @POST("unpair")
    suspend fun unpair(): Response<ApiResponse<Map<String, String>>>

    @GET("devices")
    suspend fun getDevices(): Response<ApiResponse<List<Map<String, Any>>>>

    @PATCH("devices/{id}")
    suspend fun renameDevice(@Path("id") id: String, @Body request: Map<String, String>): Response<ApiResponse<Map<String, Any>>>

    @DELETE("devices/{id}")
    suspend fun revokeDevice(@Path("id") id: String): Response<ApiResponse<Map<String, Any>>>

    @GET("system/snapshot")
    suspend fun getSystemSnapshot(): Response<ApiResponse<SystemMetricsDto>>

    // Browser Controller Endpoints
    @GET("browser/tabs")
    suspend fun getBrowserTabs(): Response<ApiResponse<BrowserStatusDto>>

    @POST("browser/tabs/{id}/activate")
    suspend fun activateTab(@Path("id") id: String): Response<ApiResponse<Map<String, String>>>

    @POST("browser/tabs/index/{index}/activate")
    suspend fun activateTabIndex(@Path("index") index: Int): Response<ApiResponse<ActivateTabIndexDto>>

    @POST("browser/tabs/next")
    suspend fun nextTab(): Response<ApiResponse<BrowserStatusDto>>

    @POST("browser/tabs/previous")
    suspend fun previousTab(): Response<ApiResponse<BrowserStatusDto>>

    @POST("browser/tabs")
    suspend fun newTab(@Body request: NewTabRequest): Response<ApiResponse<ChromeTabDto>>

    @POST("browser/tabs/close-active")
    suspend fun closeActiveTab(): Response<ApiResponse<Map<String, String>>>

    @POST("browser/tabs/reload-active")
    suspend fun reloadActiveTab(): Response<ApiResponse<Map<String, String>>>

    // Applications Launcher Endpoints
    @POST("applications/{appID}/launch")
    suspend fun launchApp(@Path("appID") appID: String): Response<ApiResponse<AppLaunchDto>>

    // Audio Controller Endpoints
    @GET("audio/status")
    suspend fun getAudioStatus(): Response<ApiResponse<AudioStatusDto>>

    @POST("audio/volume")
    suspend fun setVolume(@Body request: SetVolumeRequest): Response<ApiResponse<AudioStatusDto>>

    @POST("audio/mute")
    suspend fun setMute(@Body request: SetMuteRequest): Response<ApiResponse<AudioStatusDto>>

    // Media Controller Endpoints
    @GET("media/status")
    suspend fun getMediaStatus(): Response<ApiResponse<MediaStatusDto>>

    @POST("media/{action}")
    suspend fun controlMedia(@Path("action") action: String): Response<ApiResponse<MediaStatusDto>>
}