package com.xqus.locationr

import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.at
import com.xqus.locationr.track.withoutPrivate
import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ZonesTest {
  private val cabin = Zone("Hytta på Ål", 60.0, 5.0, 250, isPrivate = true)

  /** North along the meridian of the cabin, by minutes and hundreds of metres. */
  private fun point(minute: Int, hundreds: Int, longitude: Double = 5.0) =
      TrackPoint(minute * 60_000L, 60.0 + hundreds * 100 / 111_195.0, longitude, 5f, Float.NaN, minute == 0)

  @Test
  fun `survives storage`() {
    assertEquals(cabin, Zone.decode(cabin.id, cabin.encode()))
    val open = cabin.copy(name = "", isPrivate = false)
    assertEquals(open, Zone.decode(open.id, open.encode()))
  }

  @Test
  fun `the smallest zone names a place`() {
    val area = Zone("Area", 60.0, 5.0, 1000, isPrivate = false)
    assertEquals(cabin, listOf(area, cabin).at(60.0, 5.0))
    assertEquals(area, listOf(area, cabin).at(60.005, 5.0))
    assertNull(listOf(area, cabin).at(60.1, 5.0))
  }

  @Test
  fun `takes out what was recorded in a private zone`() {
    val walk = (0..20).map { point(it, it - 10) }
    val shared = walk.withoutPrivate(listOf(cabin))
    assertTrue(shared.none { cabin.contains(it.latitude, it.longitude) })
    assertEquals(16, shared.size)
    // Two pieces of 700 m, and no line through the zone.
    val summary = Tracks.summarize(shared)
    assertEquals(2, summary.legs.size)
    assertEquals(1400.0, summary.footMeters, 5.0)
  }

  @Test
  fun `cuts a line that only passes through`() {
    val drive = listOf(point(0, -8), point(1, 8), point(2, 16))
    val shared = drive.withoutPrivate(listOf(cabin))
    assertEquals(3, shared.size)
    assertEquals(800.0, Tracks.summarize(shared).let { it.footMeters + it.vehicleMeters }, 5.0)
    // 400 m to the side there is nothing to hide.
    val beside = listOf(point(0, -8, 5.0072), point(1, 8, 5.0072))
    assertEquals(1600.0, Tracks.summarize(beside.withoutPrivate(listOf(cabin))).vehicleMeters, 5.0)
  }

  @Test
  fun `other zones hide nothing`() {
    val walk = (0..20).map { point(it, it - 10) }
    assertSame(walk, walk.withoutPrivate(listOf(cabin.copy(isPrivate = false))))
  }
}
