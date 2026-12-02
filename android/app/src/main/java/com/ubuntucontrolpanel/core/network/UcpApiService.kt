package com.ubuntucontrolpanel.core.network

import com.ubuntucontrolpanel.core.model.ApiResponse
import com.ubuntucontrolpanel.core.model.AppLaunchDto
import com.ubuntucontrolpanel.core.model.AudioStatusDto
import com.ubuntucontrolpanel.core.model.HealthDto
import com.ubuntucontrolpanel.core.model.MacroDto
import com.ubuntucontrolpanel.core.model.MacroExecuteResponse
import com.ubuntucontrolpanel.core.model.PairRequest
import com.ubuntucontrolpanel.core.model.PairResponse
import com.ubuntucontrolpanel.core.model.SetMuteRequest
import com.ubuntucontrolpanel.core.model.SetVolumeRequest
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

    // Macro Endpoints
    @GET("macros")
    suspend fun getMacros(): Response<ApiResponse<List<MacroDto>>>

    @POST("macros/{macroID}/execute")
    suspend fun executeMacro(@Path("macroID") macroID: String): Response<ApiResponse<MacroExecuteResponse>>

    // Legacy Applications Launcher Endpoint
    @POST("applications/{appID}/launch")
    suspend fun launchApp(@Path("appID") appID: String): Response<ApiResponse<AppLaunchDto>>

    // Audio Controller Endpoints
    @GET("audio/status")
    suspend fun getAudioStatus(): Response<ApiResponse<AudioStatusDto>>

    @POST("audio/volume")
    suspend fun setVolume(@Body request: SetVolumeRequest): Response<ApiResponse<AudioStatusDto>>

    @POST("audio/mute")
    suspend fun setMute(@Body request: SetMuteRequest): Response<ApiResponse<AudioStatusDto>>
}
