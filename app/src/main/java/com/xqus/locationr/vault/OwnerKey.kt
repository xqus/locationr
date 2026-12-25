package com.xqus.locationr.vault

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.UnrecoverableKeyException
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.SecretKey

/** Android has destroyed the key, which happens when the phone's screen lock is removed. */
class KeyLostException : Exception()

/**
 * An RSA key pair in the Android Keystore. Anyone in the app can encrypt to it, which is what lets
 * the recorder work while the app is locked. The private half never leaves the phone's secure
 * hardware and works only for a few seconds after a fingerprint, face or PIN.
 */
class OwnerKey(context: Context) {
  private val prefs = context.getSharedPreferences("vault", Context.MODE_PRIVATE)

  /** Null until the first unlock. */
  val publicKey: PublicKey?
    get() =
        prefs.getString(PUBLIC_KEY, null)?.let {
          KeyFactory.getInstance("RSA")
              .generatePublic(X509EncodedKeySpec(Base64.decode(it, Base64.NO_WRAP)))
        }

  /** Needs a secure lock screen. */
  fun createIfMissing() {
    if (publicKey != null) return
    val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, PROVIDER)
    generator.initialize(
        KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(2048)
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(
                AUTH_VALID_SECONDS,
                KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
            )
            .build(),
    )
    val encoded = generator.generateKeyPair().public.encoded
    prefs.edit().putString(PUBLIC_KEY, Base64.encodeToString(encoded, Base64.NO_WRAP)).commit()
  }

  /** Works only just after the user has proved who they are. */
  fun unwrap(wrapped: ByteArray): SecretKey {
    val key = privateKey()
    var attempt = 0
    while (true) {
      try {
        val cipher = Cipher.getInstance(Envelope.RSA_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, Envelope.oaep)
        return Envelope.aesKey(cipher.doFinal(wrapped))
      } catch (e: KeyPermanentlyInvalidatedException) {
        throw KeyLostException()
      } catch (e: UserNotAuthenticatedException) {
        // The Keystore can hear about the unlock a moment after the app does.
        if (++attempt >= 8) throw e
        Thread.sleep(150)
      }
    }
  }

  fun destroy() {
    KeyStore.getInstance(PROVIDER).apply { load(null) }.deleteEntry(ALIAS)
    prefs.edit().clear().commit()
  }

  private fun privateKey(): PrivateKey =
      try {
        KeyStore.getInstance(PROVIDER).apply { load(null) }.getKey(ALIAS, null) as PrivateKey?
      } catch (e: UnrecoverableKeyException) {
        null
      } ?: throw KeyLostException()

  private companion object {
    const val PROVIDER = "AndroidKeyStore"
    const val ALIAS = "owner"
    const val PUBLIC_KEY = "owner_public_key"
    const val AUTH_VALID_SECONDS = 20
  }
}
