package com.ucp.client.data.crypto

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.ucp.client.domain.model.DeviceIdentity
import dagger.hilt.android.qualifiers.ApplicationContext
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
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

/**
 * Pure AES-256-GCM envelope helper used to encrypt secret values with an Android Keystore key
 * (versioned format: "v1:<base64(iv[12] || ciphertext+tag)>").
 */
internal object AesGcmSecretCipher {
  private const val TRANSFORMATION = "AES/GCM/NoPadding"
  private const val TAG_LENGTH_BITS = 128
  private const val IV_LENGTH_BYTES = 12
  internal const val PREFIX_V1 = "v1:"

  fun encrypt(secretKey: SecretKey, plaintext: String, associatedData: String): String {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, secretKey)
    val iv = cipher.iv
    require(iv.size == IV_LENGTH_BYTES) { "Unexpected GCM IV length: ${iv.size}" }
    cipher.updateAAD(associatedData.toByteArray(StandardCharsets.UTF_8))
    val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
    val combined = ByteArray(iv.size + ciphertext.size)
    System.arraycopy(iv, 0, combined, 0, iv.size)
    System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
    return PREFIX_V1 + Base64.toBase64String(combined)
  }

  fun decrypt(secretKey: SecretKey, encoded: String, associatedData: String): String? {
    if (!encoded.startsWith(PREFIX_V1)) return null
    return runCatching {
      val combined = Base64.decode(encoded.removePrefix(PREFIX_V1))
      if (combined.size <= IV_LENGTH_BYTES) return null
      val iv = combined.copyOfRange(0, IV_LENGTH_BYTES)
      val ciphertext = combined.copyOfRange(IV_LENGTH_BYTES, combined.size)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_LENGTH_BITS, iv))
      cipher.updateAAD(associatedData.toByteArray(StandardCharsets.UTF_8))
      String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
    }.getOrNull()
  }
}

internal interface SecretKeyValueStore {
  fun getString(key: String): String?
  fun putString(key: String, value: String)
  fun remove(key: String)
}

internal class AndroidKeystoreSecretStore(
  private val context: Context,
) : SecretKeyValueStore {
  private val lock = Any()
  private var cachedSecretKey: SecretKey? = null
  private var legacyMigrated: Boolean = false

  private val prefs: SharedPreferences by lazy {
    context.getSharedPreferences(KEYSTORE_PREFS_NAME, Context.MODE_PRIVATE)
  }

  override fun getString(key: String): String? = synchronized(lock) {
    ensureLegacyMigratedLocked()
    val raw = prefs.getString(key, null) ?: return@synchronized null
    if (raw.startsWith(AesGcmSecretCipher.PREFIX_V1)) {
      val keyObj = requireKeystoreKeyLocked()
      return@synchronized AesGcmSecretCipher.decrypt(keyObj, raw, associatedData = key)
        ?: run {
          cachedSecretKey = null
          throw IllegalStateException("Failed to decrypt Keystore entry: $key")
        }
    }
    raw
  }

  override fun putString(key: String, value: String) = synchronized(lock) {
    ensureLegacyMigratedLocked()
    val keyObj = requireKeystoreKeyLocked()
    val encrypted = try {
      AesGcmSecretCipher.encrypt(keyObj, value, associatedData = key)
    } catch (e: Exception) {
      cachedSecretKey = null
      throw IllegalStateException("Android Keystore encryption failed for $key", e)
    }
    if (!prefs.edit().putString(key, encrypted).commit()) {
      throw IllegalStateException("Failed to persist Keystore entry: $key")
    }
  }

  override fun remove(key: String) = synchronized(lock) {
    ensureLegacyMigratedLocked()
    if (!prefs.edit().remove(key).commit()) {
      Timber.w("Failed to remove Keystore entry: %s", key)
    }
  }

  private fun requireKeystoreKeyLocked(): SecretKey {
    cachedSecretKey?.let { return it }
    val loaded = try {
      loadOrCreateKeystoreKey()
    } catch (e: Exception) {
      throw IllegalStateException("Android Keystore unavailable", e)
    }
    cachedSecretKey = loaded
    return loaded
  }

  private fun ensureLegacyMigratedLocked() {
    if (legacyMigrated) return
    val target = prefs
    val legacy = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
    val legacyEntries = legacy.all
    if (legacyEntries.isEmpty()) {
      legacyMigrated = true
      return
    }

    if (target.contains(KEY_PRIVATE_SEED)) {
      if (legacy.edit().clear().commit()) {
        legacyMigrated = true
        Timber.i("Cleared residual legacy plaintext identity preferences")
      }
      return
    }

    val keyObj = runCatching { requireKeystoreKeyLocked() }.getOrElse { err ->
      Timber.w(err, "Deferring legacy identity migration because Android Keystore is unavailable")
      return
    }

    val editor = target.edit()
    var migrated = 0
    for ((k, v) in legacyEntries) {
      if (v is String) {
        val encrypted = runCatching {
          AesGcmSecretCipher.encrypt(keyObj, v, associatedData = k)
        }.getOrElse { err ->
          cachedSecretKey = null
          Timber.w(err, "Deferring legacy identity migration; encryption failed for %s", k)
          return
        }
        editor.putString(k, encrypted)
        migrated++
      }
    }
    if (migrated > 0 && editor.commit()) {
      if (legacy.edit().clear().commit()) {
        legacyMigrated = true
      }
      Timber.i("Migrated %d legacy identity entries to Android Keystore storage", migrated)
    } else if (migrated == 0 && legacy.edit().clear().commit()) {
      legacyMigrated = true
    }
  }

  private fun loadOrCreateKeystoreKey(): SecretKey {
    val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    val existing = keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey
    if (existing != null) return existing

    val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
    val spec = KeyGenParameterSpec.Builder(
      KEYSTORE_ALIAS,
      KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
    )
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256)
      .setRandomizedEncryptionRequired(true)
      .build()
    keyGenerator.init(spec)
    return keyGenerator.generateKey()
  }

  private companion object {
    const val ANDROID_KEYSTORE = "AndroidKeyStore"
    const val KEYSTORE_ALIAS = "ucp_identity_aes_gcm_v1"
    const val LEGACY_PREFS_NAME = "ucp_identity"
    const val KEYSTORE_PREFS_NAME = "ucp_identity_ks_v1"
    const val KEY_PRIVATE_SEED = "ed25519_seed_b64"
  }
}

