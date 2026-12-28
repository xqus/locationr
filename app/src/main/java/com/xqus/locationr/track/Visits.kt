package com.xqus.locationr.track

import com.xqus.locationr.geo.Grid
import com.xqus.locationr.geo.Kind
import com.xqus.locationr.geo.PlaceList
import com.xqus.locationr.geo.Pois
import com.xqus.locationr.vault.TrackPoint
import java.time.Instant
import java.time.ZoneId
import kotlin.math.ceil

/**
 * The visits to the places of the lists. They are worked out from the whole history every time and
 * never stored, so a place that was visited before its list was added counts as well.
 */
class Visits(val pois: Pois, /** By index of the place. */ val byPlace: Map<Int, Visit>) {
  /** How many places of a list were visited. */
  fun count(list: Int): Int = pois.members[list].count { it in byPlace }

  companion object {
    /** The far corner of a square is 230 m from its middle. */
    private const val CORNER_METERS = 230.0

    /**
     * - A peak is reached on foot.
     * - A landmark is visited by walking past it, but not by waiting for a green light beside it.
     * - Any other place takes a stay. Passing the door of a brewery is not a visit.
     *
     * @param now when the recorder is running, the time until which the last position holds
     */
    fun of(all: List<TrackPoint>, pois: Pois, now: Long?, zone: ZoneId = ZoneId.systemDefault()): Visits {
      if (pois.places.isEmpty()) return Visits(pois, emptyMap())
      val points = Strays.remove(all)
      val found = Stays.find(points, now)
      val seen = Seen(pois, zone)
      val track = Stays.settle(points, found)
      track.forEachIndexed { i, point ->
        val next = track.getOrNull(i + 1)?.takeIf { !it.startsNewTrack }
        val previous = track.getOrNull(i - 1)?.takeIf { !point.startsNewTrack }
        val speeds = listOfNotNull(previous?.let { kmh(it, point) }, next?.let { kmh(point, it) })
        val isSlow = speeds.any { it < 15 }
        val isWalking = speeds.isNotEmpty() && speeds.all { it < WALK_KMH }
        // A road can pass below a summit, so only slow positions reach one.
        if (isSlow) {
          seen.pass(point.latitude, point.longitude, point.timeMillis, Kind.Peak)
          // The middle of a long rest can lie below the summit that was visited during it.
          seen.pass(points[i].latitude, points[i].longitude, point.timeMillis, Kind.Peak)
        }
        if (isWalking) seen.pass(point.latitude, point.longitude, point.timeMillis, Kind.Landmark)
        if (next == null) return@forEachIndexed
        // The way between two far positions may go around a mountain, or under it.
        val meters = distanceMeters(point, next)
        val speed = kmh(point, next)
        if (meters >= 500 || speed >= 15) return@forEachIndexed
        val steps = ceil(meters / 50).toInt()
        for (step in 1 until steps) {
          val part = step.toDouble() / steps
          val latitude = point.latitude + (next.latitude - point.latitude) * part
          val longitude = point.longitude + (next.longitude - point.longitude) * part
          seen.pass(latitude, longitude, point.timeMillis, Kind.Peak)
          if (speed < WALK_KMH) seen.pass(latitude, longitude, point.timeMillis, Kind.Landmark)
        }
      }
      for (stay in found.map { it.stay }) {
        seen.pass(stay.latitude, stay.longitude, stay.start, Kind.Landmark)
        seen.pass(stay.latitude, stay.longitude, stay.start, Kind.Other)
      }
      return Visits(pois, seen.days.mapValues { it.value.toVisit() })
    }

    /** Also a run. */
    private const val WALK_KMH = 12.0
  }

  private class Days {
    var first = Long.MAX_VALUE
    var last = Long.MIN_VALUE
    val days = HashSet<Long>()

    fun toVisit() = Visit(first, last, days.size)
  }

  private class Seen(private val pois: Pois, zone: ZoneId) {
    private val rules = zone.rules
    private val near = HashMap<Long, List<Int>>()
    val days = HashMap<Int, Days>()

    fun pass(latitude: Double, longitude: Double, time: Long, kind: Kind) {
      val cell = Grid.cell(latitude, longitude)
      val places =
          near.getOrPut(cell) {
            val y = Grid.centerLatitude(cell)
            val x = Grid.centerLongitude(cell)
            pois.near(y, x, PlaceList.MAX_WITHIN + CORNER_METERS).filter {
              val place = pois.places[it]
              distanceMeters(y, x, place.latitude, place.longitude) <= place.within + CORNER_METERS
            }
          }
      for (index in places) {
        val place = pois.places[index]
        if (place.kind != kind) continue
        if (distanceMeters(latitude, longitude, place.latitude, place.longitude) > place.within) continue
        val visit = days.getOrPut(index) { Days() }
        val seconds = Math.floorDiv(time, 1000L)
        visit.days += Math.floorDiv(seconds + rules.getOffset(Instant.ofEpochSecond(seconds)).totalSeconds, 86_400L)
        visit.first = minOf(visit.first, time)
        visit.last = maxOf(visit.last, time)
      }
    }
  }
}
