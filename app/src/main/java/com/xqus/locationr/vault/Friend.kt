package com.xqus.locationr.vault

import com.xqus.locationr.live.Protocol
import com.xqus.locationr.live.toBase64Url
import java.nio.ByteBuffer

/** Someone this phone shares with, has asked, or was friends with. */
data class Friend(
    val name: String,
    /** Where this friend's position is fetched from. */
    val relay: String,
    val publicKey: ByteArray,
    val stage: Stage = Stage.Friend,
    /** When [stage] began. 0 for friends from before that was kept. */
    val since: Long = 0,
    /** When the user compared fingerprints, or 0. */
    val verifiedAt: Long = 0,
) {
  enum class Stage {
    /** Added before friends had to approve. The phones move to version 2 of the protocol by themselves. */
    Old,
    /** The user has asked, and there is no answer yet. */
    Asked,
    Friend,
    /** Only a note to the user that the friend said no. The keys are gone. */
    NotApproved,
    /** Only a note to the user that it has ended. The keys are gone. */
    Ended,
  }

  /** Stays the same when the friend is renamed. */
  val id: String = publicKey.toBase64Url()

  val isFriend
    get() = stage == Stage.Old || stage == Stage.Friend

  val isNote
    get() = stage == Stage.NotApproved || stage == Stage.Ended

  val isVerified
    get() = verifiedAt > 0

  override fun equals(other: Any?) =
      other is Friend &&
          other.id == id &&
          other.name == name &&
          other.relay == relay &&
          other.stage == stage &&
          other.since == since &&
          other.verifiedAt == verifiedAt

  override fun hashCode() = id.hashCode()

  fun encode(): ByteArray {
    val nameBytes = name.toByteArray()
    val relayBytes = relay.toByteArray()
    return ByteBuffer.allocate(1 + Protocol.KEY_BYTES + 1 + 8 + 8 + 4 + nameBytes.size + relayBytes.size)
        .put(VERSION)
        .put(publicKey)
        .put(stage.ordinal.toByte())
        .putLong(since)
        .putLong(verifiedAt)
        .putInt(nameBytes.size)
        .put(nameBytes)
        .put(relayBytes)
        .array()
  }

  companion object {
    private const val VERSION: Byte = 2

    fun decode(bytes: ByteArray): Friend {
      val buffer = ByteBuffer.wrap(bytes)
      val version = buffer.get()
      require(version in 1..VERSION) { "Unknown friend format" }
      fun take(size: Int) = ByteArray(size).also(buffer::get)
      val key = take(Protocol.KEY_BYTES)
      val isOld = version < 2
      val stage = if (isOld) Stage.Old else Stage.entries[buffer.get().toInt()]
      val since = if (isOld) 0 else buffer.long
      val verifiedAt = if (isOld) 0 else buffer.long
      val name = String(take(buffer.int))
      return Friend(name, String(take(buffer.remaining())), key, stage, since, verifiedAt)
    }
  }
}
