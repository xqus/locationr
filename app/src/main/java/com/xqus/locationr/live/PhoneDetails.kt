package com.xqus.locationr.live

import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** What goes along with a position. Null is unknown. */
data class PhoneDetails(
    /** Of the sender when the message was sent. A sender that knows about details always has it. */
    val batteryPercent: Int? = null,
    val power: Power? = null,
    val speedKmh: Double? = null,
    /** Degrees from true north. */
    val course: Int? = null,
    /** Meters above sea level. */
    val height: Int? = null,
    val network: Network? = null,
) {
  /** In the order of the protocol, where 0 is unknown. */
  enum class Power {
    NotCharging,
    Charging,
    Full,
  }

  enum class Network {
    Wifi,
    Mobile,
  }

  internal fun encode(buffer: ByteBuffer) {
    buffer
        .put((batteryPercent?.let { it.coerceIn(0, 100) + 1 } ?: 0).toByte())
        .put((power?.let { it.ordinal + 1 } ?: 0).toByte())
        .putShort((speedKmh?.let { (it * 10).roundToInt().coerceIn(0, MOST_TENTHS) + 1 } ?: 0).toShort())
        .putShort((course?.takeIf { hasCourse(speedKmh) }?.let { it.mod(360) + 1 } ?: 0).toShort())
        .putShort((height?.takeIf { it in HEIGHTS }?.let { it - HEIGHTS.first } ?: 0).toShort())
        .put((network?.let { it.ordinal + 1 } ?: 0).toByte())
  }

  companion object {
    private const val MOST_TENTHS = 65534
    /** The lowest would be sent as 0, which is unknown. */
    private val HEIGHTS = -1000..64535

    /** Slower than this, the course is mostly noise. */
    private fun hasCourse(speedKmh: Double?) = speedKmh != null && speedKmh >= 3.6

    internal fun decode(buffer: ByteBuffer): PhoneDetails {
      fun byte() = buffer.get().toInt() and 0xFF
      fun short() = buffer.short.toInt() and 0xFFFF
      return PhoneDetails(
          batteryPercent = (byte() - 1).takeIf { it in 0..100 },
          power = Power.entries.getOrNull(byte() - 1),
          speedKmh = (short() - 1).takeIf { it >= 0 }?.let { it / 10.0 },
          course = (short() - 1).takeIf { it in 0..359 },
          height = short().takeIf { it > 0 }?.let { it + HEIGHTS.first },
          network = Network.entries.getOrNull(byte() - 1),
      )
    }
  }
}
