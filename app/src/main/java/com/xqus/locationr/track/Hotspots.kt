package com.xqus.locationr.track

import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Grid
import com.xqus.locationr.geo.Squares
import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Zone
import kotlin.math.ceil

/** A square of [grid] and the time in it. */
class Hotspot(val cell: Long, val millis: Long, val grid: Squares = Grid) {
  /** 1 to 4, for the shades of the map. */
  val level: Int
    get() =
        when {
          millis < HOUR / 2 -> 1
          millis < 2 * HOUR -> 2
          millis < 10 * HOUR -> 3
          else -> 4
        }
}

/**
 * Where the time went: by square for the map, and by named area, most time first. The squares are all
 * those that were visited or passed, however short.
 */
class Hotspots(val squares: List<Hotspot>, val areas: List<Pair<String, Long>>) {
  companion object {
    /** Larger squares for a map seen from afar, each with the time of all that lie in it. */
    fun merge(squares: List<Hotspot>, times: Int): List<Hotspot> {
      if (times <= 1) return squares
      val grid = Grid.larger(times)
      return squares
          .groupBy { grid.cell(Grid.centerLatitude(it.cell), Grid.centerLongitude(it.cell)) }
          .map { (cell, inside) -> Hotspot(cell, inside.sumOf(Hotspot::millis), grid) }
    }

    private const val LEAST_MILLIS = 2 * 60_000L

    /** Someone who walks slowly needs a second for each meter. */
    private const val MILLIS_PER_METER = 1_000

    /** Short enough to find almost every square on the way. */
    private const val STEP_METERS = 50.0

    /**
     * @param all the whole history, because the recorder is quiet while the phone lies still: the
     *   position that holds at [from] can be from hours before
     * @param now when the recorder is running, the time until which the last position holds
     */
    fun of(
        all: List<TrackPoint>,
        geo: Geo,
        now: Long?,
        from: Long = Long.MIN_VALUE,
        zones: List<Zone> = emptyList(),
    ): Hotspots {
      val time = HashMap<Long, Long>()
      fun add(latitude: Double, longitude: Double, millis: Long) =
          time.merge(Grid.cell(latitude, longitude), millis, Long::plus)
      val settled = Stays.settle(Strays.remove(all))
      settled.forEachIndexed { i, point ->
        val next = settled.getOrNull(i + 1)
        val meters = next?.let { distanceMeters(point, it) } ?: 0.0
        // The way is not known, but the position itself is.
        val isLast = next == null || next.startsNewTrack || meters > Stays.GAP_METERS
        val until = (if (isLast) now.takeIf { next == null } else next.timeMillis) ?: point.timeMillis
        if (until < from) return@forEachIndexed
        // The recorder is quiet until the phone moves, so what a walk would not take was spent here.
        val moving = minOf(until - point.timeMillis, if (isLast) 0L else (meters * MILLIS_PER_METER).toLong())
        val leaves = until - moving
        if (leaves >= from) add(point.latitude, point.longitude, leaves - maxOf(point.timeMillis, from))
        if (next == null || isLast) return@forEachIndexed
        // Every square along the way, with its part of the time.
        val steps = ceil(meters / STEP_METERS).toInt()
        for (step in 0 until steps) {
          val part = (step + 0.5) / steps
          if (leaves + moving * part < from) continue
          add(
              point.latitude + (next.latitude - point.latitude) * part,
              point.longitude + (next.longitude - point.longitude) * part,
              moving / steps,
          )
        }
      }
      val squares = time.map { (cell, millis) -> Hotspot(cell, millis) }
      val areas =
          squares
              .groupBy {
                val latitude = Grid.centerLatitude(it.cell)
                val longitude = Grid.centerLongitude(it.cell)
                zones.at(latitude, longitude)?.name ?: geo.nameOf(latitude, longitude)
              }
              .mapNotNull { (name, inArea) -> name?.let { it to inArea.sumOf(Hotspot::millis) } }
              // Not worth a line when it was only passed.
              .filter { it.second >= LEAST_MILLIS }
              .sortedByDescending { it.second }
      return Hotspots(squares, areas)
    }
  }
}
