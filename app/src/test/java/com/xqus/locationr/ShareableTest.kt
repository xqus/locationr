package com.xqus.locationr

import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Grid
import com.xqus.locationr.geo.Kind
import com.xqus.locationr.geo.PlaceList
import com.xqus.locationr.geo.Poi
import com.xqus.locationr.geo.Pois
import com.xqus.locationr.share.Shareable
import com.xqus.locationr.share.mainWalks
import com.xqus.locationr.track.Insights
import com.xqus.locationr.track.Leg
import com.xqus.locationr.track.Travel
import com.xqus.locationr.track.distanceMeters
import com.xqus.locationr.ui.CardPeriod
import com.xqus.locationr.ui.CardPicture
import com.xqus.locationr.ui.PickedDays
import com.xqus.locationr.ui.ShareWizard
import com.xqus.locationr.ui.Thing
import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Zone
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareableTest {
  private val zone = ZoneId.of("Europe/Oslo")

  private fun at(day: Int, minute: Int) =
      LocalDateTime.of(2026, 12, day, 12, 0).plusMinutes(minute.toLong()).atZone(zone).toInstant().toEpochMilli()

  /** A walk to the north, about 67 m a minute. */
  private fun walk(day: Int, latitude: Double, longitude: Double, minutes: Int = 30) =
      (0..minutes).map {
        TrackPoint(at(day, it), latitude + it * 0.0006, longitude, 10f, Float.NaN, startsNewTrack = it == 0)
      }

  private val bergen = walk(3, 60.380, 5.330)
  private val lisbon = walk(9, 38.710, -9.140)
  private val all = bergen + lisbon

  private fun shareable(points: List<TrackPoint>, zones: List<Zone> = emptyList()) =
      Shareable(points, geo, nothingPrivate, zones, pois, zone)

  private fun Shareable.of(first: Int, last: Int) =
      PickedDays(LocalDate.of(2026, 12, first), LocalDate.of(2026, 12, last)).millis(zone).let { (from, until) ->
        facts(from, until)
      }

  private fun Shareable.everything() = CardPeriod.All.millis(zone).let { (from, until) -> facts(from, until) }

  private fun names(countries: Set<Int>) = countries.map { geo.countries[it].iso }.toSet()

  @Test
  fun onlyThePeriodCounts() {
    val source = shareable(all)
    val whole = source.everything()
    assertEquals(setOf("NO", "PT"), names(whole.countries.keys))
    val late = source.of(8, 10)
    assertEquals(setOf("PT"), names(late.countries.keys))
    assertEquals(whole.walkedMeters / 2, late.walkedMeters, 60.0)
    // The last day is in it, the day after is not.
    assertEquals(setOf("NO"), names(source.of(1, 3).countries.keys))
    assertTrue(source.of(4, 8).countries.isEmpty())
    assertFalse(Thing.Walked.isIn(source.of(4, 8)))
  }

  @Test
  fun newIsNeverVisitedBefore() {
    val source = shareable(all + walk(20, 38.710, -9.140))
    assertEquals(setOf("PT"), names(source.of(8, 10).newCountries))
    assertTrue(source.of(19, 21).newCountries.isEmpty())
    // Nothing is known from before, so nothing can be called new.
    assertTrue(source.everything().newCountries.isEmpty())
    assertTrue(source.of(1, 31).newCountries.isEmpty())
  }

  @Test
  fun privateZonesLeaveNoTrace() {
    val hidden = Zone("Lisbon", 38.72, -9.14, 5_000, isPrivate = true)
    val facts = shareable(all, listOf(hidden)).everything()
    assertEquals(setOf("NO"), names(facts.countries.keys))
    assertTrue(facts.legs.flatMap { it.points }.none { it.latitude < 50 })
    assertTrue(facts.cities.keys.none { geo.cities[it].name.startsWith("Lis") })
    assertNull(shareable(lisbon, listOf(hidden)).start)
  }

  @Test
  fun guessedHomeLeavesNoRouteOrSquare() {
    // Three nights at the start of the walk.
    val nights =
        (0..72 step 1).map {
          TrackPoint(at(1, it * 60), 60.380, 5.330, 10f, Float.NaN, startsNewTrack = it == 0)
        }
    val points = nights + walk(5, 60.380, 5.330)
    val insights = Insights.of(points, geo, now = null, zone)
    val facts = Shareable(points, geo, insights, emptyList(), pois, zone).everything()
    assertTrue(facts.legs.isNotEmpty())
    assertTrue(facts.legs.flatMap { it.points }.all { distanceMeters(it.latitude, it.longitude, 60.380, 5.330) >= 500 })
    val home = Grid.cell(60.380, 5.330)
    assertTrue(facts.cities.values.none { home in it })
  }

  @Test
  fun placesOfTheListsAreCountedInThePeriod() {
    val source = shareable(all)
    val facts = source.of(1, 5)
    val list = checkNotNull(facts.indexOf("no/test"))
    // The brewery on the way was only walked past.
    assertEquals(2, facts.countOn(list))
    assertEquals(1, facts.peakCount)
    assertEquals(2, facts.marked.size)
    assertTrue(Thing.OneList.isIn(facts, "no/test"))
    assertFalse(Thing.OneList.isIn(facts, "no/gone"))
    assertFalse(Thing.Places.isIn(source.of(8, 10)))
  }

  @Test
  fun placesInPrivateZonesAreNotCounted() {
    // It ends 40 m before the summit, which can be reached from there.
    val hidden = Zone("Cabin", 60.3914, 5.330, 200, isPrivate = true)
    val facts = shareable(all, listOf(hidden)).everything()
    assertEquals(0, facts.peakCount)
    assertEquals(1, facts.visited.size)
  }

  @Test
  fun walksFarApartAreNotOnOnePicture() {
    val near = walk(4, 60.390, 5.345, minutes = 10)
    val legs = listOf(bergen, near, walk(9, 38.710, -9.140, minutes = 20)).map { Leg(Travel.Foot, it) }
    val drive = Leg(Travel.Vehicle, bergen)
    assertEquals(legs.take(2), (legs + drive).mainWalks())
    assertTrue(listOf(drive).mainWalks().isEmpty())
  }

  @Test
  fun periodIsWrittenShort() {
    fun format(first: String, last: String) = PickedDays(LocalDate.parse(first), LocalDate.parse(last)).format()
    assertEquals("9 Dec 2026", format("2026-12-09", "2026-12-09"))
    assertEquals("3 to 9 Dec 2026", format("2026-12-03", "2026-12-09"))
    assertEquals("28 Nov to 9 Dec 2026", format("2026-11-28", "2026-12-09"))
    assertEquals("28 Dec 2025 to 9 Jan 2026", format("2025-12-28", "2026-01-09"))
  }

  @Test
  fun atMostFourThings() {
    val wizard = ShareWizard()
    wizard.toggle(Thing.Peaks)
    assertEquals(4, wizard.things.size)
    wizard.toggle(Thing.Routes)
    assertFalse(Thing.Routes in wizard.things)
    wizard.toggle(Thing.Cities)
    wizard.toggle(Thing.Routes)
    assertTrue(Thing.Routes in wizard.things)
  }

  @Test
  fun pictureFitsTheThings() {
    val facts = shareable(all).everything()
    val wizard = ShareWizard()
    assertEquals(CardPicture.Map, wizard.picture(facts))
    wizard.pickedPicture = CardPicture.None
    assertEquals(CardPicture.None, wizard.picture(facts))
    wizard.toggle(Thing.Countries)
    wizard.toggle(Thing.Cities)
    assertEquals(CardPicture.Routes, wizard.picture(facts))
    wizard.toggle(Thing.OneList)
    wizard.listId = "no/test"
    assertEquals(CardPicture.Places, wizard.picture(facts))
    wizard.toggle(Thing.OneList)
    // Without numbers there has to be a picture.
    wizard.toggle(Thing.Walked)
    wizard.toggle(Thing.Routes)
    assertFalse(CardPicture.None in wizard.pictures(facts))
  }

  private companion object {
    val geo = Geo.read { File("src/main/assets/$it").inputStream() }
    val pois =
        Pois(
            listOf(
                PlaceList(
                    "no/test",
                    "Test",
                    "",
                    Kind.Other,
                    "",
                    "",
                    listOf(
                        Poi("Summit", 60.390, 5.330, Kind.Peak),
                        Poi("Church", 60.385, 5.330, Kind.Landmark),
                        Poi("Brewery", 60.387, 5.330, Kind.Other),
                    ),
                ),
            ),
        )
    val nothingPrivate = Insights.of(emptyList(), geo, now = null)
  }
}
