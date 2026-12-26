package com.xqus.locationr.vault

import com.xqus.locationr.track.distanceMeters
import java.nio.ByteBuffer
import java.util.UUID

/** A round area that the user gave a name. */
data class Zone(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Int,
    /** Nothing recorded inside may end up on a share card. */
    val isPrivate: Boolean,
    val id: String = UUID.randomUUID().toString(),
) {
  fun contains(latitude: Double, longitude: Double): Boolean =
      distanceMeters(this.latitude, this.longitude, latitude, longitude) <= radiusMeters

  fun encode(): ByteArray {
    val nameBytes = name.toByteArray()
    return ByteBuffer.allocate(1 + 2 * Double.SIZE_BYTES + Int.SIZE_BYTES + 1 + nameBytes.size)
        .put(VERSION)
        .putDouble(latitude)
        .putDouble(longitude)
        .putInt(radiusMeters)
        .put(if (isPrivate) 1 else 0)
        .put(nameBytes)
        .array()
  }

  companion object {
    private const val VERSION: Byte = 1
    const val MAX_NAME = 40

    fun decode(id: String, bytes: ByteArray): Zone {
      val buffer = ByteBuffer.wrap(bytes)
      require(buffer.get() == VERSION) { "Unknown zone format" }
      val latitude = buffer.double
      val longitude = buffer.double
      val radius = buffer.int
      val isPrivate = buffer.get() != 0.toByte()
      return Zone(String(ByteArray(buffer.remaining()).also(buffer::get)), latitude, longitude, radius, isPrivate, id)
    }
  }
}
