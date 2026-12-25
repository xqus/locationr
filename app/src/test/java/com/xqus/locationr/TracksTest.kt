package com.xqus.locationr

import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.Travel
import com.xqus.locationr.vault.TrackPoint
import org.junit.Assert.assertEquals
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
  fun `geojson puts longitude first`() =
      assertTrue(Tracks.toGeoJson(Tracks.summarize(north(2, 80.0)).legs).contains("[5.0,60.0]"))

  @Test
  fun `distances follow the design kit`() {
    assertEquals("850 m", Tracks.formatDistance(850.0))
    assertEquals("12.4 km", Tracks.formatDistance(12_400.0))
    assertEquals("2\u00a0469 km", Tracks.formatDistance(2_469_000.0))
  }
}
