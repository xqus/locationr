package com.xqus.locationr.track

import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Grid
import com.xqus.locationr.geo.Squares
import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Zone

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

/** Where the time went: by square for the map, and by named area, most time first. */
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

    /**
     * @param points the whole history, because the recorder is quiet while the phone lies still: the
     *   position that holds at [from] can be from hours before
     * @param now when the recorder is running, the time until which the last position holds
     */
    fun of(
        points: List<TrackPoint>,
        geo: Geo,
        now: Long?,
        from: Long = Long.MIN_VALUE,
        zones: List<Zone> = emptyList(),
    ): Hotspots {
      val time = HashMap<Long, Long>()
      val settled = Stays.settle(points)
      settled.forEachIndexed { i, point ->
        val next = settled.getOrNull(i + 1)
        val until =
            when {
              next == null -> now
              next.startsNewTrack || distanceMeters(point, next) > 300 -> null
              else -> next.timeMillis
            } ?: return@forEachIndexed
        val millis = until - maxOf(point.timeMillis, from)
        if (millis > 0) time.merge(Grid.cell(point.latitude, point.longitude), millis, Long::plus)
      }
      val squares = time.filterValues { it >= LEAST_MILLIS }.map { (cell, millis) -> Hotspot(cell, millis) }
      val areas =
          squares
              .groupBy {
                val latitude = Grid.centerLatitude(it.cell)
                val longitude = Grid.centerLongitude(it.cell)
                zones.at(latitude, longitude)?.name ?: geo.nameOf(latitude, longitude)
              }
              .mapNotNull { (name, inArea) -> name?.let { it to inArea.sumOf(Hotspot::millis) } }
              .sortedByDescending { it.second }
      return Hotspots(squares, areas)
    }
  }
}
