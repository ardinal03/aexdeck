package com.aexdeck.client.data.crypto

import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Ed25519IdentityManagerTest {

  private class InMemorySecretStore : SecretKeyValueStore {
    val data = mutableMapOf<String, String>()
    override fun getString(key: String): String? = data[key]
    override fun putString(key: String, value: String) {
      data[key] = value
    }
    override fun remove(key: String) {
      data.remove(key)
    }
  }

  @Test
  fun `aes gcm cipher encrypts with random iv and rejects tampered aad or ciphertext`() {
    val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    val first = AesGcmSecretCipher.encrypt(key, "super-secret-seed", associatedData = "ed25519_seed_b64")
    val second = AesGcmSecretCipher.encrypt(key, "super-secret-seed", associatedData = "ed25519_seed_b64")

    assertTrue(first.startsWith("v1:"))
    assertNotEquals("Each encryption must use a fresh random IV", first, second)
    assertEquals(
      "super-secret-seed",
      AesGcmSecretCipher.decrypt(key, first, associatedData = "ed25519_seed_b64"),
    )
    assertNull(
      "Wrong AAD key must fail authentication",
      AesGcmSecretCipher.decrypt(key, first, associatedData = "different_key"),
    )
    val tampered = first.dropLast(2) + if (first.endsWith("AA")) "BB" else "AA"
    assertNull(
      "Tampered ciphertext must fail authentication",
      AesGcmSecretCipher.decrypt(key, tampered, associatedData = "ed25519_seed_b64"),
    )
    assertNull(AesGcmSecretCipher.decrypt(key, "plain-not-versioned", associatedData = "ed25519_seed_b64"))
  }

  @Test
  fun `identity manager persists seed signs payloads and pins host keys`() {
    val store = InMemorySecretStore()
    val manager1 = Ed25519IdentityManager(store) { "Pixel 9" }
    val id1 = manager1.getIdentity()

    assertEquals("Pixel 9", id1.deviceName)
    assertEquals(64, id1.deviceId.length)
    assertTrue(id1.publicKeyBase64.isNotBlank())

    val payload = "aexdeck-1|handshake|test".toByteArray()
    val sig = manager1.sign(payload)
    val pubBytes = Ed25519Crypto.decodeBase64(id1.publicKeyBase64)
    assertTrue(Ed25519Crypto.verify(pubBytes, payload, sig))
    assertFalse(Ed25519Crypto.verify(pubBytes, "tampered".toByteArray(), sig))

    manager1.pinHostPublicKey(" host-123 ", " pubkey-abc ")
    assertEquals("pubkey-abc", manager1.getPinnedHostPublicKey("host-123"))
    assertNull(manager1.getPinnedHostPublicKey("   "))

    // New instance sharing the same store restores identical identity and pinned host keys.
    val manager2 = Ed25519IdentityManager(store) { "Pixel 9" }
    val id2 = manager2.getIdentity()
    assertEquals(id1, id2)
    assertEquals("pubkey-abc", manager2.getPinnedHostPublicKey("host-123"))
  }

  @Test
  fun `corrupted stored seed regenerates a valid 32 byte key`() {
    val store = InMemorySecretStore().apply {
      putString("ed25519_seed_b64", "not-valid-seed")
    }
    val manager = Ed25519IdentityManager(store) { "Test Device" }
    val identity = manager.getIdentity()
    val pub = Ed25519Crypto.decodeBase64(identity.publicKeyBase64)
    assertEquals(32, pub.size)
    assertNotNull(store.getString("ed25519_seed_b64"))
  }

  @Test
  fun `unpinHostPublicKey removes pinned key and ignores blank hostId`() {
    val store = InMemorySecretStore()
    val manager = Ed25519IdentityManager(store) { "Pixel 9" }

    manager.pinHostPublicKey("host-1", "pub-1")
    manager.pinHostPublicKey("host-2", "pub-2")
    assertEquals("pub-1", manager.getPinnedHostPublicKey("host-1"))
    assertEquals("pub-2", manager.getPinnedHostPublicKey("host-2"))

    manager.unpinHostPublicKey("   ")
    assertEquals("pub-1", manager.getPinnedHostPublicKey("host-1"))

    manager.unpinHostPublicKey(" host-1 ")
    assertNull(manager.getPinnedHostPublicKey("host-1"))
    assertEquals("pub-2", manager.getPinnedHostPublicKey("host-2"))
  }

  @Test
  fun `keystore read failure fails closed without overwriting seed and recovers on retry`() {
    val seed = Ed25519Crypto.generatePrivateKeySeed()
    val seedB64 = Ed25519Crypto.encodeBase64(seed)
    var failKeystore = true
    var putCalls = 0

    val flakyStore = object : SecretKeyValueStore {
      override fun getString(key: String): String? {
        if (failKeystore) throw IllegalStateException("Android Keystore unavailable")
        return if (key == "ed25519_seed_b64") seedB64 else null
      }

      override fun putString(key: String, value: String) {
        putCalls++
        if (failKeystore) throw IllegalStateException("Android Keystore unavailable")
      }

      override fun remove(key: String) = Unit
    }

    val manager = Ed25519IdentityManager(flakyStore) { "Pixel 9" }

    var threw = false
    try {
      manager.getIdentity()
    } catch (_: IllegalStateException) {
      threw = true
    }
    assertTrue("Expected Keystore outage to fail closed", threw)
    assertEquals("Must never overwrite existing seed on Keystore failure", 0, putCalls)

    // Once Keystore recovers, subsequent call succeeds and restores original seed.
    failKeystore = false
    val recovered = manager.getIdentity()
    val expectedPubB64 = Ed25519Crypto.encodeBase64(Ed25519Crypto.publicKeyFromSeed(seed))
    assertEquals(expectedPubB64, recovered.publicKeyBase64)
    assertEquals(0, putCalls)
  }

  @Test
  fun `undecrypted v1 ciphertext seed fails closed instead of regenerating`() {
    var putCalls = 0
    val store = object : SecretKeyValueStore {
      override fun getString(key: String): String? =
        if (key == "ed25519_seed_b64") "v1:AAAAciphertext" else null

      override fun putString(key: String, value: String) {
        putCalls++
      }

      override fun remove(key: String) = Unit
    }

    val manager = Ed25519IdentityManager(store) { "Pixel 9" }
    var threw = false
    try {
      manager.getIdentity()
    } catch (_: IllegalStateException) {
      threw = true
    }
    assertTrue("Expected un-decrypted v1 seed to fail closed", threw)
    assertEquals("Must never overwrite v1 ciphertext seed", 0, putCalls)
  }
}
