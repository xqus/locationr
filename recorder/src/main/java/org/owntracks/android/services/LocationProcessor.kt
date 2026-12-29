package org.owntracks.android.services

// Derived from OwnTracks' LocationProcessor. Modified for Locationr, 2026: only the filters are
// kept. An accepted fix goes to a local sink instead of a message queue.

/** The parts of a fix the filters look at. */
data class Fix(
    val timeMillis: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val provider: String?,
    /** Null if the phone did not measure it. */
    val speedKmh: Double? = null,
)

internal fun impliedSpeedKmh(distanceMeters: Double, timeDeltaMillis: Long): Double =
    (distanceMeters / (timeDeltaMillis / 1000.0)) * 3.6

internal fun isImplausibleSpeed(
    distanceMeters: Double,
    timeDeltaMillis: Long,
    maxSpeedKmh: Int,
): Boolean {
  if (maxSpeedKmh <= 0 || timeDeltaMillis <= 0) {
    return false
  }
  return impliedSpeedKmh(distanceMeters, timeDeltaMillis) > maxSpeedKmh
}

enum class Verdict {
  Drop,
  Record,
  /** Record, but do not draw a line from the previous position. */
  RecordAsNewTrack,
}

/** Decides which fixes are worth keeping. Not thread safe. */
class LocationProcessor(private val distanceMeters: (Fix, Fix) -> Float) {
  private var last: Fix? = null

  /** A fix that was too far from [last] to be true, unless [last] was the wrong one. */
  private var suspect: Fix? = null

  /** @param displacementMeters how far from the last recorded position it must be */
  fun process(
      fix: Fix,
      mode: MonitoringMode,
      startsNewTrack: Boolean,
      displacementMeters: Float = mode.displacementMeters,
  ): Verdict {
    if (startsNewTrack) {
      last = null
      suspect = null
    }
    val verdict = judge(fix, mode, displacementMeters)
    if (verdict != Verdict.Drop) {
      last = fix
      suspect = null
    }
    return if (verdict == Verdict.Record && startsNewTrack) Verdict.RecordAsNewTrack else verdict
  }

  /** True if [process] would record the fix. */
  fun wouldRecord(fix: Fix, mode: MonitoringMode, displacementMeters: Float): Boolean =
      judge(fix, mode, displacementMeters) != Verdict.Drop

  private fun judge(fix: Fix, mode: MonitoringMode, displacementMeters: Float): Verdict {
    if (fix.accuracyMeters > IGNORE_INACCURATE_METERS) return Verdict.Drop
    val last = last ?: return Verdict.Record
    val delta = fix.timeMillis - last.timeMillis
    if (delta <= 0) return Verdict.Drop

    // If this location has come from the network *and* the most recent location was both recent and
    // high-accuracy, then it's probably not usefully accurate. Drop it.
    if (
        fix.provider == "network" &&
            last.provider in highAccuracyProviders &&
            delta < DISCARD_NETWORK_LOCATION_THRESHOLD_MILLIS
    ) {
      return Verdict.Drop
    }

    val distance = distanceMeters(last, fix)
    if (isImplausibleSpeed(distance.toDouble(), delta, MAX_IMPLAUSIBLE_SPEED_KMH)) {
      // One such fix is an error. Two that agree mean that the last recorded one was the error,
      // such as an old position the phone reported before it found satellites.
      val agrees = suspect?.let { isPlausible(it, fix) } ?: false
      suspect = fix
      return if (agrees) Verdict.RecordAsNewTrack else Verdict.Drop
    }

    // Movement smaller than the uncertainty of the fix is most likely a phone lying still.
    val noise =
        when (mode) {
          MonitoringMode.Move -> fix.accuracyMeters / 2
          else -> fix.accuracyMeters
        }
    return if (distance >= maxOf(noise, displacementMeters)) Verdict.Record else Verdict.Drop
  }

  private fun isPlausible(from: Fix, to: Fix): Boolean {
    val delta = to.timeMillis - from.timeMillis
    return delta > 0 &&
        !isImplausibleSpeed(distanceMeters(from, to).toDouble(), delta, MAX_IMPLAUSIBLE_SPEED_KMH)
  }

  private companion object {
    const val IGNORE_INACCURATE_METERS = 100f
    const val DISCARD_NETWORK_LOCATION_THRESHOLD_MILLIS = 120_000L

    /** Faster than an airliner with a strong tailwind. */
    const val MAX_IMPLAUSIBLE_SPEED_KMH = 1300

    val highAccuracyProviders = setOf("gps", "fused")
  }
}
