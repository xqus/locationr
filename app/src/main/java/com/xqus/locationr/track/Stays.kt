package com.xqus.locationr.track

import com.xqus.locationr.vault.TrackPoint

/** Time spent in one place. */
data class Stay(
    val latitude: Double,
    val longitude: Double,
    val start: Long,
    val end: Long,
    /** The user is still there, as far as the recorder knows. */
    val isOngoing: Boolean = false,
) {
  val millis: Long
    get() = end - start
}

object Stays {
  internal const val STAY_METERS = 120.0
  internal const val STAY_MILLIS = 10 * 60_000L

  /** Between positions further apart than this the way is unknown. */
  internal const val GAP_METERS = 5_000.0

  /** A short way off a stay that is no longer than this is a bad fix and not a trip. */
  private const val STRAY_METERS = 250.0

  /** @property indices the positions that were recorded during the stay */
  internal class Found(val stay: Stay, val indices: IntRange)

  /** @param now when the recorder is running, the time until which the last position holds */
  internal fun find(points: List<TrackPoint>, now: Long?): List<Found> {
    val stays = ArrayList<Found>()
    var i = 0
    while (i < points.size) {
      val first = points[i]
      var j = i + 1
      while (j < points.size && !points[j].startsNewTrack && distanceMeters(first, points[j]) <= STAY_METERS) j++
      val next = points.getOrNull(j)
      val end =
          when {
            next == null -> now ?: points[j - 1].timeMillis
            // The recorder is quiet while the phone lies still, so the next position ends the stay,
            // unless the phone was off or paused in between.
            next.startsNewTrack || distanceMeters(points[j - 1], next) > GAP_METERS -> points[j - 1].timeMillis
            else -> next.timeMillis
          }
      if (end - first.timeMillis < STAY_MILLIS) {
        i++
        continue
      }
      val cluster = points.subList(i, j)
      val stay =
          Stay(
              cluster.map { it.latitude }.average(),
              cluster.map { it.longitude }.average(),
              first.timeMillis,
              end,
              isOngoing = next == null && now != null,
          )
      val last = stays.lastOrNull()
      // One stray position should not split a stay in two.
      if (
          last != null &&
              !first.startsNewTrack &&
              stay.start - last.stay.end < STAY_MILLIS &&
              distanceMeters(last.stay.latitude, last.stay.longitude, stay.latitude, stay.longitude) < STAY_METERS
      ) {
        stays[stays.size - 1] =
            Found(last.stay.copy(end = stay.end, isOngoing = stay.isOngoing), last.indices.first until j)
      } else {
        stays += Found(stay, i until j)
      }
      i = j
    }
    return stays
  }

  /**
   * The same positions, but those recorded during a stay are all in its middle. A phone that lies
   * still reports places all around it, which is neither a walk nor a visit to the next street.
   */
  fun settle(points: List<TrackPoint>): List<TrackPoint> = settle(points, find(points, now = null))

  internal fun settle(points: List<TrackPoint>, stays: List<Found>): List<TrackPoint> {
    if (stays.isEmpty()) return points
    val settled = points.toMutableList()
    for (found in stays) {
      for (i in found.indices) {
        val point = points[i]
        // A quick errand between two stays in the same place did happen.
        if (distanceMeters(found.stay.latitude, found.stay.longitude, point.latitude, point.longitude) <= STRAY_METERS) {
          settled[i] = point.copy(latitude = found.stay.latitude, longitude = found.stay.longitude)
        }
      }
    }
    return settled
  }
}
