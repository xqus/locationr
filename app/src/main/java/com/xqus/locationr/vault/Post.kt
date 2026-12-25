package com.xqus.locationr.vault

import java.nio.ByteBuffer

/** A Stolpejakten post that was scanned. */
data class Post(
    /** The three letters in the QR code, such as ÆIN. */
    val code: String,
    /** The number printed on the post, if the user typed it. */
    val number: Int?,
    val timeMillis: Long,
    /** NaN when the phone did not know where it was. */
    val latitude: Double,
    val longitude: Double,
) {
  /** As printed on the post: "14 - ÆIN". */
  val label: String
    get() = if (number == null) code else "$number - $code"

  val hasPosition: Boolean
    get() = !latitude.isNaN()

  fun encode(): ByteArray {
    val text = code.toByteArray()
    return ByteBuffer.allocate(1 + 4 + 8 + 8 + 8 + text.size)
        .put(VERSION)
        .putInt(number ?: -1)
        .putLong(timeMillis)
        .putDouble(latitude)
        .putDouble(longitude)
        .put(text)
        .array()
  }

  companion object {
    private const val VERSION: Byte = 1
    private val CODE = Regex("[A-ZÆØÅ]{3}")

    /** The code on a post, or null if the text is something else. */
    fun codeIn(text: String): String? = text.trim().uppercase().takeIf(CODE::matches)

    fun decode(bytes: ByteArray): Post {
      val buffer = ByteBuffer.wrap(bytes)
      require(buffer.get() == VERSION) { "Unknown post format" }
      val number = buffer.int.takeIf { it >= 0 }
      val time = buffer.long
      val latitude = buffer.double
      val longitude = buffer.double
      val text = ByteArray(buffer.remaining()).also(buffer::get)
      return Post(String(text), number, time, latitude, longitude)
    }
  }
}
