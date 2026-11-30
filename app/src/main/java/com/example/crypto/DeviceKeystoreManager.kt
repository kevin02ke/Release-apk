package com.example.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

object DeviceKeystoreManager {

  private const val ANDROID_KEYSTORE = "AndroidKeyStore"
  private const val SIGNING_KEY_ALIAS = "z3x_device_identity_ecdsa_p256"

  @Volatile private var fallbackSoftwareKeyPair: KeyPair? = null

  fun ensureSigningKeyPairAndGetFingerprint(): String {
    val publicKey = getOrCreateKeyPair().public
    return computePublicKeyFingerprint(publicKey)
  }

  fun signPayload(payload: ByteArray): String {
    val privateKey = getOrCreateKeyPair().private
    return try {
      val signature = Signature.getInstance("SHA256withECDSA")
      signature.initSign(privateKey)
      signature.update(payload)
      Base64.encodeToString(signature.sign(), Base64.NO_WRAP)
    } catch (_: Exception) {
      ""
    }
  }

  fun computePublicKeyFingerprint(publicKey: PublicKey): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(publicKey.encoded)
    return digest.joinToString("") { "%02x".format(it) }
  }

  private fun getOrCreateKeyPair(): KeyPair {
    try {
      val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
      val existingPrivate = keyStore.getKey(SIGNING_KEY_ALIAS, null) as? PrivateKey
      val existingCert = keyStore.getCertificate(SIGNING_KEY_ALIAS)
      if (existingPrivate != null && existingCert != null) {
        return KeyPair(existingCert.publicKey, existingPrivate)
      }

      val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
      val spec =
        KeyGenParameterSpec.Builder(
            SIGNING_KEY_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
          )
          .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
          .setDigests(KeyProperties.DIGEST_SHA256)
          .setUnlockedDeviceRequired(false)
          .build()
      generator.initialize(spec)
      return generator.generateKeyPair()
    } catch (_: Exception) {
      // Fallback for JVM/Robolectric unit tests where AndroidKeyStore provider is unavailable.
      fallbackSoftwareKeyPair?.let { return it }
      val generator = KeyPairGenerator.getInstance("EC")
      generator.initialize(ECGenParameterSpec("secp256r1"))
      return generator.generateKeyPair().also { fallbackSoftwareKeyPair = it }
    }
  }
}
