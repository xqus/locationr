package com.xqus.locationr.live

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest

/**
 * The Double Ratchet of version 2, see "Keys of a friendship" and "Messages" in PROTOCOL.md. Each
 * message has a key of its own.
 *
 * Nothing here changes in place: sending and reading give the state to store. The caller must store it
 * before it sends or trusts a message.
 */
internal object Ratchet {
  const val MESSAGE_BYTES = 145
  const val BODY_BYTES = 64
  const val PROOF_BYTES = 32

  /** A phone that was out of reach for long may have missed many, but nobody misses more. */
  const val MOST_MISSED = 1_000_000L

  val label = "locationr/v2".toByteArray()

  private val one = byteArrayOf(1)
  private val two = byteArrayOf(2)

  fun messageKey(chain: ByteArray) = Protocol.hmac(chain, one)

  fun nextChain(chain: ByteArray) = Protocol.hmac(chain, two)

  /** The new root and a new chain. */
  fun step(root: ByteArray, own: Identity, theirs: ByteArray): Pair<ByteArray, ByteArray> =
      Protocol.hkdf(Protocol.agree(own, theirs), label + "/ratchet".toByteArray(), 64, salt = root).halves()

  fun ByteArray.halves() = copyOf(size / 2) to copyOfRange(size / 2, size)
}

/** What is needed to send to a friend. It is kept where it can be used while the app is locked. */
internal class Sending(
    /** Our newest public key, short. */
    private val ratchetKey: ByteArray,
    private val chain: ByteArray,
    /** Of the next message. */
    private val number: Int,
    private val headerKey: ByteArray,
    val mailbox: ByteArray,
) {
  class Sealed(val message: ByteArray, val next: Sending)

  /** Store [Sealed.next] before the message leaves the phone, or a key could be used twice. */
  fun seal(body: ByteArray, nonce: ByteArray = Protocol.randomBytes(Protocol.NONCE_BYTES)): Sealed {
    require(body.size == Ratchet.BODY_BYTES)
    val aad = Ratchet.label + mailbox
    val head = Protocol.seal(headerKey, nonce, bytes { write(ratchetKey); writeInt(number) }, aad)
    val sealed = Protocol.seal(Ratchet.messageKey(chain), nonce, body, aad + head)
    return Sealed(nonce + head + sealed, Sending(ratchetKey, Ratchet.nextChain(chain), number + 1, headerKey, mailbox))
  }

  /** The friend has not been sent anything with the newest keys. */
  val isUnused
    get() = number == 0

  /** True if both come from the same step, however far each has gone. */
  fun isSameChain(other: Sending) = ratchetKey.contentEquals(other.ratchetKey)

  fun encode() = bytes {
    write(ratchetKey)
    write(chain)
    writeInt(number)
    write(headerKey)
    write(mailbox)
  }

  companion object {
    fun decode(bytes: ByteArray): Sending =
        DataInputStream(ByteArrayInputStream(bytes)).run {
          Sending(take(Protocol.SHORT_KEY_BYTES), take(32), readInt(), take(32), take(32))
        }
  }
}

