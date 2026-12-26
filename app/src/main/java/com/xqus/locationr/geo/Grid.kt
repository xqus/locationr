package com.xqus.locationr.geo

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min

/**
 * Squares of about 324 by 324 m that cover the world, 0.105 km² each. "How much of a city" and
 * the hotspots both count these. Keep in step with tools/build_geo.py.
 */
object Grid : Squares(324.0 / 111_195.0)

/** Squares that cover the world, with sides of [side] degrees of latitude. */
open class Squares(private val side: Double) {
  fun cell(latitude: Double, longitude: Double): Long {
    val row = floor(latitude / side).toInt()
    val column = floor(longitude / width(row)).toInt()
    return row.toLong() shl 32 or (column.toLong() and 0xFFFFFFFFL)
  }

  /** Squares of the same kind whose sides are [times] as long. */
  fun larger(times: Int) = Squares(side * times)

  /** The square of a position and those next to it. */
  fun around(latitude: Double, longitude: Double): Set<Long> {
    val width = width(floor(latitude / side).toInt())
    return (-1..1).flatMap { y -> (-1..1).map { x -> cell(latitude + y * side, longitude + x * width) } }.toSet()
  }

  fun south(cell: Long): Double = row(cell) * side

  fun north(cell: Long): Double = (row(cell) + 1) * side

  fun west(cell: Long): Double = column(cell) * width(row(cell))

  fun east(cell: Long): Double = (column(cell) + 1) * width(row(cell))

  fun centerLatitude(cell: Long): Double = (row(cell) + 0.5) * side

  fun centerLongitude(cell: Long): Double = (column(cell) + 0.5) * width(row(cell))

  private fun row(cell: Long): Int = (cell shr 32).toInt()

  private fun column(cell: Long): Int = cell.toInt()

  /** The same for every row within a whole degree, so the squares line up. */
  private fun width(row: Int): Double {
    val band = floor((row + 0.5) * side)
    return side / cos(Math.toRadians(min(abs(band + 0.5), 89.0)))
  }
}
