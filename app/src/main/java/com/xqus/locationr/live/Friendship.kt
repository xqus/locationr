package com.xqus.locationr.live

import com.xqus.locationr.live.Ratchet.halves
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.MessageDigest

/** How two phones become friends in version 2, see PROTOCOL.md. */
internal object Friendship {
  const val ID_BYTES = 8
  const val TOKEN_BYTES = 16
  const val REQUEST_BYTES = 256
  const val MOST_RELAY_BYTES = 100
  private const val INNER_BYTES = 167
  private const val TEXT_AT = 52

  /** What the two directions of one friendship are made of. */
  class Direction(pair: ByteArray, sender: ByteArray, receiver: ByteArray, id: ByteArray) {
    private val tail = sender + receiver + id
    val headerKey = Protocol.hkdf(pair, Ratchet.label + "/header".toByteArray() + tail)
    val mailbox = Protocol.hkdf(pair, Ratchet.label + "/box".toByteArray() + tail)
    val endProof = Protocol.hkdf(pair, Ratchet.label + "/end".toByteArray() + tail)
  }

  /** Where a friendship starts: [sending] is null for the one who asked, until the answer has come. */
  class Start(val reading: Reading, val sending: Sending?, val toFriend: Direction, val fromFriend: Direction)

  /** For the one who asks, with the [asking] key that is in the request. */
  fun ask(me: Identity, friend: ByteArray, asking: Identity, id: ByteArray): Start {
    val pair = Protocol.agree(me, friend) + Protocol.agree(asking, friend)
    val to = Direction(pair, me.publicKey, friend, id)
    val from = Direction(pair, friend, me.publicKey, id)
    return Start(reading(to, from, root = null, own = asking, theirs = null), null, to, from)
  }

  /** The root and the friend's first chain, once the friend has answered with [approving]. */
  fun begin(me: Identity, friend: ByteArray, asking: Identity, id: ByteArray, approving: ByteArray) =
      start(
          Protocol.agree(me, friend) +
              Protocol.agree(me, approving) +
              Protocol.agree(asking, friend) +
              Protocol.agree(asking, approving),
          me.publicKey + friend + id + asking.publicKey + approving,
      )

  /** For the one who approves. */
  fun approve(me: Identity, request: Request, approving: Identity = Protocol.newIdentity()): Start {
    val friend = request.publicKey
    val pair = Protocol.agree(me, friend) + Protocol.agree(me, request.askingKey)
    val to = Direction(pair, me.publicKey, friend, request.id)
    val from = Direction(pair, friend, me.publicKey, request.id)
    val (root, chain) =
        start(
            Protocol.agree(me, friend) +
                Protocol.agree(approving, friend) +
                Protocol.agree(me, request.askingKey) +
                Protocol.agree(approving, request.askingKey),
            friend + me.publicKey + request.id + request.askingKey + approving.publicKey,
        )
    val sending = Sending(Protocol.shortKey(approving.publicKey), chain, 0, to.headerKey, to.mailbox)
    return Start(reading(to, from, root, approving, request.askingKey), sending, to, from)
  }

  private fun start(secrets: ByteArray, names: ByteArray) =
      Protocol.hkdf(secrets, Ratchet.label + "/start".toByteArray() + names, 64).halves()

  private fun reading(to: Direction, from: Direction, root: ByteArray?, own: Identity, theirs: ByteArray?) =
      Reading(from.headerKey, from.mailbox, from.endProof, to.headerKey, to.mailbox, root, own, theirs, null, 0, null)

  fun requestMailbox(token: ByteArray, asked: ByteArray) =
      Protocol.hkdf(token, Ratchet.label + "/request-box".toByteArray() + asked)

  private fun outerKey(token: ByteArray, asked: ByteArray) =
      Protocol.hkdf(token, Ratchet.label + "/request-key".toByteArray() + asked)

  private val requestLabel = Ratchet.label + "/request".toByteArray()

  fun sealRequest(
      me: Identity,
      asked: ByteArray,
      token: ByteArray,
      request: Request,
      innerNonce: ByteArray = Protocol.randomBytes(Protocol.NONCE_BYTES),
      outerNonce: ByteArray = Protocol.randomBytes(Protocol.NONCE_BYTES),
  ): ByteArray {
    val names = me.publicKey + asked
    val innerKey = Protocol.hkdf(Protocol.agree(me, asked), requestLabel + names)
    val inner = innerNonce + Protocol.seal(innerKey, innerNonce, request.encode(), requestLabel + names)
    val outerAad = requestLabel + requestMailbox(token, asked)
    return outerNonce +
        Protocol.seal(outerKey(token, asked), outerNonce, Protocol.shortKey(me.publicKey) + inner, outerAad)
  }

  /** Null if it is not a request to this phone, or not one to trust. */
  fun openRequest(
      me: Identity,
      token: ByteArray,
      sealed: ByteArray,
      isRelay: (String) -> Boolean = ::isSecureUrl,
  ): Request? {
    if (sealed.size != REQUEST_BYTES) return null
    val outerAad = requestLabel + requestMailbox(token, me.publicKey)
    val outer = openNonced(outerKey(token, me.publicKey), sealed, outerAad) ?: return null
    val asker = Protocol.longKey(outer.copyOf(Protocol.SHORT_KEY_BYTES)) ?: return null
    if (asker.contentEquals(me.publicKey)) return null
    val names = asker + me.publicKey
    val innerKey = Protocol.hkdf(Protocol.agree(me, asker), requestLabel + names)
    val inner = outer.copyOfRange(Protocol.SHORT_KEY_BYTES, outer.size)
    val plain = openNonced(innerKey, inner, requestLabel + names) ?: return null
    return Request.decode(asker, plain)?.takeIf { isRelay(it.relay) }
  }

