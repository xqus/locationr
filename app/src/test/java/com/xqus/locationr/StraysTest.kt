package com.xqus.locationr

import com.xqus.locationr.track.Stays
import com.xqus.locationr.track.Strays
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.vault.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Made-up positions on the equator, by minutes and meters east. */
class StraysTest {
  private fun point(minutes: Double, east: Double, new: Boolean = false) =
      TrackPoint((minutes * 60_000).toLong(), 0.0, east / 111_195.0, 30f, Float.NaN, new)

  private fun points(vararg all: Pair<Double, Double>) = all.map { point(it.first, it.second) }

  private fun assertKept(points: List<TrackPoint>) = assertEquals(points, Strays.remove(points))

  /** Spikes that follow so closely that there is no stay between them. */
  private val spikes =
      points(0.0 to 0.0, 30.0 to 300.0, 31.0 to 10.0, 35.0 to 280.0, 36.0 to -20.0, 37.0 to 310.0, 39.0 to 0.0, 80.0 to 40.0)

  @Test
  fun `jumps out of a place and back are no walk`() {
    assertEquals(listOf(0.0, 10.0, -20.0, 0.0, 40.0), Strays.remove(spikes).map { Math.round(it.longitude * 111_195.0).toDouble() })
    val summary = Tracks.summarize(spikes, 0, 90 * 60_000L)
    assertEquals(0.0, summary.footMeters + summary.vehicleMeters, 0.1)
    assertEquals(1, summary.drifts.size)
    val raw = Tracks.summarizeSettled(Stays.settle(spikes))
    assertTrue("${raw.footMeters + raw.vehicleMeters}", raw.footMeters + raw.vehicleMeters > 500)
  }

  @Test
  fun `two bad positions in a row are strays too`() {
    val points = points(0.0 to 0.0, 30.0 to 300.0, 31.0 to 240.0, 32.0 to 5.0)
    assertEquals(listOf(points[0], points[3]), Strays.remove(points))
  }

  @Test
  fun `a short walk out and back stays`() {
    val out = List(5) { 30.0 + it to it * 75.0 }
    val back = List(4) { 35.0 + it to 225.0 - it * 75.0 }
    assertKept(points(0.0 to 0.0, *out.toTypedArray(), *back.toTypedArray(), 60.0 to 10.0))
  }

  @Test
  fun `a walk whose start was missed while the recorder rested stays`() {
    assertKept(points(0.0 to 0.0, 30.0 to 200.0, 31.0 to 280.0, 32.0 to 200.0, 33.0 to 120.0, 34.0 to 40.0))
  }

  @Test
  fun `a visit nearby stays, also when only two positions tell of it`() {
    assertKept(points(0.0 to 0.0, 30.0 to 300.0, 36.0 to 0.0, 60.0 to 5.0))
  }

  @Test
  fun `trips in Significant mode stay`() {
    assertKept(points(0.0 to 0.0, 30.0 to 520.0, 34.0 to 0.0, 60.0 to 5.0))
  }

  @Test
  fun `turning around in a car stays`() {
    val out = List(5) { it / 6.0 to it * 200.0 }
    val back = List(4) { (5 + it) / 6.0 to 600.0 - it * 200.0 }
    assertKept(points(*out.toTypedArray(), *back.toTypedArray()))
  }

  @Test
  fun `a pause in the recording ends the search`() {
    assertKept(listOf(point(0.0, 0.0), point(30.0, 300.0), point(31.0, 0.0, new = true), point(60.0, 0.0)))
  }

  @Test
  fun `the route goes through a stay without a gap`() {
    val points = points(0.0 to -900.0, 1.0 to -820.0, 6.0 to 0.0, 13.0 to 30.0, 60.0 to -25.0, 90.0 to 100.0, 91.0 to 180.0, 92.0 to 260.0)
    val summary = Tracks.summarize(points, 0, 93 * 60_000L)
    assertTrue(summary.drifts.isNotEmpty())
    summary.legs.zipWithNext { a, b -> assertEquals(a.points.last(), b.points.first()) }
    assertEquals(points.first().longitude, summary.legs.first().points.first().longitude, 0.0)
    assertEquals(points.last().longitude, summary.legs.last().points.last().longitude, 0.0)
  }
}
