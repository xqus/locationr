package com.xqus.locationr.track

import com.xqus.locationr.vault.TrackPoint
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** On foot or by some faster means. The two worlds of the design kit. */
enum class Travel(val id: String) {
  Foot("foot"),
  Vehicle("vehicle"),
}

/** A stretch of one kind of movement. Neighbouring legs share a point, so lines have no gaps. */
data class Leg(val travel: Travel, val points: List<TrackPoint>) {
  val meters: Double
    get() = points.zipWithNext { a, b -> distanceMeters(a, b) }.sum()
}

data class Summary(val legs: List<Leg>, val points: List<TrackPoint>, val drifts: List<Drift> = emptyList()) {
  val footMeters = legs.filter { it.travel == Travel.Foot }.sumOf { it.meters }
  val vehicleMeters = legs.filter { it.travel == Travel.Vehicle }.sumOf { it.meters }

  companion object {
    val Empty = Summary(emptyList(), emptyList())
  }
}

object Tracks {
  /** Above this a person is most likely not walking. */
  private const val FOOT_MAX_KMH = 10.0

  /** Faster than an airliner with a strong tailwind, so one of the two positions is wrong. */
  private const val IMPOSSIBLE_KMH = 1300.0

  /** A step this long is not a bad fix, so its own speed decides. */
  private const val LONG_STEP_METERS = 500.0

  /** Steps on each side that vote on the speed, so one bad fix does not split a walk. */
  private const val WINDOW = 2

  /** Closer than this the phone may just as well lie still. */
  private const val LEAST_METERS = 10.0

  /** A step that took longer was mostly a wait, which says nothing about the steps around it. */
  private const val WAIT_MILLIS = 2 * 60_000L

  fun summarize(points: List<TrackPoint>): Summary = summarizeSettled(Stays.settle(Strays.remove(points)))

  /**
   * The movements and stays since [from]. A stay that began before counts from then on.
   *
   * @param now when the recorder is running, the time until which the last position holds
   */
  fun summarize(all: List<TrackPoint>, from: Long, now: Long?): Summary {
    val points = Strays.remove(all)
    val stays = Stays.find(points, now)
    return summarizeSettled(Stays.settle(points, stays).filter { it.timeMillis >= from })
        .copy(drifts = Drifts.of(points, stays, from))
  }

  /** For positions that have been through [Stays.settle]. */
  fun summarizeSettled(points: List<TrackPoint>): Summary {
    if (points.isEmpty()) return Summary.Empty
    val legs = ArrayList<Leg>()
    var start = 0
    for (i in 1..points.size) {
      if (i == points.size || points[i].startsNewTrack || kmh(points[i - 1], points[i]) > IMPOSSIBLE_KMH) {
        legs += legs(points.subList(start, i))
        start = i
      }
    }
    return Summary(legs, points)
  }

  /**
   * The way from the end of the route to where the phone is now, until the next position is recorded.
   * It is only for drawing. Null if there is none to draw.
   */
  fun toHere(summary: Summary, latitude: Double, longitude: Double, timeMillis: Long): Leg? {
    val last = summary.points.lastOrNull() ?: return null
    val here = last.copy(latitude = latitude, longitude = longitude, timeMillis = timeMillis, startsNewTrack = false)
    // The route would not go on there either.
    if (timeMillis < last.timeMillis || distanceMeters(last, here) < LEAST_METERS || kmh(last, here) > IMPOSSIBLE_KMH) return null
    val before = summary.legs.lastOrNull().takeIf { timeMillis - last.timeMillis <= WAIT_MILLIS }
    val travel = before?.travel ?: if (kmh(last, here) > FOOT_MAX_KMH) Travel.Vehicle else Travel.Foot
    return Leg(travel, listOf(last, here))
  }

  private fun legs(track: List<TrackPoint>): List<Leg> {
    if (track.size < 2) return emptyList()
    val speeds = track.zipWithNext(::kmh)
    val kinds = speeds.indices.map { i ->
      val window =
          ((i - WINDOW).coerceAtLeast(0)..min(i + WINDOW, speeds.lastIndex))
              .filter { it == i || track[it + 1].timeMillis - track[it].timeMillis <= WAIT_MILLIS }
              .map { speeds[it] }
              .sorted()
      val isLong = distanceMeters(track[i], track[i + 1]) > LONG_STEP_METERS
      val speed = if (isLong) speeds[i] else window[window.size / 2]
      if (speed > FOOT_MAX_KMH) Travel.Vehicle else Travel.Foot
    }
    val legs = ArrayList<Leg>()
    var start = 0
    for (i in 1..kinds.size) {
      if (i == kinds.size || kinds[i] != kinds[start]) {
        legs += Leg(kinds[start], track.subList(start, i + 1).toList())
        start = i
      }
    }
    // Nothing is left of the movements during a stay.
    return legs.filter { it.meters > 0 }
  }

  fun toGeoJson(legs: List<Leg>): String = buildString {
    append("""{"type":"FeatureCollection","features":[""")
    legs.forEachIndexed { index, leg ->
      if (index > 0) append(',')
      append("""{"type":"Feature","properties":{"travel":"${leg.travel.id}"},""")
      append(""""geometry":{"type":"LineString","coordinates":[""")
      leg.points.joinTo(this, ",") { "[${it.longitude},${it.latitude}]" }
      append("]}}")
    }
    append("]}")
  }

  /** "850 m", "12.4 km", "2 469 km". */
  fun formatDistance(meters: Double): String =
      when {
        meters < 1_000 -> "${meters.toInt()} m"
        meters < 100_000 -> String.format(Locale.ROOT, "%.1f km", meters / 1000)
        else ->
            String.format(Locale.ROOT, "%,d km", (meters / 1000).toLong()).replace(',', '\u00a0')
      }
}

/**
 * Calls [use] with the positions before [until] and the time until which the last of them holds, if it does.
 * The recorder is quiet while the phone lies still, so after the last position of a day the phone was often just there.
 *
 * @param now when the recorder is running, the time now
 */
fun <T> List<TrackPoint>.cutAt(until: Long, now: Long?, use: (List<TrackPoint>, Long?) -> T): T {
  val size = binarySearch { if (it.timeMillis < until) -1 else 1 }.let { -it - 1 }
  val next = getOrNull(size)
  return when {
    next == null -> use(this, now?.coerceAtMost(until))
    // The recorder was off in between.
    next.startsNewTrack -> use(subList(0, size), null)
    else -> use(subList(0, size), until)
  }
}

internal fun kmh(a: TrackPoint, b: TrackPoint): Double {
  val hours = (b.timeMillis - a.timeMillis).coerceAtLeast(1) / 3_600_000.0
  return distanceMeters(a, b) / 1000 / hours
}

fun distanceMeters(a: TrackPoint, b: TrackPoint): Double =
    distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)

fun distanceMeters(latitudeA: Double, longitudeA: Double, latitudeB: Double, longitudeB: Double): Double {
  val lat1 = Math.toRadians(latitudeA)
  val lat2 = Math.toRadians(latitudeB)
  val dLat = lat2 - lat1
  val dLon = Math.toRadians(longitudeB - longitudeA)
  val h = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
  return 2 * 6_371_000.0 * asin(sqrt(h.coerceIn(0.0, 1.0)))
}
