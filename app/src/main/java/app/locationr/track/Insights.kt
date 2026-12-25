package app.locationr.track

import app.locationr.geo.Geo
import app.locationr.geo.Grid
import app.locationr.geo.Where
import app.locationr.vault.TrackPoint
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.ceil

/** Time spent in one place. */
data class Stay(
    val latitude: Double,
    val longitude: Double,
    val start: Long,
    val end: Long,
    /** The user is still there, as far as the recorder knows. */
    val isOngoing: Boolean = false,
) {
  val millis: Long
    get() = end - start
}

/** A place that was stayed at, perhaps many times. */
class Spot(val latitude: Double, val longitude: Double, val stays: List<Stay>, zone: ZoneId) {
  val millis = stays.sumOf { it.millis }

  /** Between midnight and five in the morning. */
  val nightMillis = stays.sumOf { it.overlap(zone, 0, 5) { true } }

  /** Between nine and four, Monday to Friday. */
  private val workdays =
      stays
          .flatMap { stay ->
            stay.days(zone).filter { day ->
              day.dayOfWeek < DayOfWeek.SATURDAY && stay.overlap(zone, 9, 16) { it == day } > 3 * HOUR
            }
          }
          .toSet()

  val workdayCount: Int
    get() = workdays.size
}

class Visit(val first: Long, val last: Long, val days: Int)

class CityVisit(val visit: Visit, val cells: Set<Long>)

