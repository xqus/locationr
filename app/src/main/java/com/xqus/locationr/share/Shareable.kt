package com.xqus.locationr.share

import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Grid
import com.xqus.locationr.geo.Kind
import com.xqus.locationr.geo.Poi
import com.xqus.locationr.geo.Pois
import com.xqus.locationr.track.Insights
import com.xqus.locationr.track.Leg
import com.xqus.locationr.track.Stays
import com.xqus.locationr.track.Strays
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.Travel
import com.xqus.locationr.track.Visits
import com.xqus.locationr.track.withoutPrivate
import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Zone
import java.time.ZoneId

/** What happened in a period, as far as it may be shared. */
class ShareFacts(
    /** Of the 195, with 1 to 4 for how much of each was visited. */
    val countries: Map<Int, Int>,
    /** The ones never visited before the period. Empty when nothing was recorded before it. */
    val newCountries: Set<Int>,
    /** By index of the city, the squares visited. */
    val cities: Map<Int, Set<Long>>,
    val newCities: Set<Int>,
    val walkedMeters: Double,
    val travelledMeters: Double,
    /** The places of all the user's lists. */
    val pois: Pois,
    /** Indexes in the places of [pois]. */
    val visited: Set<Int>,
    /** Those of [visited] that may be marked on a drawing of routes, which is all but the ones near home and work. */
    val marked: List<Poi>,
    val legs: List<Leg>,
) {
  val peakCount
    get() = visited.count { pois.places[it].kind == Kind.Peak }

  /** The index of a list in [pois], or null if the user no longer has it. */
  fun indexOf(listId: String?): Int? = pois.lists.indexOfFirst { it.id == listId }.takeIf { it >= 0 }

  fun countOn(list: Int) = pois.members[list].count { it in visited }
}

/**
 * The part of the history that a card may use. Nothing recorded in a private zone is in it, and no route or square
 * near where the app thinks home and work are.
 */
class Shareable(
    points: List<TrackPoint>,
    private val geo: Geo,
    private val insights: Insights,
    private val zones: List<Zone>,
    private val pois: Pois,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
  private val outside = Strays.remove(points).withoutPrivate(zones)
  // Again after settling, because the middle of a stay beside a zone can lie inside it.
  private val settled = Stays.settle(outside).withoutPrivate(zones)
  private val whole by lazy { Insights.of(settled, geo, now = null, zone) }

  /** When the first position was recorded, or null if there is nothing to share. */
  val start: Long? = settled.firstOrNull()?.timeMillis

  fun facts(from: Long, until: Long): ShareFacts {
    val track = settled.filter { it.timeMillis in from until until }
    val seen = if (track.size == settled.size) whole else Insights.of(track, geo, now = null, zone)
    // This settles the track by itself, and it needs the exact positions for the summits.
    val visits = Visits.of(outside.filter { it.timeMillis in from until until }, pois, now = null, zone)
    // A place at the edge of a private zone can be reached from outside it.
    val visited =
        visits.byPlace.keys.filterTo(HashSet()) { index ->
          val place = pois.places[index]
          zones.none { it.isPrivate && it.contains(place.latitude, place.longitude) }
        }
    val summary = Tracks.summarizeSettled(track)
    val hasEarlier = start != null && start < from
    val counted = seen.countries.keys.groupBy { geo.countries[it].counted }.filterKeys { it >= 0 }
    return ShareFacts(
        countries = counted.keys.associateWith { level(seen.percentOfCountry(geo, it)) },
        newCountries =
            if (!hasEarlier) emptySet()
            else counted.filterValues { all -> all.all { whole.countries.getValue(it).first >= from } }.keys,
        cities =
            seen.cities.mapValues { (_, city) ->
              city.cells.filterNotTo(HashSet()) {
                insights.isPrivate(Grid.centerLatitude(it), Grid.centerLongitude(it))
              }
            },
        newCities =
            if (!hasEarlier) emptySet()
            else seen.cities.keys.filterTo(HashSet()) { whole.cities.getValue(it).visit.first >= from },
        walkedMeters = summary.footMeters,
        travelledMeters = summary.vehicleMeters,
        pois = pois,
        visited = visited,
        marked = visited.map(pois.places::get).filterNot { insights.isPrivate(it.latitude, it.longitude) },
        legs = ShareCard.withoutPrivatePlaces(summary.legs, insights),
    )
  }

  /** Visited is at least the lightest shade. */
  private fun level(percent: Double?) =
      when {
        percent == null || percent < 25 -> 1
        percent < 50 -> 2
        percent < 75 -> 3
        else -> 4
      }
}

/**
 * The longest walk and the walks around it. All walks of a year on one picture would be specks far apart.
 */
fun List<Leg>.mainWalks(): List<Leg> {
  val walks = filter { it.travel == Travel.Foot }
  val area = Bounds(walks.maxByOrNull { it.meters } ?: return emptyList())
  val left = walks.mapTo(ArrayList()) { it to Bounds(it) }
  val near = HashSet<Leg>()
  do {
    val found = left.filter { (_, bounds) -> area.isNear(bounds) }
    for ((leg, bounds) in found) {
      near += leg
      area.add(bounds)
    }
    left.removeAll(found.toSet())
  } while (found.isNotEmpty())
  return walks.filter { it in near }
}

private class Bounds(leg: Leg) {
  private var south = leg.points.minOf { it.latitude }
  private var north = leg.points.maxOf { it.latitude }
  private var west = leg.points.minOf { it.longitude }
  private var east = leg.points.maxOf { it.longitude }

  /** Within about 3 km. */
  fun isNear(other: Bounds): Boolean {
    val high = 0.027
    val wide = high / Math.cos(Math.toRadians(north.coerceIn(-80.0, 80.0)))
    return other.south <= north + high &&
        other.north >= south - high &&
        other.west <= east + wide &&
        other.east >= west - wide
  }

  fun add(other: Bounds) {
    south = minOf(south, other.south)
    north = maxOf(north, other.north)
    west = minOf(west, other.west)
    east = maxOf(east, other.east)
  }
}
