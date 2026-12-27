package com.xqus.locationr.live

import com.xqus.locationr.vault.Friend
import java.io.ByteArrayInputStream
import java.io.DataInputStream

/** The secret side of a friendship in version 2, which can only be read while the app is unlocked. */
internal data class Bond(
    /** The random part of the request that it began with. */
    val id: ByteArray,
    /** This phone asked, and the friend approved. */
    val isAsker: Boolean,
    /** When the request was made or received, by the clock of this phone. */
    val requestedAt: Long,
    /** The relay that the friend was told of. */
    val relay: String,
    /** What ends the friendship from this side. */
    val endProof: ByteArray,
    /** Where the request was put, on the friend's relay. Null for the one who approved. */
    val requestMailbox: ByteArray?,
    val reading: Reading,
    /** The start of a new sending chain, until it is stored where the [Outbox] keeps it. */
    val pending: Sending? = null,
    /** The friend has read something from this phone. */
    val isConfirmed: Boolean = false,
    /** They were friends in version 1. */
    val isUpgrade: Boolean = false,
    /** When the newest position from the friend was sent. An older one is not shown. */
    val newestAt: Long = 0,
    /** When the friend's sharing ends, and when this phone first heard of that end. */
    val sharedUntil: Long = 0,
    val sharedSince: Long = 0,
) {
  fun encode() = bytes {
    writeByte(VERSION)
    write(id)
    writeBoolean(isAsker)
    writeLong(requestedAt)
    writePart(relay.toByteArray())
    write(endProof)
    writePart(requestMailbox)
    writePart(reading.encode())
    writePart(pending?.encode())
    writeBoolean(isConfirmed)
    writeBoolean(isUpgrade)
    writeLong(newestAt)
    writeLong(sharedUntil)
    writeLong(sharedSince)
  }

  companion object {
    private const val VERSION = 2

    fun decode(bytes: ByteArray): Bond =
        DataInputStream(ByteArrayInputStream(bytes)).run {
          val version = readByte().toInt()
          require(version in 1..VERSION) { "Unknown friendship format" }
          Bond(
              id = take(Friendship.ID_BYTES),
              isAsker = readBoolean(),
              requestedAt = readLong(),
              relay = String(checkNotNull(takePart())),
              endProof = take(Ratchet.PROOF_BYTES),
              requestMailbox = takePart(),
              reading = Reading.decode(checkNotNull(takePart())),
              pending = takePart()?.let(Sending::decode),
              isConfirmed = readBoolean(),
              isUpgrade = readBoolean(),
              newestAt = readLong(),
              sharedUntil = if (version < 2) 0 else readLong(),
              sharedSince = if (version < 2) 0 else readLong(),
          )
        }
  }
}

/** A request that waits for the user, or for the relay if it needs no answer. */
internal class Incoming(
    val request: Friendship.Request,
    /** By the clock of this phone, because the asker's may be wrong. */
    val receivedAt: Long,
    /** The user has accepted or asked this friend before, so there is nothing to ask. */
    val isApproved: Boolean,
) {
  val friendId = request.publicKey.toBase64Url()

  fun encode() = bytes {
    write(request.publicKey)
    writePart(request.encode())
    writeLong(receivedAt)
    writeBoolean(isApproved)
  }

  companion object {
    fun decode(bytes: ByteArray): Incoming =
        DataInputStream(ByteArrayInputStream(bytes)).run {
          val key = take(Protocol.KEY_BYTES)
          val request = checkNotNull(Friendship.Request.decode(key, checkNotNull(takePart())))
          Incoming(request, readLong(), readBoolean())
        }
  }
}

/** What the code on the screen lets one friend do, once. */
internal class CodeToken(val token: ByteArray, val madeAt: Long, val relay: String) {
  fun isGood(now: Long) = now - madeAt in 0 until DAY

  fun encode() = bytes {
    write(token)
    writeLong(madeAt)
    writePart(relay.toByteArray())
  }

  companion object {
    fun decode(bytes: ByteArray): CodeToken =
        DataInputStream(ByteArrayInputStream(bytes)).run {
          CodeToken(take(Friendship.TOKEN_BYTES), readLong(), String(checkNotNull(takePart())))
        }
  }
}

/** What the [Circle] keeps in the vault. Each of these is written before it returns. */
internal interface FriendBook {
  /** False while locked. Then all else throws [VaultLockedException]. */
  val isOpen: Boolean

  fun identity(): Identity

  fun friends(): List<Friend>

  fun bond(friendId: String): Bond?

  /** Both or none of them. Without a [bond], one that was there is deleted. */
  fun save(friend: Friend, bond: Bond?)

  fun remove(friendId: String)

  fun requests(): List<Incoming>

  fun save(incoming: Incoming)

  fun removeRequest(friendId: String)

  var token: CodeToken?
}

class VaultLockedException : IllegalStateException("The vault is locked")
