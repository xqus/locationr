package com.xqus.locationr

import com.xqus.locationr.geo.Kind
import com.xqus.locationr.geo.PlaceList
import com.xqus.locationr.geo.Poi
import com.xqus.locationr.geo.Pois
import com.xqus.locationr.track.Visits
import com.xqus.locationr.vault.TrackPoint
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class VisitsTest {
  private val zone = ZoneId.of("Europe/Oslo")

  private fun at(day: Int, hour: Int, minute: Int = 0) =
      LocalDateTime.of(2026, 12, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

  private fun point(time: Long, latitude: Double, longitude: Double = 5.32) =
      TrackPoint(time, latitude, longitude, 10f, Float.NaN, false)

  private fun place(kind: Kind) = Poi(kind.id, 60.39, 5.32, kind)

  private fun list(vararg places: Poi) = PlaceList("no/test", "Test", "", Kind.Other, "", "", places.toList())

  private val every = Pois(listOf(list(place(Kind.Peak), place(Kind.Landmark), place(Kind.Other))))

  private fun visited(vararg points: TrackPoint) =
      Visits.of(points.toList(), every, null, zone).byPlace.keys.map { every.places[it].kind }.toSet()

  /** North along the street, one position a minute, with the place on the way. */
  private fun along(metersPerMinute: Double) =
      Array(21) { point(at(21, 12, it), 60.39 + (it - 10) * metersPerMinute / 111_195) }

  @Test
  fun walkingPastIsNotAVisitToABrewery() = assertEquals(setOf(Kind.Peak, Kind.Landmark), visited(*along(80.0)))

  @Test
  fun drivingPastIsNoVisit() = assertEquals(emptySet<Kind>(), visited(*along(800.0)))

  @Test
  fun aStayIsAVisit() =
      assertEquals(Kind.entries.toSet(), visited(*Array(31) { point(at(21, 12, it), 60.39 + it % 2 * 0.0001) }))

  @Test
  fun aLargePlaceCanBeVisitedFromFurtherAway() {
    val far = point(at(21, 12), 60.392)
    val pois = Pois(listOf(list(place(Kind.Landmark), place(Kind.Landmark).copy(name = "Large", within = 300))))
    val visits = Visits.of(listOf(far, point(at(21, 12, 1), 60.3925)), pois, null, zone)
    assertEquals(listOf("Large"), visits.byPlace.keys.map { pois.places[it].name })
  }

  @Test
  fun visitsCountTheDays() {
    val up = { day: Int -> listOf(point(at(day, 12), 60.3776, 5.3868), point(at(day, 13), 60.3700, 5.3500)) }
    val pois = Pois(TestLists.shipped)
    val visits = Visits.of(up(20) + up(21), pois, null, zone)
    val names = visits.byPlace.mapKeys { pois.places[it.key].name }
    val ulriken = names.getValue("Ulriken")
    assertEquals(2, ulriken.days)
    assertEquals(at(20, 12), ulriken.first)
    assertEquals(false, "Løvstakken" in names)
    assertEquals(1, visits.count(pois.lists.indexOfFirst { it.id == "no/de-syv-fjell" }))
  }
}
