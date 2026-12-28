package com.xqus.locationr.track

import com.xqus.locationr.vault.TrackPoint
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A place that was stayed at, with the ground that the positions drifted over while the phone lay still.
 *
 * @property spots the ground in small squares, each with a share of the heat
 */
data class Drift(val latitude: Double, val longitude: Double, val millis: Long, val spots: List<HeatSpot>)

/**
 * @property weight what the spot adds to the heat around it. All spots of a stay together reach 1 where
 *   it is hottest.
 * @property heat how hot it is here, from 0 to 1
 */
data class HeatSpot(val latitude: Double, val longitude: Double, val weight: Double, val heat: Double)

object Drifts {
  /** Around each spot, where its heat has faded to almost nothing. */
  const val SPOT_METERS = 60.0

  /** The same on the screen for a map seen from afar, where a stay would be too small to see. */
  const val LEAST_SPOT_DP = 10.0

  /** Less heat than this can't be seen. */
  const val LEAST_HEAT = 0.04

  /** The share of the heat that is for the time. The rest is for how many positions there are. */
  private const val TIME_SHARE = 0.6

  /** Stays closer together than this are in the same place. */
  private const val SAME_PLACE_METERS = 120.0

  /** Further from the middle than this it is a bad fix. */
  private const val DRIFT_METERS = 150.0

  /** Positions this close together are one spot. */
  private const val SQUARE_METERS = 10.0
  private const val METERS_PER_DEGREE = 111_195.0

  /** One for each place, the longest first, with the time since [from]. */
  internal fun of(points: List<TrackPoint>, stays: List<Stays.Found>, from: Long): List<Drift> {
    val places = ArrayList<ArrayList<Stays.Found>>()
    fun millis(found: Stays.Found) = found.stay.end - max(found.stay.start, from)
    // A short stop next door must not decide where a long stay is drawn.
    for (found in stays.filter { millis(it) > 0 }.sortedByDescending(::millis)) {
      val place =
          places.firstOrNull { (longest) ->
            distanceMeters(longest.stay.latitude, longest.stay.longitude, found.stay.latitude, found.stay.longitude) <
                SAME_PLACE_METERS
          }
      if (place == null) places += arrayListOf(found) else place += found
    }
    return places
        .map { place ->
          val middle = place[0].stay
          Drift(middle.latitude, middle.longitude, place.sumOf(::millis), spots(points, place, from))
        }
        .sortedByDescending { it.millis }
  }

  /**
   * Where the time went, and where the positions lay. Time alone would hide most of the drift, because
   * the recorder is quiet while nothing moves and one position can hold for a whole night. A stray
   * position among many hardly counts, so it fades out.
   */
  private fun spots(points: List<TrackPoint>, place: List<Stays.Found>, from: Long): List<HeatSpot> {
    class Square(val x: Double, val y: Double, var millis: Double = 0.0, var count: Double = 0.0)
    val middle = place[0].stay
    val metersEast = METERS_PER_DEGREE * cos(Math.toRadians(middle.latitude))
    val squares = HashMap<Pair<Int, Int>, Square>()
    for (found in place) {
      for (i in found.indices) {
        val end = if (i == found.indices.last) found.stay.end else points[i + 1].timeMillis
        val held = end - max(points[i].timeMillis, from)
        if (held < 0 || end <= from) continue
        val x = (points[i].longitude - middle.longitude) * metersEast
        val y = (points[i].latitude - middle.latitude) * METERS_PER_DEGREE
        if (hypot(x, y) > DRIFT_METERS) continue
        val column = (x / SQUARE_METERS).roundToInt()
        val row = (y / SQUARE_METERS).roundToInt()
        val square = squares.getOrPut(column to row) { Square(column * SQUARE_METERS, row * SQUARE_METERS) }
        square.millis += held.toDouble()
        square.count++
      }
    }
    // The middle lies between the positions, so it is possible that none is near it.
    if (squares.isEmpty()) squares[0 to 0] = Square(0.0, 0.0, 1.0, 1.0)
    val all = squares.values.toList()
    fun heat(at: Square, weight: (Square) -> Double) = all.sumOf { weight(it) * fade(hypot(it.x - at.x, it.y - at.y)) }
    val mostMillis = all.maxOf { heat(it, Square::millis) }.coerceAtLeast(1.0)
    val mostCount = all.maxOf { heat(it, Square::count) }
    fun mixed(square: Square) =
        TIME_SHARE * square.millis / mostMillis + (1 - TIME_SHARE) * square.count / mostCount
    val most = all.maxOf { heat(it, ::mixed) }
    return all.map {
      HeatSpot(
          middle.latitude + it.y / METERS_PER_DEGREE,
          middle.longitude + it.x / metersEast,
          mixed(it) / most,
          heat(it, ::mixed) / most,
      )
    }
  }

  /** The heat of a spot some way off, as the map draws it. */
  private fun fade(meters: Double) = exp(-4.5 * (meters / SPOT_METERS).pow(2))

  /**
   * True if the place lies on the visible ground of a stay.
   *
   * @param metersPerDp at the equator
   */
  fun cover(drifts: List<Drift>, latitude: Double, longitude: Double, metersPerDp: Double): Boolean =
      drifts.any { drift ->
        val least = LEAST_SPOT_DP * EDGE * metersPerDp * cos(Math.toRadians(drift.latitude))
        drift.spots.any {
          it.heat > LEAST_HEAT &&
              distanceMeters(latitude, longitude, it.latitude, it.longitude) <
                  max(least, SPOT_METERS * sqrt(ln(it.heat / LEAST_HEAT) / 4.5))
        }
      }

  /** The part of a spot that can be seen where it is hottest. */
  private const val EDGE = 0.85
}
