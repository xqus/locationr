package com.xqus.locationr.track

import com.xqus.locationr.vault.TrackPoint

/** Bad positions that make a phone at rest seem to dash off and straight back. */
object Strays {
  /** Someone on foot is seen more often than this on the way, both out and back. */
  private const val JUMP_METERS = 150.0

  /** Significant mode records steps from here on, so a single position can be a real trip. */
  private const val FAR_METERS = 500.0

  /** After a longer time away it was a visit. Significant mode looks again after this long. */
  private const val AWAY_MILLIS = 5 * 60_000L

  /** The recorder is only quiet for this long when the phone lies still. */
  private const val QUIET_MILLIS = 2 * 60_000L

  /** How many positions before and after are looked at to tell a place from a turn on the road. */
  private const val AROUND = 3

  /** The positions without the strays. Nothing is removed from what is stored. */
  fun remove(points: List<TrackPoint>): List<TrackPoint> {
    val kept = ArrayList<TrackPoint>(points.size)
    var i = 0
    while (i < points.size) {
      val back = if (i == 0) null else returnFrom(points, i)
      // The position back in the place is a good one, so the way goes on from there.
      if (back != null) i = back
      kept += points[i++]
    }
    return if (kept.size == points.size) points else kept
  }

  /** The index of the position back in the place before [out], if all from [out] until then are strays. */
  private fun returnFrom(points: List<TrackPoint>, out: Int): Int? {
    val place = points[out - 1]
    if (distanceMeters(place, points[out]) < JUMP_METERS) return null
    var i = out
    while (i < points.size && points[i].timeMillis - points[out].timeMillis < AWAY_MILLIS) {
      val point = points[i]
      if (point.startsNewTrack) return null
      val meters = distanceMeters(place, point)
      if (meters <= Stays.STAY_METERS) {
        val isJump = distanceMeters(points[i - 1], point) >= JUMP_METERS
        return i.takeIf { isJump && isPlace(points, out - 1, i) }
      }
      if (meters >= FAR_METERS) return null
      i++
    }
    return null
  }

  /** True if the phone was there for some time, and did not just turn around further on. */
  private fun isPlace(points: List<TrackPoint>, before: Int, after: Int): Boolean {
    fun isQuiet(i: Int) =
        i + 1 < points.size && !points[i + 1].startsNewTrack && points[i + 1].timeMillis - points[i].timeMillis >= QUIET_MILLIS
    if (isQuiet(before) || isQuiet(after)) return true
    val others = (before - AROUND until before) + (after + 1..after + AROUND)
    return others.any { it in points.indices && distanceMeters(points[before], points[it]) <= Stays.STAY_METERS }
  }
}