class Hotspot(val cell: Long, val millis: Long) {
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

/** Everything the screens show about the whole history. Computed on the phone, never stored. */
class Insights(
    val stays: List<Stay>,
    val home: Spot?,
    val work: Spot?,
    /** Places to leave out of anything that is shared. */
    val privateSpots: List<Spot>,
    /** By index of the country itself, territories included. */
    val countries: Map<Int, Visit>,
    val regions: Set<Int>,
    val kommuner: Set<Int>,
    val cities: Map<Int, CityVisit>,
    /** Peak index to the time it was first reached. */
    val peaks: Map<Int, Long>,
    val hotspots: List<Hotspot>,
    val areas: List<Pair<String, Long>>,
) {
  /** The countries of the 195 that were visited. */
  fun countedCountries(geo: Geo): Set<Int> =
      countries.keys.map { geo.countries[it].counted }.filter { it >= 0 }.toSet()

  /** Percent of the regions of a country, or null when the data has none for it. */
  fun percentOfCountry(geo: Geo, country: Int): Double? {
    val total = geo.regionTotals[country] ?: return null
    return 100.0 * regions.count { geo.regions[it].country == country && geo.regions[it].counts } / total
  }

  fun isPrivate(latitude: Double, longitude: Double, meters: Double = PRIVATE_METERS): Boolean =
      privateSpots.any { distanceMeters(it.latitude, it.longitude, latitude, longitude) < meters }

  companion object {
    const val PRIVATE_METERS = 500.0
    const val PEAK_METERS = 150.0
    private const val STAY_METERS = 120.0
    private const val SPOT_METERS = 200.0
    private const val STAY_MILLIS = 10 * 60_000L

    /** Faster than any train, so in the air. */
    private const val FLYING_KMH = 350.0

    /** Between positions further apart than this the way is unknown. */
    private const val GAP_METERS = 5_000.0

    /**
     * @param now when the recorder is running, the time until which the last position holds
     */
    fun of(points: List<TrackPoint>, geo: Geo, now: Long?, zone: ZoneId = ZoneId.systemDefault()): Insights {
      val stays = findStays(points, now)
      val spots = spots(stays, zone)
      val home = spots.maxByOrNull { it.nightMillis }?.takeIf { it.nightMillis >= 3 * HOUR }
      val work = spots.filter { it !== home && it.workdayCount >= 3 }.maxByOrNull { it.workdayCount }
      // Until a night is recorded we can't know the home, so the longest stay stands in for it.
      val guess = if (home == null) spots.maxByOrNull { it.millis } else null

      val seen = Seen(geo, zone)
      points.forEachIndexed { i, point ->
        val next = points.getOrNull(i + 1)?.takeIf { !it.startsNewTrack }
        val previous = points.getOrNull(i - 1)?.takeIf { !point.startsNewTrack }
        val isFlying =
            listOfNotNull(previous?.let { kmh(it, point) }, next?.let { kmh(point, it) })
                .let { speeds -> speeds.size == 2 && speeds.all { it > FLYING_KMH } }
        if (isFlying) return@forEachIndexed
        // A road can pass below a summit, so only slow positions reach one.
        val isSlow = listOfNotNull(previous?.let { kmh(it, point) }, next?.let { kmh(point, it) }).any { it < 15 }
        seen.add(point.latitude, point.longitude, point.timeMillis, canReachSummit = isSlow)
        if (next == null) return@forEachIndexed
        val meters = distanceMeters(point, next)
        if (meters > GAP_METERS || kmh(point, next) > FLYING_KMH) return@forEachIndexed
        val steps = ceil(meters / 100).toInt()
        for (step in 1 until steps) {
          val part = step.toDouble() / steps
          seen.add(
              point.latitude + (next.latitude - point.latitude) * part,
              point.longitude + (next.longitude - point.longitude) * part,
              point.timeMillis,
              // The way between two far positions may go around a mountain, or under it.
              canReachSummit = meters < 500 && kmh(point, next) < 15,
          )
        }
      }

      val time = HashMap<Long, Long>()
      points.forEachIndexed { i, point ->
        val next = points.getOrNull(i + 1)
        val until =
            when {
              next == null -> now
              next.startsNewTrack || distanceMeters(point, next) > 300 -> null
              else -> next.timeMillis
            } ?: return@forEachIndexed
        val millis = until - point.timeMillis
        if (millis > 0) time.merge(Grid.cell(point.latitude, point.longitude), millis, Long::plus)
      }
      val hotspots = time.filterValues { it >= 2 * 60_000 }.map { (cell, millis) -> Hotspot(cell, millis) }
      val areas =
          hotspots
              .groupBy { geo.nameOf(Grid.centerLatitude(it.cell), Grid.centerLongitude(it.cell)) }
              .mapNotNull { (name, inArea) -> name?.let { it to inArea.sumOf(Hotspot::millis) } }
              .sortedByDescending { it.second }

      return Insights(
          stays = stays,
          home = home,
          work = work,
          privateSpots = listOfNotNull(home, work, guess),
          countries = seen.countries.mapValues { it.value.toVisit() },
          regions = seen.regions,
          kommuner = seen.kommuner,
          cities =
              seen.cities.mapValues { (city, days) -> CityVisit(days.toVisit(), seen.cityCells.getValue(city)) },
          peaks = seen.peaks,
          hotspots = hotspots,
          areas = areas,
      )
    }

    internal fun findStays(points: List<TrackPoint>, now: Long?): List<Stay> {
      val stays = ArrayList<Stay>()
      var i = 0
      while (i < points.size) {
        val first = points[i]
        var j = i + 1
        while (j < points.size && !points[j].startsNewTrack && distanceMeters(first, points[j]) <= STAY_METERS) j++
        val next = points.getOrNull(j)
        val end =
            when {
              next == null -> now ?: points[j - 1].timeMillis
              // The recorder is quiet while the phone lies still, so the next position ends the stay,
              // unless the phone was off or paused in between.
              next.startsNewTrack || distanceMeters(points[j - 1], next) > GAP_METERS -> points[j - 1].timeMillis
              else -> next.timeMillis
            }
        if (end - first.timeMillis < STAY_MILLIS) {
          i++
          continue
        }
        val cluster = points.subList(i, j)
        val stay =
            Stay(
                cluster.map { it.latitude }.average(),
                cluster.map { it.longitude }.average(),
                first.timeMillis,
                end,
                isOngoing = next == null && now != null,
            )
        val last = stays.lastOrNull()
        // One stray position should not split a stay in two.
        if (
            last != null &&
                !first.startsNewTrack &&
                stay.start - last.end < STAY_MILLIS &&
                distanceMeters(last.latitude, last.longitude, stay.latitude, stay.longitude) < STAY_METERS
        ) {
          stays[stays.size - 1] = last.copy(end = stay.end, isOngoing = stay.isOngoing)
        } else {
          stays += stay
        }
        i = j
      }
      return stays
    }

    private fun spots(stays: List<Stay>, zone: ZoneId): List<Spot> {
      val groups = ArrayList<ArrayList<Stay>>()
      val bySquare = HashMap<Long, ArrayList<ArrayList<Stay>>>()
      for (stay in stays) {
        val group =
            Grid.around(stay.latitude, stay.longitude).firstNotNullOfOrNull { square ->
              bySquare[square]?.firstOrNull {
                distanceMeters(it[0].latitude, it[0].longitude, stay.latitude, stay.longitude) < SPOT_METERS
              }
            }
        if (group != null) {
          group += stay
        } else {
          val new = arrayListOf(stay)
          groups += new
          bySquare.getOrPut(Grid.cell(stay.latitude, stay.longitude)) { ArrayList() } += new
        }
      }
      return groups.map { Spot(it[0].latitude, it[0].longitude, it, zone) }
    }
  }

  private class Days(val first: Long) {
    var last = first
    val days = HashSet<Long>()

    fun toVisit() = Visit(first, last, days.size)
  }

  /** Collects the places along the way. Neighbouring positions share their square's answer. */
  private class Seen(private val geo: Geo, zone: ZoneId) {
    private class Answer(val where: Where?, val city: Int?, val peaks: List<Int>)

    private val rules = zone.rules
    private val answers = HashMap<Long, Answer>()
    val countries = HashMap<Int, Days>()
    val regions = HashSet<Int>()
    val kommuner = HashSet<Int>()
    val cities = HashMap<Int, Days>()
    val cityCells = HashMap<Int, HashSet<Long>>()
    val peaks = HashMap<Int, Long>()

    fun add(latitude: Double, longitude: Double, time: Long, canReachSummit: Boolean) {
      val cell = Grid.cell(latitude, longitude)
      val answer =
          answers.getOrPut(cell) {
            val y = Grid.centerLatitude(cell)
            val x = Grid.centerLongitude(cell)
            // The far corner of a square is 230 m from its middle.
            Answer(geo.where(y, x), geo.cityAt(y, x), geo.peaksNear(y, x, PEAK_METERS + 230))
          }
      val seconds = Math.floorDiv(time, 1000L)
      val day = Math.floorDiv(seconds + rules.getOffset(Instant.ofEpochSecond(seconds)).totalSeconds, 86_400L)
      fun HashMap<Int, Days>.note(key: Int) =
          getOrPut(key) { Days(time) }.let {
            it.days += day
            it.last = time
          }
      answer.where?.let {
        countries.note(it.country)
        regions += it.region
        it.kommune?.let(kommuner::add)
      }
      answer.city?.let {
        cities.note(it)
        cityCells.getOrPut(it) { HashSet() } += cell
      }
      if (canReachSummit) {
        for (index in answer.peaks) {
          val peak = geo.peaks[index]
          if (distanceMeters(latitude, longitude, peak.latitude, peak.longitude) <= PEAK_METERS) {
            peaks.putIfAbsent(index, time)
          }
        }
      }
    }
  }
}

private const val HOUR = 3_600_000L

private fun Stay.days(zone: ZoneId): List<LocalDate> {
  val from = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
  val to = Instant.ofEpochMilli(end).atZone(zone).toLocalDate()
  return generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.toList()
}

/** Milliseconds of the stay between two hours of the day. */
private fun Stay.overlap(zone: ZoneId, fromHour: Int, toHour: Int, use: (LocalDate) -> Boolean): Long =
    days(zone).filter(use).sumOf { day ->
      val from = day.atTime(fromHour, 0).atZone(zone).toInstant().toEpochMilli()
      val to = day.atTime(toHour, 0).atZone(zone).toInstant().toEpochMilli()
      (minOf(end, to) - maxOf(start, from)).coerceAtLeast(0)
    }
