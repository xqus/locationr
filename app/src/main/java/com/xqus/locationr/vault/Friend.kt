package com.xqus.locationr.vault

import com.xqus.locationr.live.Protocol
import java.nio.ByteBuffer

/** Someone whose code was scanned. */
data class Friend(
    val name: String,
    /** Where this friend's position is fetched from. */
    val relay: String,
    val publicKey: ByteArray,
) {
  /** Stays the same when the friend is renamed. */
  val id: String = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(publicKey)

  override fun equals(other: Any?) =
      other is Friend && other.id == id && other.name == name && other.relay == relay

  override fun hashCode() = id.hashCode()

  fun encode(): ByteArray {
    val nameBytes = name.toByteArray()
    return ByteBuffer.allocate(1 + Protocol.KEY_BYTES + 4 + nameBytes.size + relay.toByteArray().size)
        .put(VERSION)
        .put(publicKey)
        .putInt(nameBytes.size)
        .put(nameBytes)
        .put(relay.toByteArray())
        .array()
  }

  companion object {
    private const val VERSION: Byte = 1

    fun decode(bytes: ByteArray): Friend {
      val buffer = ByteBuffer.wrap(bytes)
      require(buffer.get() == VERSION) { "Unknown friend format" }
      fun take(size: Int) = ByteArray(size).also(buffer::get)
      val key = take(Protocol.KEY_BYTES)
      val name = String(take(buffer.int))
      return Friend(name, String(take(buffer.remaining())), key)
    }
  }
}
