package com.xqus.locationr.live

import java.math.BigInteger
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.security.AlgorithmParameters
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.roundToInt

/**
 * What two phones agree on to share live positions, version 1. The relay's PROTOCOL.md describes
 * it. Pure JVM code, so it can be tested off the phone.
 */
object Protocol {
  const val KEY_BYTES = 65
  const val MAX_NAME = 40
  private const val COORDINATE_BYTES = 32

  private val curve: ECParameterSpec =
      AlgorithmParameters.getInstance("EC")
          .apply { init(ECGenParameterSpec("secp256r1")) }
          .getParameterSpec(ECParameterSpec::class.java)

  fun newIdentity(): Identity {
    val pair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    val point = (pair.public as ECPublicKey).w
    return Identity(byteArrayOf(4) + bytes(point.affineX) + bytes(point.affineY), pair.private.encoded)
  }

  /** The two directions between me and a friend. */
  fun channels(me: Identity, friend: ByteArray): Channels {
    val agreement = KeyAgreement.getInstance("ECDH")
    agreement.init(me.privateKey())
    agreement.doPhase(publicKey(friend), true)
    val secret = agreement.generateSecret()
    return Channels(
        toFriend = channel(secret, me.publicKey, friend),
        fromFriend = channel(secret, friend, me.publicKey),
    )
  }

  internal fun channel(secret: ByteArray, sender: ByteArray, receiver: ByteArray) =
      Channel(
          key = hkdf(secret, "locationr/v1/key".toByteArray() + sender + receiver),
          mailbox = hkdf(secret, "locationr/v1/box".toByteArray() + sender + receiver),
      )

  /** True for a point on the curve in the form `04 || x || y`. */
  fun isPublicKey(bytes: ByteArray): Boolean {
    if (bytes.size != KEY_BYTES || bytes[0] != 4.toByte()) return false
    val (x, y) = coordinates(bytes)
    val p = (curve.curve.field as ECFieldFp).p
    if (x >= p || y >= p) return false
    return y * y % p == (x * x * x + curve.curve.a * x + curve.curve.b).mod(p)
  }

  private fun publicKey(bytes: ByteArray) =
      coordinates(bytes).let { (x, y) ->
        KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), curve))
      }

  private fun coordinates(bytes: ByteArray) =
      BigInteger(1, bytes.copyOfRange(1, 1 + COORDINATE_BYTES)) to
          BigInteger(1, bytes.copyOfRange(1 + COORDINATE_BYTES, KEY_BYTES))

  /** [number] in exactly 32 bytes. */
  private fun bytes(number: BigInteger): ByteArray {
    val raw = number.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
    return ByteArray(COORDINATE_BYTES - raw.size) + raw
  }

  /** HKDF-SHA256 without a salt, for one block of 32 bytes. */
  private fun hkdf(secret: ByteArray, info: ByteArray): ByteArray =
      hmac(hmac(ByteArray(32), secret), info + 1)

  private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
      Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)
}

/** This phone's key pair for sharing. */
class Identity(val publicKey: ByteArray, private val privateEncoded: ByteArray) {
  fun privateKey(): PrivateKey =
      KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(privateEncoded))

  fun encode(): ByteArray = publicKey + privateEncoded

  companion object {
    fun decode(bytes: ByteArray) =
        Identity(
            bytes.copyOfRange(0, Protocol.KEY_BYTES),
            bytes.copyOfRange(Protocol.KEY_BYTES, bytes.size),
        )
  }
}

class Channels(val toFriend: Channel, val fromFriend: Channel)

/** One direction: who holds this can write or read the positions in it. */
class Channel(val key: ByteArray, val mailbox: ByteArray) {
  private val aad
    get() = "locationr/v1".toByteArray() + mailbox

  fun seal(position: LivePosition, nonce: ByteArray = ByteArray(NONCE).also(random::nextBytes)): ByteArray =
      nonce + cipher(Cipher.ENCRYPT_MODE, nonce).doFinal(position.encode())

  /** Null if it was not written by the friend, or was changed on the way. */
  fun open(message: ByteArray): LivePosition? {
    if (message.size != MESSAGE) return null
    return try {
      val plain =
          cipher(Cipher.DECRYPT_MODE, message.copyOf(NONCE)).doFinal(message, NONCE, MESSAGE - NONCE)
      LivePosition.decode(plain)
    } catch (_: GeneralSecurityException) {
      null
    }
  }