@Singleton
class Ed25519IdentityManager internal constructor(
  private val store: SecretKeyValueStore,
  private val deviceNameProvider: () -> String,
) {
  @Inject
  constructor(@ApplicationContext context: Context) : this(
    store = AndroidKeystoreSecretStore(context),
    deviceNameProvider = ::defaultDeviceName,
  )

  private val lock = Any()
  private val privateKeySeed: ByteArray by lazy { loadOrCreateSeed() }
  private val publicKeyBytes: ByteArray by lazy { Ed25519Crypto.publicKeyFromSeed(privateKeySeed) }

  fun getIdentity(): DeviceIdentity = DeviceIdentity(
    deviceId = Ed25519Crypto.deviceId(publicKeyBytes),
    publicKeyBase64 = Ed25519Crypto.encodeBase64(publicKeyBytes),
    deviceName = deviceNameProvider(),
  )

  fun sign(message: ByteArray): ByteArray =
    Ed25519Crypto.sign(privateKeySeed, message)

  fun getPinnedHostPublicKey(hostId: String): String? {
    val cleanId = hostId.trim()
    if (cleanId.isEmpty()) return null
    return store.getString("$KEY_TRUSTED_HOST_PREFIX$cleanId")
  }

  fun pinHostPublicKey(hostId: String, publicKeyBase64: String) {
    val cleanId = hostId.trim()
    val cleanPub = publicKeyBase64.trim()
    if (cleanId.isEmpty() || cleanPub.isEmpty()) return
    store.putString("$KEY_TRUSTED_HOST_PREFIX$cleanId", cleanPub)
  }

  fun unpinHostPublicKey(hostId: String) {
    val cleanId = hostId.trim()
    if (cleanId.isEmpty()) return
    store.remove("$KEY_TRUSTED_HOST_PREFIX$cleanId")
  }

  private fun loadOrCreateSeed(): ByteArray = synchronized(lock) {
    val existing = store.getString(KEY_PRIVATE_SEED)
    if (existing != null) {
      if (existing.startsWith(AesGcmSecretCipher.PREFIX_V1)) {
        throw IllegalStateException("Encrypted identity seed could not be decrypted")
      }
      val decoded = runCatching { Ed25519Crypto.decodeBase64(existing) }.getOrNull()
      if (decoded != null && decoded.size == 32) return@synchronized decoded
    }
    val generated = Ed25519Crypto.generatePrivateKeySeed()
    store.putString(KEY_PRIVATE_SEED, Ed25519Crypto.encodeBase64(generated))
    generated
  }

  private companion object {
    const val KEY_PRIVATE_SEED = "ed25519_seed_b64"
    const val KEY_TRUSTED_HOST_PREFIX = "trusted_host_pub_"

    fun defaultDeviceName(): String {
      val manufacturer = Build.MANUFACTURER.orEmpty().trim()
      val model = Build.MODEL.orEmpty().trim()
      return when {
        model.isEmpty() -> "Android Client"
        manufacturer.isEmpty() || model.startsWith(manufacturer, ignoreCase = true) -> model
        else -> "$manufacturer $model"
      }
    }
  }
}
