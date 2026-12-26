package com.xqus.locationr.track

import com.xqus.locationr.vault.TrackPoint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A place that was stayed at, drawn as a circle that grows with the time. */
data class Bubble(val latitude: Double, val longitude: Double, val millis: Long) {
  /** On the screen, seen from close by. */
  val radiusDp: Double
    get() = (1 + 2.9 * sqrt(millis / 60_000.0)).coerceIn(MIN_DP, MAX_DP)

  companion object {
    const val MIN_DP = 11.0
    const val MAX_DP = 44.0
  }
}

object Bubbles {
  /** Stays closer together than this are in the same place. */
  private const val SAME_PLACE_METERS = 120.0
  private const val METERS_PER_DEGREE = 111_195.0

  /** One bubble for each place, the longest first, with the time since [from]. */
  fun of(stays: List<Stay>, from: Long): List<Bubble> {
    val places = ArrayList<Bubble>()
    // A short stop next door must not decide where a long stay is drawn.
    for (stay in stays.sortedByDescending { it.end - max(it.start, from) }) {
      val millis = stay.end - max(stay.start, from)
      if (millis <= 0) break
      val index =
          places.indexOfFirst {
            distanceMeters(it.latitude, it.longitude, stay.latitude, stay.longitude) < SAME_PLACE_METERS
          }
      if (index < 0) places += Bubble(stay.latitude, stay.longitude, millis)
      else places[index] = places[index].copy(millis = places[index].millis + millis)
    }
    return places.sortedByDescending { it.millis }
  }

  /**
   * What is left of the lines when they stop at the edges of the bubbles.
   *
   * @param metersPerDp at the equator
   */
  fun cut(legs: List<Leg>, bubbles: List<Bubble>, metersPerDp: Double): List<Leg> {
    if (bubbles.isEmpty()) return legs
    val discs =
        bubbles
            .map { Disc(it.latitude, it.longitude, it.radiusDp * metersPerDp * cos(Math.toRadians(it.latitude))) }
            .sortedBy { it.latitude }
    val reach = discs.maxOf { it.meters } / METERS_PER_DEGREE
    return legs.flatMap { leg -> cut(leg, discs, reach) }
  }

  private class Disc(val latitude: Double, val longitude: Double, val meters: Double)

  private fun cut(leg: Leg, discs: List<Disc>, reach: Double): List<Leg> {
    val parts = ArrayList<Leg>()
    var part = ArrayList<TrackPoint>()
    fun close() {
      if (part.size > 1) parts += Leg(leg.travel, part)
      part = ArrayList()
    }
    leg.points.zipWithNext { a, b ->
      var from = 0.0
      for (hidden in hidden(a, b, discs, reach)) {
        if (hidden.start > from) {
          if (part.isEmpty()) part += between(a, b, from)
          part += between(a, b, hidden.start)
        }
        if (hidden.endInclusive > from) {
          close()
          from = hidden.endInclusive
        }
      }
      if (from < 1) {
        if (part.isEmpty()) part += between(a, b, from)
        part += b
      }
    }
    close()
    return parts
  }

  /** The parts of the line from [a] to [b] that lie in a disc, from 0 to 1, by where they start. */
  private fun hidden(
      a: TrackPoint,
      b: TrackPoint,
      discs: List<Disc>,
      reach: Double,
  ): List<ClosedFloatingPointRange<Double>> {
    val north = max(a.latitude, b.latitude) + reach
    var i = discs.binarySearchBy(min(a.latitude, b.latitude) - reach) { it.latitude }
    if (i < 0) i = -i - 1
    val found = ArrayList<ClosedFloatingPointRange<Double>>()
    while (i < discs.size && discs[i].latitude <= north) {
      discs[i++].on(a, b)?.let { found += it }
    }
    if (found.size > 1) found.sortBy { it.start }
    return found
  }

  private fun Disc.on(a: TrackPoint, b: TrackPoint): ClosedFloatingPointRange<Double>? {
    // Lines across the date line are left as they are.
    if (abs(a.longitude - b.longitude) > 180) return null
    val perDegreeEast = METERS_PER_DEGREE * cos(Math.toRadians(latitude))
    val ax = (a.longitude - longitude) * perDegreeEast
    val ay = (a.latitude - latitude) * METERS_PER_DEGREE
    val dx = (b.longitude - a.longitude) * perDegreeEast
    val dy = (b.latitude - a.latitude) * METERS_PER_DEGREE
    val square = dx * dx + dy * dy
    val distance = ax * ax + ay * ay - meters * meters
    if (square == 0.0) return if (distance < 0) 0.0..1.0 else null
    val half = (ax * dx + ay * dy) / square
    val root = half * half - distance / square
    if (root <= 0) return null
    val start = max(0.0, -half - sqrt(root))
    val end = min(1.0, -half + sqrt(root))
    return if (start < end) start..end else null
  }

  private fun between(a: TrackPoint, b: TrackPoint, part: Double) =
      when (part) {
        0.0 -> a
        1.0 -> b
        else ->
            a.copy(
                latitude = a.latitude + (b.latitude - a.latitude) * part,
                longitude = a.longitude + (b.longitude - a.longitude) * part,
            )
      }
}