  private fun cipher(mode: Int, nonce: ByteArray) =
      Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        updateAAD(aad)
      }

  private companion object {
    const val NONCE = 12
    const val MESSAGE = NONCE + LivePosition.BYTES + 16
    val random = SecureRandom()
  }
}

data class LivePosition(
    val latitude: Double,
    val longitude: Double,
    /** NaN if unknown. */
    val accuracyMeters: Float,
    val measuredAt: Long,
    val sentAt: Long,
    val endsAt: Long,
    /** True if the phone has not moved and this repeats an earlier position. */
    val isRepeat: Boolean,
    /** Sharing goes on until the friend stops it, and [endsAt] is only when this message ends. */
    val isOpenEnded: Boolean = false,
    /** Nothing comes after this position. */
    val isOnce: Boolean = false,
) {
  fun encode(): ByteArray =
      ByteBuffer.allocate(BYTES)
          .put(VERSION)
          .put(((if (isRepeat) REPEAT else 0) or (if (isOpenEnded) OPEN_ENDED else 0) or (if (isOnce) ONCE else 0)).toByte())
          .putShort((if (accuracyMeters.isNaN()) UNKNOWN else accuracyMeters.roundToInt().coerceIn(0, UNKNOWN - 1)).toShort())
          .putLong(measuredAt)
          .putLong(sentAt)
          .putLong(endsAt)
          .putDouble(latitude)
          .putDouble(longitude)
          .array()

  companion object {
    const val BYTES = 64
    private const val VERSION: Byte = 1
    private const val UNKNOWN = 65535
    private const val REPEAT = 1
    private const val OPEN_ENDED = 2
    private const val ONCE = 4

    /** Null for another version, or a place that is not on Earth. */
    fun decode(bytes: ByteArray): LivePosition? {
      val buffer = ByteBuffer.wrap(bytes)
      if (buffer.get() != VERSION) return null
      val flags = buffer.get().toInt()
      val accuracy = buffer.short.toInt() and 0xFFFF
      val measuredAt = buffer.long
      val sentAt = buffer.long
      val endsAt = buffer.long
      val latitude = buffer.double
      val longitude = buffer.double
      if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
      return LivePosition(
          latitude,
          longitude,
          if (accuracy == UNKNOWN) Float.NaN else accuracy.toFloat(),
          measuredAt,
          sentAt,
          endsAt,
          isRepeat = flags and REPEAT != 0,
          isOpenEnded = flags and OPEN_ENDED != 0,
          isOnce = flags and ONCE != 0,
      )
    }
  }
}

/** What the QR code of a phone says. It holds nothing secret. */
class Invite(val publicKey: ByteArray, val relay: String, val name: String) {
  override fun toString(): String =
      "$PREFIX?v=1&k=${publicKey.toBase64Url()}&r=${encode(relay)}&n=${encode(name.take(Protocol.MAX_NAME))}"

  companion object {
    private const val PREFIX = "locationr://friend"

    /** Null if [text] is something else, or is not safe to use. */
    fun parse(text: String, isRelay: (String) -> Boolean = ::isSecureUrl): Invite? {
      if (!text.startsWith("$PREFIX?")) return null
      return try {
        val values =
            text.substringAfter('?').split('&').associate {
              it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
            }
        val key = Base64.getUrlDecoder().decode(values["k"].orEmpty())
        val relay = values["r"].orEmpty()
        if (values["v"] != "1" || !Protocol.isPublicKey(key) || !isRelay(relay)) return null
        Invite(key, relay, values["n"].orEmpty().filterNot(Char::isISOControl).trim().take(Protocol.MAX_NAME))
      } catch (_: IllegalArgumentException) {
        null
      }
    }

    // A space must be %20, not the + that this makes for web forms.
    private fun encode(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
  }
}

fun isSecureUrl(text: String): Boolean = isUrl(text, "https")

internal fun isUrl(text: String, vararg schemes: String): Boolean =
    try {
      val url = URI(text)
      url.scheme in schemes && !url.host.isNullOrEmpty() && url.userInfo == null && url.query == null && url.fragment == null
    } catch (_: URISyntaxException) {
      false
    }

fun ByteArray.toBase64Url(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(this)
