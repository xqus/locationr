package com.xqus.locationr

import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.Travel
import com.xqus.locationr.vault.TrackPoint
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TracksTest {
  /** Points going north, one a minute. One degree of latitude is about 111.2 km. */
  private fun north(count: Int, metersPerMinute: Double, from: TrackPoint? = null, new: Boolean = false) =
      List(count) { i ->
        val step = if (from == null) i else i + 1
        TrackPoint(
            (from?.timeMillis ?: 0) + step * 60_000L,
            (from?.latitude ?: 60.0) + step * metersPerMinute / 111_195,
            5.0,
            5f,
            Float.NaN,
            new && i == 0,
        )
      }

  @Test
  fun `nothing recorded gives an empty summary`() {
    assertEquals(0.0, Tracks.summarize(emptyList()).footMeters, 0.0)
    assertTrue(Tracks.summarize(north(1, 80.0)).legs.isEmpty())
  }

  @Test
  fun `walk then drive becomes two connected legs`() {
    val walk = north(20, 80.0)
    val drive = north(20, 1000.0, walk.last())
    val summary = Tracks.summarize(walk + drive)
    assertEquals(listOf(Travel.Foot, Travel.Vehicle), summary.legs.map { it.travel })
    assertEquals(summary.legs[0].points.last(), summary.legs[1].points.first())
    assertEquals(19 * 80.0, summary.footMeters, 5.0)
    assertEquals(20 * 1000.0, summary.vehicleMeters, 20.0)
  }

  @Test
  fun `one bad fix does not split a walk`() {
    val walk = north(20, 80.0).toMutableList()
    walk[10] = walk[10].copy(latitude = walk[10].latitude + 0.003)
    assertEquals(listOf(Travel.Foot), Tracks.summarize(walk).legs.map { it.travel })
  }

  @Test
  fun `a short drive with few positions stays a drive while more positions arrive`() {
    val parked = north(1, 0.0).single()
    var track = listOf(parked)
    // The first position on the way holds the wait before it.
    track = track + parked.copy(latitude = parked.latitude + 200 / 111_195.0, timeMillis = 300_000)
    repeat(1) {
      track = track + track.last().let { p -> p.copy(latitude = p.latitude + 200 / 111_195.0, timeMillis = p.timeMillis + 30_000) }
    }
    val arrived = track.last()
    val later = arrived.copy(latitude = arrived.latitude + 50 / 111_195.0, timeMillis = arrived.timeMillis + 200_000)
    val back = later.copy(latitude = later.latitude - 50 / 111_195.0, timeMillis = later.timeMillis + 200_000)
    for (points in listOf(track, track + later, track + later + back)) {
      val drive = Tracks.summarize(points).legs.first { it.travel == Travel.Vehicle }
      assertTrue(drive.points.containsAll(track.drop(1)))
    }
  }

  @Test
  fun `a new recording is not joined to the last one`() {
    val first = north(5, 80.0)
    val far = first.last().copy(latitude = 61.0, timeMillis = first.last().timeMillis + 3_600_000)
    val second = north(5, 80.0, far, new = true)
    val summary = Tracks.summarize(first + second)
    assertEquals(2, summary.legs.size)
    assertEquals(8 * 80.0, summary.footMeters, 5.0)
  }

  @Test
  fun `an impossible jump is not drawn`() {
    val walk = north(5, 80.0)
    val wrong = walk.first().copy(latitude = 0.0, timeMillis = walk.first().timeMillis - 60_000)
    val summary = Tracks.summarize(listOf(wrong) + walk)
    assertEquals(1, summary.legs.size)
    assertEquals(4 * 80.0, summary.footMeters, 5.0)
  }

  @Test
  fun `a flight between two walks counts as travel`() {
    val before = north(10, 80.0)
    val landed = before.last().copy(latitude = 65.0, timeMillis = before.last().timeMillis + 5_400_000)
    val summary = Tracks.summarize(before + landed + north(10, 80.0, landed))
    assertEquals(listOf(Travel.Foot, Travel.Vehicle, Travel.Foot), summary.legs.map { it.travel })
  }

  @Test
  fun `a phone that lies still walks nowhere`() {
    val walk = north(20, 80.0)
    val end = walk.last()
    // Two hours at the end of the walk, with positions up to 60 m off to all sides.
    val still =
        List(40) { i ->
          end.copy(
              timeMillis = end.timeMillis + (i + 1) * 180_000L,
              latitude = end.latitude + 60 * sin(i * 2.4) / 111_195,
              longitude = end.longitude + 60 * cos(i * 2.4) / 55_600,
          )
        }
    val summary = Tracks.summarize(walk + still)
    // Where the stay begins is not known to the metre.
    assertEquals(19 * 80.0, summary.footMeters, 130.0)
    assertEquals(1, summary.legs.size)
    assertTrue(Tracks.summarize(still).legs.isEmpty())
  }

  @Test
  fun `a quick errand from a stay still counts`() {
    val home = List(5) { TrackPoint(it * 300_000L, 60.0, 5.0, 5f, Float.NaN, false) }
    val shop = home.last().copy(timeMillis = home.last().timeMillis + 120_000, latitude = 60.009)
    val back = List(5) { home[0].copy(timeMillis = shop.timeMillis + 240_000 + it * 300_000L) }
    val summary = Tracks.summarize(home + shop + back)
    assertEquals(2000.0, summary.footMeters + summary.vehicleMeters, 10.0)
  }

  @Test
  fun `a line leads from the route to the phone`() {
    val walk = north(20, 80.0)
    val last = walk.last()
    fun here(meters: Double, seconds: Long, points: List<TrackPoint> = walk) =
        points.last().let {
          Tracks.toHere(Tracks.summarize(points), it.latitude + meters / 111_195, it.longitude, it.timeMillis + seconds * 1000)
        }
    val leg = here(meters = 40.0, seconds = 30)!!
    assertEquals(Travel.Foot, leg.travel)
    assertEquals(last, leg.points.first())
    assertEquals(40.0, leg.meters, 0.1)
    // A car in a queue is still a car.
    assertEquals(Travel.Vehicle, here(40.0, 30, walk + north(20, 1000.0, last))!!.travel)
    // After a wait, the speed decides.
    assertEquals(Travel.Vehicle, here(3_000.0, 300)!!.travel)
  }

  @Test
  fun `no line leads to a phone that lies still, jumps or was there before`() {
    val walk = Tracks.summarize(north(20, 80.0))
    val last = walk.points.last()
    fun here(meters: Double, seconds: Long) =
        Tracks.toHere(walk, last.latitude + meters / 111_195, last.longitude, last.timeMillis + seconds * 1000)
    assertNull(here(5.0, 30))
    assertNull(here(50_000.0, 30))
    assertNull(here(40.0, -30))
    assertNull(Tracks.toHere(Tracks.summarize(emptyList()), 60.0, 5.0, 0))
  }

  @Test
  fun `geojson puts longitude first`() =
      assertTrue(Tracks.toGeoJson(Tracks.summarize(north(2, 80.0)).legs).contains("[5.0,60.0]"))

  @Test
  fun `distances follow the design kit`() {
    assertEquals("850 m", Tracks.formatDistance(850.0))
    assertEquals("12.4 km", Tracks.formatDistance(12_400.0))
    assertEquals("2\u00a0469 km", Tracks.formatDistance(2_469_000.0))
  }
}
