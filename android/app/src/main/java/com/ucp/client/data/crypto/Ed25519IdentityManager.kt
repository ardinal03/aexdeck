package com.ucp.client.data.crypto

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.ucp.client.domain.model.DeviceIdentity
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.util.encoders.Base64
import timber.log.Timber

object Ed25519Crypto {
  fun generatePrivateKeySeed(): ByteArray =
    ByteArray(32).also { SecureRandom().nextBytes(it) }

  fun publicKeyFromSeed(seed: ByteArray): ByteArray =
    Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded

  fun deviceId(publicKey: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(publicKey)
    return digest.joinToString("") { "%02x".format(it) }
  }

  fun encodeBase64(bytes: ByteArray): String =
    Base64.toBase64String(bytes)

  fun decodeBase64(value: String): ByteArray =
    Base64.decode(value)

  fun sign(privateKeySeed: ByteArray, message: ByteArray): ByteArray {
    val signer = Ed25519Signer()
    signer.init(true, Ed25519PrivateKeyParameters(privateKeySeed, 0))
    signer.update(message, 0, message.size)
    return signer.generateSignature()
  }

  fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
    if (publicKey.size != 32 || signature.size != 64) return false
    val verifier = Ed25519Signer()
    verifier.init(false, Ed25519PublicKeyParameters(publicKey, 0))
    verifier.update(message, 0, message.size)
    return verifier.verifySignature(signature)
  }
}

@Singleton
class Ed25519IdentityManager @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  private val lock = Any()
  private val prefs: SharedPreferences by lazy { createEncryptedPrefsWithMigration() }

  private val privateKeySeed: ByteArray by lazy { loadOrCreateSeed() }
  private val publicKeyBytes: ByteArray by lazy { Ed25519Crypto.publicKeyFromSeed(privateKeySeed) }

  fun getIdentity(): DeviceIdentity = DeviceIdentity(
    deviceId = Ed25519Crypto.deviceId(publicKeyBytes),
    publicKeyBase64 = Ed25519Crypto.encodeBase64(publicKeyBytes),
    deviceName = buildDeviceName(),
  )

  fun sign(message: ByteArray): ByteArray =
    Ed25519Crypto.sign(privateKeySeed, message)

  fun getPinnedHostPublicKey(hostId: String): String? {
    val cleanId = hostId.trim()
    if (cleanId.isEmpty()) return null
    return prefs.getString("$KEY_TRUSTED_HOST_PREFIX$cleanId", null)
  }

  fun pinHostPublicKey(hostId: String, publicKeyBase64: String) {
    val cleanId = hostId.trim()
    val cleanPub = publicKeyBase64.trim()
    if (cleanId.isEmpty() || cleanPub.isEmpty()) return
    prefs.edit().putString("$KEY_TRUSTED_HOST_PREFIX$cleanId", cleanPub).apply()
  }

  private fun createEncryptedPrefsWithMigration(): SharedPreferences {
    val encrypted = runCatching {
      val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()
      EncryptedSharedPreferences.create(
        context,
        ENCRYPTED_PREFS_NAME,
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
      )
    }.onFailure { err ->
      Timber.w(err, "EncryptedSharedPreferences unavailable; falling back to private prefs")
    }.getOrNull()

    if (encrypted == null) {
      return context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
    }

    // One-time seamless migration from legacy plain SharedPreferences so existing paired devices stay trusted.
    val legacy = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
    val legacyEntries = legacy.all
    if (legacyEntries.isNotEmpty() && !encrypted.contains(KEY_PRIVATE_SEED)) {
      val editor = encrypted.edit()
      legacyEntries.forEach { (k, v) ->
        if (v is String) {
          editor.putString(k, v)
        }
      }
      if (editor.commit()) {
        legacy.edit().clear().apply()
        Timber.i("Migrated Ed25519 identity and %d entries to EncryptedSharedPreferences", legacyEntries.size)
      }
    }
    return encrypted
  }

  private fun loadOrCreateSeed(): ByteArray = synchronized(lock) {
    val existing = prefs.getString(KEY_PRIVATE_SEED, null)
    if (existing != null) {
      val decoded = Ed25519Crypto.decodeBase64(existing)
      if (decoded.size == 32) return@synchronized decoded
    }
    val generated = Ed25519Crypto.generatePrivateKeySeed()
    prefs.edit().putString(KEY_PRIVATE_SEED, Ed25519Crypto.encodeBase64(generated)).apply()
    generated
  }

  private fun buildDeviceName(): String {
    val manufacturer = Build.MANUFACTURER.orEmpty().trim()
    val model = Build.MODEL.orEmpty().trim()
    return when {
      model.isEmpty() -> "Android Client"
      manufacturer.isEmpty() || model.startsWith(manufacturer, ignoreCase = true) -> model
      else -> "$manufacturer $model"
    }
  }

  private companion object {
    const val LEGACY_PREFS_NAME = "ucp_identity"
    const val ENCRYPTED_PREFS_NAME = "ucp_identity_encrypted"
    const val KEY_PRIVATE_SEED = "ed25519_seed_b64"
    const val KEY_TRUSTED_HOST_PREFIX = "trusted_host_pub_"
  }
}
