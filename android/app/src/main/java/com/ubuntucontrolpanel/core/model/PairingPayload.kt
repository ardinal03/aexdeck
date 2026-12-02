package com.ubuntucontrolpanel.core.model

import java.net.URI

private val fingerprintRegex = Regex("^sha256/[A-Za-z0-9+/]+={0,2}$")

/** Strict parser for the versioned QR payload used by the Ubuntu agent. */
fun parsePairingQrPayload(raw: String, nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 }): Result<PairingPayload> {
    return try {
        val uri = URI(raw)
        if (uri.scheme != "ucp" || uri.host != "pair" || uri.path != "/v1") {
            Result.failure(IllegalArgumentException("Kode QR protokol tidak didukung."))
        } else {
            val query = uri.rawQuery?.split("&")?.associate {
                val parts = it.split("=", limit = 2)
                val key = parts[0]
                val value = if (parts.size == 2) parts[1] else ""
                java.net.URLDecoder.decode(key, Charsets.UTF_8) to java.net.URLDecoder.decode(value, Charsets.UTF_8)
            }?.takeIf { it.size > 0 } ?: emptyMap()

            val host = query["host"]?.trim().orEmpty()
            val port = query["port"]?.toIntOrNull()
            val pin = query["pin"]?.trim().orEmpty()
            val fingerprint = query["fp"]?.trim().orEmpty()
            val expires = query["expires"]?.toLongOrNull()
            val nonce = query["nonce"]?.trim()

            if (!isValidQrHost(host)) throw IllegalArgumentException("Alamat host pada QR tidak valid.")
            if (port == null || port !in 1..65535) throw IllegalArgumentException("Port pada QR tidak valid.")
            if (!Regex("^[0-9]{6}$").matches(pin)) throw IllegalArgumentException("PIN pada QR tidak valid.")
            if (!fingerprintRegex.matches(fingerprint)) throw IllegalArgumentException("TLS fingerprint pada QR tidak valid.")
            if (expires == null || expires <= nowSeconds()) throw IllegalArgumentException("Kode QR telah kedaluwarsa.")
            if (nonce.isNullOrBlank() || nonce.length > 128) throw IllegalArgumentException("Nonce pada QR tidak valid.")

            Result.success(PairingPayload(host, port, pin, fingerprint, expires, nonce))
        }
    } catch (e: Exception) {
        Result.failure(IllegalArgumentException(e.message ?: "Kode QR tidak valid."))
    }
}

private fun isValidQrHost(host: String): Boolean {
    if (host.isBlank() || host.length > 253) return false
    if (host.contains(":") || host.contains("%") || host.contains("@")) {
        return try {
            val address = java.net.InetAddress.getByName(host)
            val text = address.hostAddress.orEmpty()
            (text.startsWith("192.168.") || text.startsWith("10.") || text.startsWith("172.") && text.substringAfter("172.").substringBefore(".").toIntOrNull()?.let { it in 16..31 } == true || text.startsWith("fd") || text.startsWith("fc"))
        } catch (_: Exception) { false }
    }
    return host.endsWith(".local") || host.matches(Regex("^[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?$"))
}

data class PairingPayload(
    val host: String,
    val port: Int,
    val pin: String,
    val fingerprint: String,
    val expires: Long,
    val nonce: String
)

