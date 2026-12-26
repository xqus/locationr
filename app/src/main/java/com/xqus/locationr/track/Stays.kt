package com.xqus.locationr.track

import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Zone
import kotlin.math.cos
import kotlin.math.hypot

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

  /** Better than this is not worth more, and phones claim it too easily. */
  private const val BEST_ACCURACY = 10f

  /** For positions without an accuracy. */
  private const val UNKNOWN_ACCURACY = 50f

  /**
   * @property indices the positions that were recorded during the stay
   * @property parts the same, split where a stray position lay in between
   */
  internal class Found(val stay: Stay, val indices: IntRange, val parts: List<IntRange>)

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
      val place = place(points.subList(i, j), end)
      val stay =
          Stay(place.first, place.second, first.timeMillis, end, isOngoing = next == null && now != null)
      val last = stays.lastOrNull()
      // One stray position should not split a stay in two.
      if (
          last != null &&
              !first.startsNewTrack &&
              stay.start - last.stay.end < STAY_MILLIS &&
              distanceMeters(last.stay.latitude, last.stay.longitude, stay.latitude, stay.longitude) < STAY_METERS
      ) {
        val indices = last.indices.first until j
        val (latitude, longitude) = place(points.subList(indices.first, j), end)
        stays[stays.size - 1] =
            Found(stay.copy(latitude = latitude, longitude = longitude, start = last.stay.start), indices, last.parts + listOf(i until j))
      } else {
        stays += Found(stay, i until j, listOf(i until j))
      }
      i = j
    }
    return stays
  }

  /**
   * Where the phone lay. Each position counts for as long as it was the last one, because the recorder
   * is quiet while nothing moves, and more the more accurate it is. The way in and out hardly counts
   * then. It is the point with the least distance to all of them (the geometric median, by Weiszfeld's
   * method), which a few positions far off can't pull along the way they pull an average.
   */
  private fun place(points: List<TrackPoint>, end: Long): Pair<Double, Double> {
    if (points.size == 1) return points[0].latitude to points[0].longitude
    val origin = points[0]
    val metersNorth = 111_195.0
    val metersEast = metersNorth * cos(Math.toRadians(origin.latitude))
    val x = DoubleArray(points.size) { (points[it].longitude - origin.longitude) * metersEast }
    val y = DoubleArray(points.size) { (points[it].latitude - origin.latitude) * metersNorth }
    val weights =
        DoubleArray(points.size) {
          val held = (points.getOrNull(it + 1)?.timeMillis ?: end) - points[it].timeMillis
          val accuracy = points[it].accuracyMeters.takeIf { meters -> meters > 0 } ?: UNKNOWN_ACCURACY
          held.coerceAtLeast(1) / accuracy.coerceAtLeast(BEST_ACCURACY).toDouble().let { meters -> meters * meters }
        }
    val total = weights.sum()
    var middleX = x.indices.sumOf { x[it] * weights[it] } / total
    var middleY = y.indices.sumOf { y[it] * weights[it] } / total
    for (round in 1..50) {
      var sum = 0.0
      var sumX = 0.0
      var sumY = 0.0
      for (i in x.indices) {
        // At least a meter, so that a position right in the middle does not divide by zero.
        val pull = weights[i] / hypot(x[i] - middleX, y[i] - middleY).coerceAtLeast(1.0)
        sum += pull
        sumX += pull * x[i]
        sumY += pull * y[i]
      }
      val moved = hypot(sumX / sum - middleX, sumY / sum - middleY)
      middleX = sumX / sum
      middleY = sumY / sum
      if (moved < 0.1) break
    }
    return origin.latitude + middleY / metersNorth to origin.longitude + middleX / metersEast
  }

  /**
   * [zones] that were made from a stay or a guess where versions before 0.10.0 put it, moved to where
   * they put it now. A zone that the user placed by hand is not in one of those places and stays.
   */
  fun moveZones(zones: List<Zone>, points: List<TrackPoint>, insights: Insights): List<Zone> {
    if (zones.isEmpty()) return emptyList()
    val found = find(points, now = null)
    return zones.mapNotNull { zone ->
      val stay =
          found
              .firstOrNull { stay ->
                stay.parts.any { part ->
                  // How they did it: the plain average, up to the first stray position.
                  val cluster = points.subList(part.first, part.last + 1)
                  distanceMeters(
                      zone.latitude,
                      zone.longitude,
                      cluster.map { it.latitude }.average(),
                      cluster.map { it.longitude }.average(),
                  ) < SAME_METERS
                }
              }
              ?.stay ?: return@mapNotNull null
      val spot = listOfNotNull(insights.home, insights.work).firstOrNull { spot -> spot.stays.any { it.start == stay.start } }
      val moved = zone.copy(latitude = spot?.latitude ?: stay.latitude, longitude = spot?.longitude ?: stay.longitude)
      moved.takeIf { distanceMeters(it.latitude, it.longitude, zone.latitude, zone.longitude) > SAME_METERS }
    }
  }

  private const val SAME_METERS = 2.0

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
