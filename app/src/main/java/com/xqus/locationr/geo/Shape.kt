package com.xqus.locationr.geo

import kotlin.math.cos
import kotlin.math.sqrt

/**
 * An outline with holes. Coordinates are in 1e-4 degrees, and in a ring longitude and latitude
 * take turns. The rings are read when they are first needed, because most never are.
 */
class Shape(val west: Int, val south: Int, val east: Int, val north: Int, readRings: () -> List<IntArray>) {
  val rings: List<IntArray> by lazy(readRings)

  val isEmpty: Boolean
    get() = west > east

  fun contains(latitude: Double, longitude: Double): Boolean {
    val x = longitude * SCALE
    val y = latitude * SCALE
    if (x < west || x > east || y < south || y > north) return false
    var inside = false
    for (ring in rings) {
      var previous = ring.size - 2
      for (i in ring.indices step 2) {
        val yi = ring[i + 1]
        val yj = ring[previous + 1]
        if ((yi > y) != (yj > y)) {
          val crossing = ring[i] + (y - yi) / (yj - yi) * (ring[previous] - ring[i])
          if (x < crossing) inside = !inside
        }
        previous = i
      }
    }
    return inside
  }

  /** Meters to the nearest edge. Good enough for short distances, which is all it is used for. */
  fun metersToEdge(latitude: Double, longitude: Double): Double {
    val x = longitude * SCALE
    val y = latitude * SCALE
    val squeeze = cos(Math.toRadians(latitude))
    var best = Double.MAX_VALUE
    for (ring in rings) {
      var previous = ring.size - 2
      for (i in ring.indices step 2) {
        val ax = (ring[previous] - x) * squeeze
        val ay = ring[previous + 1] - y
        val bx = (ring[i] - x) * squeeze
        val by = ring[i + 1] - y
        val dx = bx - ax
        val dy = by - ay
        val length = dx * dx + dy * dy
        val t = if (length == 0.0) 0.0 else (-(ax * dx + ay * dy) / length).coerceIn(0.0, 1.0)
        val px = ax + t * dx
        val py = ay + t * dy
        best = minOf(best, px * px + py * py)
        previous = i
      }
    }
    return sqrt(best) / SCALE * 111_195
  }

  companion object {
    const val SCALE = 10_000.0

    val Empty = Shape(0, 0, -1, -1) { emptyList() }
  }
}
