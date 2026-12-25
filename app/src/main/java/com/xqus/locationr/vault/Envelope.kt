package com.xqus.locationr.vault

import java.nio.ByteBuffer
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/** The cryptographic primitives of the vault. Pure JVM code, so it can be tested off the phone. */
object Envelope {
  const val RSA_TRANSFORMATION = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding"
  private const val IV_BYTES = 12
  private const val TAG_BITS = 128
  private val random = SecureRandom()

  /** Android Keystore supports MGF1 with SHA-1 on every version, so both sides name it. */
  val oaep = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)

  fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256, random) }.generateKey()

  /** IV followed by ciphertext. [context] is authenticated, so a blob can't be moved elsewhere. */
  fun seal(key: SecretKey, plain: ByteArray, context: String): ByteArray {
    val iv = ByteArray(IV_BYTES).also(random::nextBytes)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
    cipher.updateAAD(context.toByteArray())
    return iv + cipher.doFinal(plain)
  }

  fun open(key: SecretKey, blob: ByteArray, context: String): ByteArray {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, blob, 0, IV_BYTES))
    cipher.updateAAD(context.toByteArray())
    return cipher.doFinal(blob, IV_BYTES, blob.size - IV_BYTES)
  }

  fun wrapForOwner(publicKey: PublicKey, key: SecretKey): ByteArray =
      Cipher.getInstance(RSA_TRANSFORMATION)
          .apply { init(Cipher.ENCRYPT_MODE, publicKey, oaep) }
          .doFinal(key.encoded)

  fun aesKey(bytes: ByteArray): SecretKey = SecretKeySpec(bytes, "AES")
}

/** One recorded position. */
data class TrackPoint(
    val timeMillis: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    /** NaN when the phone did not report one. */
    val altitudeMeters: Float,
    /** True for the first position after the user pressed Start. */
    val startsNewTrack: Boolean,
) {
  fun encode(): ByteArray =
      ByteBuffer.allocate(SIZE)
          .put(VERSION)
          .putLong(timeMillis)
          .putDouble(latitude)
          .putDouble(longitude)
          .putFloat(accuracyMeters)
          .putFloat(altitudeMeters)
          .put(if (startsNewTrack) 1 else 0)
          .array()

  companion object {
    private const val VERSION: Byte = 1
    private const val SIZE = 1 + 8 + 8 + 8 + 4 + 4 + 1

    fun decode(bytes: ByteArray): TrackPoint {
      val buffer = ByteBuffer.wrap(bytes)
      require(buffer.get() == VERSION) { "Unknown point format" }
      return TrackPoint(
          buffer.long,
          buffer.double,
          buffer.double,
          buffer.float,
          buffer.float,
          buffer.get() == 1.toByte(),
      )
    }
  }
}
