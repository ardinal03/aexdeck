package com.ucp.client.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.http.GET
import retrofit2.http.Url

@Serializable
data class HostStatusResponseDto(
  val status: String = "",
  val service: String = "",
  @SerialName("host_id") val hostId: String = "",
)

/**
 * Retrofit HTTP API prepared for local host status probes and upcoming HTTP/REST macro assets
 * (e.g. album artwork / host metadata endpoints) alongside the primary TLS socket channel.
 */
interface UcpHostApi {
  @GET
  suspend fun getHostStatus(@Url fullUrl: String): HostStatusResponseDto
}