/** What is needed to read from a friend, and to make new keys. It is kept in the vault. */
internal class Reading(
    private val headerKey: ByteArray,
    val mailbox: ByteArray,
    val endProof: ByteArray,
    /** For what this phone sends, with each new chain. */
    private val sendingHeaderKey: ByteArray,
    val sendingMailbox: ByteArray,
    /** Null for the one who asked, until the friend has answered. */
    private val root: ByteArray?,
    val own: Identity,
    /** The newest key from the friend. */
    private val theirs: ByteArray?,
    private val chain: ByteArray?,
    /** Of the next message in [chain]. */
    private val number: Long,
    /** Of the newest message, which the relay hands out many times. */
    private val kept: Kept?,
) {
  class Kept(val theirs: ByteArray, val number: Long, val key: ByteArray)

  sealed interface Opened

  /** The friend has ended the friendship. */
  data object End : Opened

  /**
   * @property next what to store before anything in [body] is used
   * @property sending the start of a new chain, which replaces the one before it. Null if it goes on
   */
  class Message(val body: ByteArray, val next: Reading, val sending: Sending?) : Opened

  /** True once a message from the friend was read. */
  val hasRead
    get() = kept != null || chain != null

  /**
   * Null if the message is refused, and then nothing has changed.
   *
   * @param begin gives root and first chain when the friend answers with this key
   */
  fun open(
      message: ByteArray,
      begin: (ByteArray) -> Pair<ByteArray, ByteArray>,
      newKeys: () -> Identity = Protocol::newIdentity,
  ): Opened? {
    if (message.size != Ratchet.MESSAGE_BYTES) return null
    if (isEnd(message, endProof)) return End
    val aad = Ratchet.label + mailbox
    val nonce = message.copyOf(Protocol.NONCE_BYTES)
    val head = message.copyOfRange(Protocol.NONCE_BYTES, BODY_AT)
    val sealed = message.copyOfRange(BODY_AT, message.size)
    val header = Protocol.open(headerKey, nonce, head, aad) ?: return null
    val key = Protocol.longKey(header.copyOf(Protocol.SHORT_KEY_BYTES)) ?: return null
    val at = DataInputStream(header.inputStream(Protocol.SHORT_KEY_BYTES, Int.SIZE_BYTES)).readInt().toUInt().toLong()

    if (kept != null && kept.number == at && kept.theirs.contentEquals(key)) {
      return Protocol.open(kept.key, nonce, sealed, aad + head)?.let { Message(it, this, null) }
    }
    if (theirs != null && theirs.contentEquals(key)) {
      val (messageKey, next) = walk(chain ?: return null, number, at) ?: return null
      val body = Protocol.open(messageKey, nonce, sealed, aad + head) ?: return null
      return Message(body, with(root, own, key, next, at + 1, Kept(key, at, messageKey)), null)
    }

    val (readRoot, readChain) = if (root == null) begin(key) else Ratchet.step(root, own, key)
    val (messageKey, next) = walk(readChain, 0, at) ?: return null
    val body = Protocol.open(messageKey, nonce, sealed, aad + head) ?: return null
    val fresh = newKeys()
    val (newRoot, sendChain) = Ratchet.step(readRoot, fresh, key)
    return Message(
        body,
        with(newRoot, fresh, key, next, at + 1, Kept(key, at, messageKey)),
        Sending(Protocol.shortKey(fresh.publicKey), sendChain, 0, sendingHeaderKey, sendingMailbox),
    )
  }

  /** Without the key of the newest message, for when that has ended. */
  fun forgetNewest() = if (kept == null) this else with(root, own, theirs, chain, number, null)

  /** The key of message [to], and the chain after it. Null for a message that was passed. */
  private fun walk(chain: ByteArray, from: Long, to: Long): Pair<ByteArray, ByteArray>? {
    if (to < from || to - from > Ratchet.MOST_MISSED) return null
    var at = chain
    repeat((to - from).toInt()) { at = Ratchet.nextChain(at) }
    return Ratchet.messageKey(at) to Ratchet.nextChain(at)
  }

  private fun with(
      root: ByteArray?,
      own: Identity,
      theirs: ByteArray?,
      chain: ByteArray?,
      number: Long,
      kept: Kept?,
  ) = Reading(headerKey, mailbox, endProof, sendingHeaderKey, sendingMailbox, root, own, theirs, chain, number, kept)

  fun encode() = bytes {
    for (fixed in listOf(headerKey, mailbox, endProof, sendingHeaderKey, sendingMailbox)) write(fixed)
    writePart(root)
    writePart(own.encode())
    writePart(theirs)
    writePart(chain)
    writeLong(number)
    writePart(kept?.let { bytes { write(it.theirs); writeLong(it.number); write(it.key) } })
  }

  companion object {
    private const val BODY_AT = Protocol.NONCE_BYTES + Protocol.SHORT_KEY_BYTES + Int.SIZE_BYTES + 16

    /** All that can be read without the vault. Takes the same time whatever the answer is. */
    fun isEnd(message: ByteArray, endProof: ByteArray) =
        message.size == Ratchet.MESSAGE_BYTES &&
            MessageDigest.isEqual(message.copyOf(Ratchet.PROOF_BYTES), endProof)

    fun decode(bytes: ByteArray): Reading =
        DataInputStream(ByteArrayInputStream(bytes)).run {
          Reading(
              take(32),
              take(32),
              take(32),
              take(32),
              take(32),
              takePart(),
              Identity.decode(checkNotNull(takePart())),
              takePart(),
              takePart(),
              readLong(),
              takePart()?.let { part ->
                DataInputStream(ByteArrayInputStream(part)).run { Kept(take(Protocol.KEY_BYTES), readLong(), take(32)) }
              },
          )
        }
  }
}

internal fun bytes(write: DataOutputStream.() -> Unit): ByteArray =
    ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()

internal fun DataInputStream.take(size: Int) = ByteArray(size).also(::readFully)

/** With its size in front. No part is empty, so 0 stands for null. */
internal fun DataOutputStream.writePart(part: ByteArray?) {
  writeInt(part?.size ?: 0)
  if (part != null) write(part)
}

internal fun DataInputStream.takePart(): ByteArray? = readInt().let { if (it == 0) null else take(it) }
