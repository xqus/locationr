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
 * What two phones agree on to share live positions. The relay's PROTOCOL.md describes it. Here are
 * the parts that both versions use, and version 1. Version 2 is in Friendship.kt and Ratchet.kt.
 * Pure JVM code, so it can be tested off the phone.
 */
object Protocol {
  const val KEY_BYTES = 65
  internal const val SHORT_KEY_BYTES = 33
  internal const val NONCE_BYTES = 12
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
    val secret = agree(me, friend)
    return Channels(
        toFriend = channel(secret, me.publicKey, friend),
        fromFriend = channel(secret, friend, me.publicKey),
    )
  }

  /** ECDH: the same 32 bytes for both, who each have one of the private keys. */
  internal fun agree(me: Identity, other: ByteArray): ByteArray =
      KeyAgreement.getInstance("ECDH").run {
        init(me.privateKey())
        doPhase(publicKey(other), true)
        generateSecret()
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

  /** `02` or `03`, for even or odd `y`, then `x`. */
  internal fun shortKey(key: ByteArray): ByteArray =
      byteArrayOf((2 + (key[KEY_BYTES - 1].toInt() and 1)).toByte()) + key.copyOfRange(1, SHORT_KEY_BYTES)

  /** The whole key of a [shortKey], or null if it is not one. */
  internal fun longKey(short: ByteArray): ByteArray? {
    if (short.size != SHORT_KEY_BYTES || short[0] !in 2..3) return null
    val p = (curve.curve.field as ECFieldFp).p
    val x = BigInteger(1, short.copyOfRange(1, SHORT_KEY_BYTES))
    if (x >= p) return null
    // For this curve, p mod 4 is 3, so this power is the square root if there is one.
    val root = (x * x * x + curve.curve.a * x + curve.curve.b).modPow((p + BigInteger.ONE).shiftRight(2), p)
    val y = if (root.testBit(0) == (short[0] == 3.toByte())) root else p - root
    return (byteArrayOf(4) + bytes(x) + bytes(y)).takeIf(::isPublicKey)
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

  internal fun hkdf(
      secret: ByteArray,
      info: ByteArray,
      size: Int = 32,
      salt: ByteArray = ByteArray(32),
  ): ByteArray {
    val key = hmac(salt, secret)
    var block = ByteArray(0)
    var result = ByteArray(0)
    var i = 1
    while (result.size < size) {
      block = hmac(key, block + info + i++.toByte())
      result += block
    }
    return result.copyOf(size)
  }

  internal fun hmac(key: ByteArray, data: ByteArray): ByteArray =
      Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

  internal fun seal(key: ByteArray, nonce: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray =
      gcm(Cipher.ENCRYPT_MODE, key, nonce, aad).doFinal(plain)

  /** Null if it was sealed with another key, or changed. */
  internal fun open(key: ByteArray, nonce: ByteArray, sealed: ByteArray, aad: ByteArray): ByteArray? =
      try {
        gcm(Cipher.DECRYPT_MODE, key, nonce, aad).doFinal(sealed)
      } catch (_: GeneralSecurityException) {
        null
      }

  private fun gcm(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray) =
      Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        updateAAD(aad)
      }

  internal fun randomBytes(size: Int) = ByteArray(size).also(random::nextBytes)

  private val random = SecureRandom()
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

  fun seal(position: LivePosition, nonce: ByteArray = Protocol.randomBytes(Protocol.NONCE_BYTES)): ByteArray =
      nonce + Protocol.seal(key, nonce, position.encode(), aad)

  /** Null if it was not written by the friend, or was changed on the way. */
  fun open(message: ByteArray): LivePosition? {
    if (message.size != MESSAGE_BYTES) return null
    val nonce = message.copyOf(Protocol.NONCE_BYTES)
    val sealed = message.copyOfRange(Protocol.NONCE_BYTES, message.size)
    return Protocol.open(key, nonce, sealed, aad)?.let(LivePosition::decode)
  }

  private companion object {
    const val MESSAGE_BYTES = Protocol.NONCE_BYTES + LivePosition.BYTES + 16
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
    val details: PhoneDetails = PhoneDetails(),
    /** When this phone first heard that sharing goes on until [endsAt], or 0. It is not part of the message. */
    val sharedSince: Long = 0,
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
          .also(details::encode)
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
          details = PhoneDetails.decode(buffer),
      )
    }
  }
}

/** What the QR code of a phone says. With the [token] one request can be sent to it. */
class Invite(val publicKey: ByteArray, val token: ByteArray, val relay: String, val name: String) {
  override fun toString(): String =
      "$PREFIX?v=2&k=${publicKey.toBase64Url()}&t=${token.toBase64Url()}&r=${encode(relay)}" +
          "&n=${encode(name.take(Protocol.MAX_NAME))}"

  companion object {
    private const val PREFIX = "locationr://friend"

    /** True for the code of an app before 0.10.0, which has to be updated first. */
    fun isOld(text: String) = text.startsWith("$PREFIX?") && "v=1" in text.substringAfter('?').split('&')

    /** Null if [text] is something else, or is not safe to use. */
    fun parse(text: String, isRelay: (String) -> Boolean = ::isSecureUrl): Invite? {
      if (!text.startsWith("$PREFIX?")) return null
      return try {
        val values =
            text.substringAfter('?').split('&').associate {
              it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
            }
        val key = Base64.getUrlDecoder().decode(values["k"].orEmpty())
        val token = Base64.getUrlDecoder().decode(values["t"].orEmpty())
        val relay = values["r"].orEmpty()
        if (values["v"] != "2" || !Protocol.isPublicKey(key) || token.size != Friendship.TOKEN_BYTES) return null
        if (!isRelay(relay) || relay.toByteArray().size > Friendship.MOST_RELAY_BYTES) return null
        Invite(key, token, relay, cleanName(values["n"].orEmpty()))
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

/** The QR code of a fingerprint, for the friend beside the user to scan. */
object VerifyCode {
  enum class Result {
    Same,
    Different,
  }

  private const val PREFIX = "locationr://verify?v=1&f="

  fun of(digits: String) = PREFIX + digits

  /** Null if [text] is not such a code. */
  fun compare(text: String, digits: String): Result? {
    val theirs = text.removePrefix(PREFIX)
    if (theirs == text || theirs.length != 60 || !theirs.all { it in '0'..'9' }) return null
    return if (theirs == digits) Result.Same else Result.Different
  }
}
