package com.xqus.locationr.track

import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Zone
import kotlin.math.cos
import kotlin.math.hypot

/** The zone a place is in. A small one can lie inside a big one, and says more. */
fun List<Zone>.at(latitude: Double, longitude: Double): Zone? =
    filter { it.contains(latitude, longitude) }.minByOrNull { it.radiusMeters }

/**
 * The positions outside every private zone. The track is cut where some were taken out, and where the
 * line between two positions would pass through a zone, so that nothing is drawn or counted there.
 */
fun List<TrackPoint>.withoutPrivate(zones: List<Zone>): List<TrackPoint> {
  val hidden = zones.filter { it.isPrivate }
  if (hidden.isEmpty()) return this
  val kept = ArrayList<TrackPoint>(size)
  var previous: TrackPoint? = null
  for (point in this) {
    if (hidden.any { it.contains(point.latitude, point.longitude) }) {
      previous = null
      continue
    }
    val before = previous
    val isCut = before == null || hidden.any { it.isCrossed(before, point) }
    kept += if (isCut) point.copy(startsNewTrack = true) else point
    previous = point
  }
  return kept
}

/** Whether the straight line between two near positions passes through the zone. */
private fun Zone.isCrossed(a: TrackPoint, b: TrackPoint): Boolean {
  // Between far positions, as on a flight, nobody knows the way.
  if (distanceMeters(a, b) > UNKNOWN_WAY_METERS) return false
  val metersPerDegree = 111_195.0
  fun x(point: TrackPoint) = (point.longitude - longitude) * metersPerDegree * cos(Math.toRadians(latitude))
  fun y(point: TrackPoint) = (point.latitude - latitude) * metersPerDegree
  val dx = x(b) - x(a)
  val dy = y(b) - y(a)
  val length = dx * dx + dy * dy
  val part = if (length == 0.0) 0.0 else (-(x(a) * dx + y(a) * dy) / length).coerceIn(0.0, 1.0)
  return hypot(x(a) + part * dx, y(a) + part * dy) <= radiusMeters
}

private const val UNKNOWN_WAY_METERS = 5_000.0
