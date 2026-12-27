package com.xqus.locationr

import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Grid
import com.xqus.locationr.share.ShareCard
import com.xqus.locationr.track.HOUR
import com.xqus.locationr.track.Hotspot
import com.xqus.locationr.track.Hotspots
import com.xqus.locationr.track.Insights
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.vault.TrackPoint
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs against the place data that ships with the app. */
class InsightsTest {
  private val zone = ZoneId.of("Europe/Oslo")

  private fun at(day: Int, hour: Int, minute: Int = 0) =
      LocalDateTime.of(2026, 12, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

  private fun point(time: Long, latitude: Double, longitude: Double, new: Boolean = false) =
      TrackPoint(time, latitude, longitude, 10f, Float.NaN, new)

  private fun insights(vararg points: TrackPoint, now: Long? = null) =
      Insights.of(points.toList(), geo, now, zone)

  @Test
  fun dataIsComplete() {
    assertEquals(195, geo.countries.mapIndexed { i, it -> it.counted == i }.count { it })
    assertEquals(15, geo.regionTotals[geo.norway])
    assertEquals(357, geo.kommuner.size)
    assertEquals(7, geo.peaks.count { it.isOfSeven })
  }

  @Test
  fun findsPlacesByPosition() {
    fun country(latitude: Double, longitude: Double) =
        geo.where(latitude, longitude)?.let { geo.countries[it.country].iso }
    val bergen = geo.where(60.3926, 5.3241)!!
    assertEquals("Bergen", geo.kommuner[bergen.kommune!!].name)
    assertEquals("Vestland", geo.regions[bergen.region].name)
    assertEquals("Bergen", geo.cities[geo.cityAt(60.3926, 5.3241)!!].name)
    assertEquals("PT", country(38.7139, -9.1394))
    assertEquals("SE", country(59.3293, 18.0686))
    assertEquals("US", country(40.7128, -74.0060))
    assertEquals("FJ", country(-18.1416, 178.4419))
    assertEquals("GL", country(64.1814, -51.6941))
    assertNull(country(57.0, -30.0))
  }

  @Test
  fun gridSquaresContainTheirPosition() {
    for ((latitude, longitude) in listOf(60.39 to 5.32, -33.86 to 151.2, 0.001 to -0.001, 78.2 to 15.6)) {
      val cell = Grid.cell(latitude, longitude)
      assertTrue(latitude in Grid.south(cell)..Grid.north(cell))
      assertTrue(longitude in Grid.west(cell)..Grid.east(cell))
    }
  }

  @Test
  fun quietRecorderMeansTheUserStayed() {
    val stays =
        insights(
                point(at(21, 22), 60.3900, 5.3200),
                point(at(22, 8), 60.3901, 5.3201),
                point(at(22, 8, 10), 60.3950, 5.3200),
                point(at(22, 8, 11), 60.3990, 5.3200),
                now = at(22, 9),
            )
            .stays
    assertEquals(2, stays.size)
    assertEquals(at(21, 22), stays[0].start)
    assertEquals(at(22, 8, 10), stays[0].end)
    assertTrue(stays[1].isOngoing)
  }

  @Test
  fun pausedRecorderIsNotAStay() {
    val points =
        listOf(point(at(21, 9), 60.39, 5.32), point(at(21, 12), 60.39, 5.32, new = true))
    assertTrue(Insights.of(points, geo, null, zone).stays.isEmpty())
    assertEquals(0L, Hotspots.of(points, geo, null).squares.single().millis)
  }

  @Test
  fun hotspotsOfADayCountTheQuietNightBefore() {
    val points = listOf(point(at(21, 22), 60.39, 5.32), point(at(22, 8), 60.39, 5.32))
    assertEquals(11 * HOUR, Hotspots.of(points, geo, at(22, 9)).squares.single().millis)
    val today = Hotspots.of(points, geo, at(22, 9), from = at(22, 0))
    assertEquals(9 * HOUR, today.squares.single().millis)
    assertEquals(9 * HOUR, today.areas.single().second)
  }

  @Test
  fun hotspotsShowTheWholeWay() {
    // An hour of rest, and then a drive with a position for each kilometer.
    val drive = List(9) { point(at(21, 13, it), 60.39 + it * 0.009, 5.32) }
    val points = listOf(point(at(21, 12), 60.39, 5.32)) + drive
    val hotspots = Hotspots.of(points, geo, null)
    assertTrue("${hotspots.squares.size}", hotspots.squares.size in 24..26)
    assertEquals(68 * 60_000.0, hotspots.squares.sumOf { it.millis }.toDouble(), 1_000.0)
    assertEquals(1, hotspots.squares.count { it.level > 1 })
    // Only what lies in the period.
    val later = Hotspots.of(points, geo, null, from = at(21, 13, 4))
    assertTrue("${later.squares.size}", later.squares.size in 12..14)
  }

  @Test
  fun hotspotsPutTheWaitBeforeAStepWhereItWas() {
    val points = listOf(point(at(21, 12), 60.39, 5.32), point(at(21, 13), 60.399, 5.32))
    val squares = Hotspots.of(points, geo, null).squares
    assertEquals(4, squares.size)
    assertTrue(squares.single { it.cell == Grid.cell(60.39, 5.32) }.millis > 40 * 60_000)
  }

  @Test
  fun summitsCountTheDays() {
    val up = { day: Int -> listOf(point(at(day, 12), 60.3776, 5.3868), point(at(day, 13), 60.3700, 5.3500)) }
    val result = Insights.of(up(20) + up(21), geo, null, zone)
    val ulriken = result.summits.entries.single { geo.peaks[it.key].name == "Ulriken" }.value
    assertEquals(2, ulriken.days)
    assertEquals(at(20, 12), ulriken.first)
  }

  @Test
  fun largerSquaresKeepAllTheTime() {
    val small = List(12) { Hotspot(Grid.cell(60.39 + it * 0.003, 5.32), HOUR) }
    val large = Hotspots.merge(small, 4)
    assertEquals(12 * HOUR, large.sumOf { it.millis })
    assertTrue(large.size in 3..4)
    val one = large.first()
    assertEquals(4 * 324.0 / 111_195, one.grid.north(one.cell) - one.grid.south(one.cell), 1e-9)
  }

  @Test
  fun nightsMakeAHomeAndItIsPrivate() {
    val result =
        insights(
            point(at(21, 20), 60.3900, 5.3200),
            point(at(22, 8), 60.3950, 5.3400),
            point(at(22, 20), 60.3900, 5.3200),
            point(at(23, 8), 60.3950, 5.3400),
        )
    assertNotNull(result.home)
    assertTrue(result.isPrivate(60.3910, 5.3200))
    assertFalse(result.isPrivate(60.3950, 5.3400))
  }

  @Test
  fun longestStayIsPrivateUntilHomeIsKnown() {
    val result = insights(point(at(21, 10), 60.3900, 5.3200), point(at(21, 15), 60.3950, 5.3400))
    assertNull(result.home)
    assertTrue(result.isPrivate(60.3900, 5.3200))
  }

  @Test
  fun sharedRoutesLeaveOutHome() {
    val walk = List(40) { point(at(21, 15, it), 60.3900 + it * 0.0005, 5.3200) }
    val points = listOf(point(at(20, 20), 60.3900, 5.3200)) + walk
    val result = Insights.of(points, geo, null, zone)
    val shared = ShareCard.withoutPrivatePlaces(Tracks.summarize(points).legs, result)
    assertTrue(shared.isNotEmpty())
    assertTrue(shared.flatMap { it.points }.all { it.latitude > 60.3944 })
  }

  @Test
  fun summitCountsWhenReached() {
    val result = insights(point(at(21, 12), 60.3776, 5.3868), point(at(21, 13), 60.3700, 5.3500))
    assertEquals(listOf("Ulriken"), result.peaks.keys.map { geo.peaks[it].name }.filter { it == "Ulriken" })
    assertFalse(result.peaks.keys.any { geo.peaks[it].name == "Løvstakken" })
  }

  @Test
  fun flyingOverACountryIsNotAVisit() {
    // Bergen to Lisboa, with positions over England and France on the way.
    val result =
        insights(
            point(at(21, 8), 60.29, 5.22),
            point(at(21, 9), 52.5, -1.0),
            point(at(21, 10), 45.0, 0.5),
            point(at(21, 11), 38.77, -9.13),
            point(at(21, 11, 30), 38.72, -9.14),
        )
    assertEquals(setOf("NO", "PT"), result.countries.keys.map { geo.countries[it].iso }.toSet())
  }

  @Test
  fun cityCoverageGrowsWithTheRoute() {
    val short = insights(point(at(21, 12), 60.39, 5.32), point(at(21, 12, 5), 60.392, 5.32))
    val long = insights(point(at(21, 12), 60.39, 5.32), point(at(21, 12, 20), 60.41, 5.32))
    fun cells(insights: Insights) = insights.cities.values.single().cells.size
    assertTrue(cells(long) > cells(short))
  }

  @Test
  fun aPhoneThatLiesStillCoversOneSquare() {
    val points =
        List(40) { i ->
          point(at(21, 12) + i * 180_000L, 60.39 + 60 * sin(i * 2.4) / 111_195, 5.32 + 60 * cos(i * 2.4) / 54_900)
        }
    assertEquals(1, Insights.of(points, geo, null, zone).cities.values.single().cells.size)
    assertEquals(1, Hotspots.of(points, geo, null).squares.size)
  }

  @Test
  fun handlesALongHistoryQuickly() {
    // A year of a position every minute, twelve hours a day.
    val points =
        List(262_000) { point(at(1, 0) + it * 120_000L, 60.3 + it % 1000 * 0.0002, 5.3 + it / 1000 * 0.0005) }
    val start = System.nanoTime()
    Insights.of(points, geo, null, zone)
    val seconds = (System.nanoTime() - start) / 1e9
    println("A year took $seconds s")
    assertTrue(seconds < 15)
  }

  private companion object {
    val geo =
        System.nanoTime().let { start ->
          Geo.read { File("src/main/assets/$it").inputStream() }
              .also { println("Place data read in ${(System.nanoTime() - start) / 1e9} s") }
        }
  }
}