  private fun openNonced(key: ByteArray, sealed: ByteArray, aad: ByteArray) =
      Protocol.open(
          key,
          sealed.copyOf(Protocol.NONCE_BYTES),
          sealed.copyOfRange(Protocol.NONCE_BYTES, sealed.size),
          aad,
      )

  /** What the message that ends a friendship is, to the one who gets it. */
  fun end(endProof: ByteArray) = endProof + Protocol.randomBytes(Ratchet.MESSAGE_BYTES - Ratchet.PROOF_BYTES)

  /** The token of a request between two who were friends in version 1. */
  fun upgradeToken(me: Identity, friend: ByteArray): ByteArray {
    val (lower, higher) = inOrder(me.publicKey, friend)
    return Protocol.hkdf(
        Protocol.agree(me, friend),
        Ratchet.label + "/upgrade".toByteArray() + lower + higher,
        TOKEN_BYTES,
    )
  }

  /** The same 60 digits on both phones, if nobody is between them. */
  fun fingerprint(mine: ByteArray, theirs: ByteArray): String =
      inOrder(mine, theirs).let { (lower, higher) -> half(lower) + half(higher) }

  private fun half(key: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-512").digest("locationr/fingerprint/v1".toByteArray() + key)
    return (0 until 6).joinToString("") { i ->
      val number = BigInteger(1, digest.copyOfRange(i * 5, i * 5 + 5)).toLong()
      (number % 100_000).toString().padStart(5, '0')
    }
  }

  /** The two keys, compared as unsigned bytes. */
  fun inOrder(a: ByteArray, b: ByteArray) = if (isLower(a, b)) a to b else b to a

  fun isLower(a: ByteArray, b: ByteArray) = BigInteger(1, a) < BigInteger(1, b)

  /** @property publicKey who asks. It is not in the part that [encode] gives */
  class Request(
      val publicKey: ByteArray,
      val id: ByteArray,
      val madeAt: Long,
      val askingKey: ByteArray,
      val relay: String,
      val name: String,
  ) {
    fun encode(): ByteArray {
      val relayBytes = relay.toByteArray()
      require(relayBytes.size <= MOST_RELAY_BYTES) { "The relay address is too long" }
      val nameBytes = name.toByteArray().cut(INNER_BYTES - TEXT_AT - relayBytes.size)
      return ByteBuffer.allocate(INNER_BYTES)
          .put(VERSION)
          .put(id)
          .putLong(madeAt)
          .put(Protocol.shortKey(askingKey))
          .put(relayBytes.size.toByte())
          .put(nameBytes.size.toByte())
          .put(relayBytes)
          .put(nameBytes)
          .array()
    }

    companion object {
      private const val VERSION: Byte = 2

      fun decode(publicKey: ByteArray, plain: ByteArray): Request? {
        if (plain.size != INNER_BYTES) return null
        val buffer = ByteBuffer.wrap(plain)
        if (buffer.get() != VERSION) return null
        val id = ByteArray(ID_BYTES).also(buffer::get)
        val madeAt = buffer.long
        val askingKey = Protocol.longKey(ByteArray(Protocol.SHORT_KEY_BYTES).also(buffer::get)) ?: return null
        val relaySize = buffer.get().toInt()
        val nameSize = buffer.get().toInt()
        if (relaySize !in 0..MOST_RELAY_BYTES || nameSize !in 0..buffer.remaining() - relaySize) return null
        val relay = String(ByteArray(relaySize).also(buffer::get))
        val name = String(ByteArray(nameSize).also(buffer::get))
        return Request(publicKey, id, madeAt, askingKey, relay, cleanName(name))
      }

      /** At most [size] bytes of UTF-8, without half a character at the end. */
      private fun ByteArray.cut(size: Int): ByteArray {
        if (this.size <= size) return this
        var end = size
        while (end > 0 && this[end].toInt() and 0xC0 == 0x80) end--
        return copyOf(end)
      }
    }
  }
}

/** A name from someone else, which must not be able to look like something it is not. */
/** Without what can't be seen, or a name could look like that of another friend and not be the same. */
internal fun cleanName(name: String) =
    name
        .filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }
        .trim()
        .take(Protocol.MAX_NAME)

/** What the 64 bytes in a message of version 2 say. */
internal sealed interface Content {
  val sentAt: Long
  val endsAt: Long

  data class At(val position: LivePosition) : Content {
    override val sentAt
      get() = position.sentAt

    override val endsAt
      get() = position.endsAt
  }

  /** "We are friends, and I have your newest keys". */
  data class Accept(override val sentAt: Long, override val endsAt: Long) : Content

  fun encode(): ByteArray =
      when (this) {
        is At -> position.encode()
        is Accept ->
            ByteBuffer.allocate(Ratchet.BODY_BYTES).put(0, ACCEPT).putLong(12, sentAt).putLong(20, endsAt).array()
      }

  companion object {
    private const val ACCEPT: Byte = 2

    /** Null for a kind that this version of the app does not know. */
    fun decode(body: ByteArray): Content? {
      if (body[0] != ACCEPT) return LivePosition.decode(body)?.let(::At)
      val buffer = ByteBuffer.wrap(body)
      return Accept(buffer.getLong(12), buffer.getLong(20))
    }
  }
}
