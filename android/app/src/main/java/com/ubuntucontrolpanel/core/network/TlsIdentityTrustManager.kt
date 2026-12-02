package com.ubuntucontrolpanel.core.network

import com.ubuntucontrolpanel.core.database.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.X509TrustManager

class TlsIdentityTrustManager(
    private val userPreferencesRepository: UserPreferencesRepository
) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = Unit

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
        val certificate = chain.firstOrNull()
            ?: throw java.security.cert.CertificateException("Missing server certificate")
        val fingerprint = runBlocking {
            userPreferencesRepository.userSettingsFlow.first().tlsFingerprint
        }
        if (!fingerprint.isNullOrBlank()) {
            val spki = certificate.publicKey.encoded
            val actual = "sha256/" + Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(spki)
            )
            if (actual != fingerprint) {
                throw java.security.cert.CertificateException("TLS server identity mismatch")
            }
        } else {
            // Before pairing, trust is bootstrapped by the pairing response/mDNS fingerprint.
            // A stored identity is mandatory for every subsequent connection.
            return
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}