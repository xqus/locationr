package org.owntracks.android.services

// Added for Locationr, 2026. Not part of OwnTracks, where the user picks Move mode for a drive.

/**
 * Notices when the phone goes fast, so that it can be followed as closely as in Move mode until it has
 * slowed down. Once a minute is a long way in a car. Not thread safe.
 */
internal class Pace(private val distanceMeters: (Fix, Fix) -> Float) {
  private var last: Fix? = null

  /** When a fix last showed that the phone was not slow. */
  private var fastAt = 0L

  var isFast = false
    private set

  fun reset() {
    last = null
    isFast = false
  }

  /** Must get every fix, also those that are not recorded. True if [isFast] has changed. */
  fun follow(fix: Fix, mode: MonitoringMode): Boolean {
    val last = last
    if (last != null && fix.timeMillis <= last.timeMillis) return false
    this.last = fix
    // It is always close enough.
    if (mode == MonitoringMode.Move) return false
    val speed = fix.speedKmh ?: last?.let { speed(it, fix) } ?: 0.0
    if (speed >= (if (isFast) SLOW_KMH else FAST_KMH)) {
      fastAt = fix.timeMillis
      if (isFast) return false
      isFast = true
      return true
    }
    return endIfSlow(fix.timeMillis)
  }

  /** For when no fix has come for a while. True if [isFast] has changed. */
  fun rest(timeMillis: Long): Boolean = endIfSlow(timeMillis)

  private fun endIfSlow(timeMillis: Long): Boolean {
    if (!isFast || timeMillis - fastAt < PATIENCE_MILLIS) return false
    isFast = false
    return true
  }

  /** What is left when both fixes are as wrong as they may be. */
  private fun speed(from: Fix, to: Fix): Double {
    val meters = distanceMeters(from, to).toDouble() - from.accuracyMeters - to.accuracyMeters
    return impliedSpeedKmh(meters.coerceAtLeast(0.0), to.timeMillis - from.timeMillis)
  }

  private companion object {
    /** Faster than most people run or cycle. */
    const val FAST_KMH = 30.0
    const val SLOW_KMH = 15.0

    /** Longer than a red light. */
    const val PATIENCE_MILLIS = 120_000L
  }
}
