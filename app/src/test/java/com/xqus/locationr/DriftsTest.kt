package com.xqus.locationr

import com.xqus.locationr.track.Drift
import com.xqus.locationr.track.Drifts
import com.xqus.locationr.track.HeatSpot
import com.xqus.locationr.track.Leg
import com.xqus.locationr.track.Stays
import com.xqus.locationr.track.Travel
import com.xqus.locationr.track.distanceMeters
import com.xqus.locationr.vault.TrackPoint
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DriftsTest {
  private val minute = 60_000L
  private val drift = Drift(60.0, 5.0, 130 * minute, listOf(HeatSpot(60.0, 5.0, 1.0, 1.0)))

  private fun leg(vararg latitudes: Double) =
      Leg(Travel.Foot, latitudes.mapIndexed { i, it -> TrackPoint(i * minute, it, 5.0, 5f, Float.NaN, false) })

  /** East and north in meters. */
  private fun point(minutes: Int, east: Double, north: Double, isNew: Boolean = false) =
      TrackPoint(minutes * minute, north / PER_DEGREE, east / PER_DEGREE, 20f, Float.NaN, isNew)

  private fun drifts(points: List<TrackPoint>, from: Long = 0) = Drifts.of(points, Stays.find(points, null), from)

  private fun radius(parts: List<Leg>, latitude: Double) =
      parts[0].points.last().let { distanceMeters(it.latitude, it.longitude, latitude, 5.0) }

  @Test
  fun `a line through a stay becomes two that end at its edge`() {
    val parts = Drifts.cut(listOf(leg(59.99, 60.0, 60.01)), listOf(drift), 0.1)
    assertEquals(2, parts.size)
    assertTrue("${radius(parts, 60.0)} m", radius(parts, 60.0) in 45.0..60.0)
    val start = parts[1].points.first()
    assertEquals(radius(parts, 60.0), distanceMeters(start.latitude, start.longitude, 60.0, 5.0), 0.5)
  }

  @Test
  fun `seen from afar the edge is where the smallest spot ends`() {
    val parts = Drifts.cut(listOf(leg(59.9, 60.1)), listOf(drift), 100.0)
    // 100 m per dp at the equator is 50 m at 60 degrees north.
    assertEquals(Drifts.LEAST_SPOT_DP * 0.85 * 50, radius(parts, 60.0), 1.0)
  }

  @Test
  fun `lines inside vanish and lines elsewhere stay`() {
    assertTrue(Drifts.cut(listOf(leg(60.0, 60.0001)), listOf(drift), 0.1).isEmpty())
    val away = leg(60.1, 60.2, 60.3)
    assertEquals(listOf(away), Drifts.cut(listOf(away), listOf(drift), 0.1))
  }

  @Test
  fun `adds up the stays in one place within the period`() {
    val points =
        listOf(point(0, 0.0, 0.0), point(60, 5_000.0, 0.0, true), point(80, 5_000.0, 0.0), point(100, 20.0, 0.0, true), point(200, 0.0, 0.0))
    val early = listOf(point(-60, 0.0, 0.0), point(-30, 0.0, 0.0)) + points
    assertEquals(listOf(100 * minute, 20 * minute), drifts(points).map { it.millis })
    assertEquals(listOf(115 * minute, 20 * minute), drifts(early, from = -15 * minute).map { it.millis })
  }

  @Test
  fun `covers the ground and is hottest where the time went`() {
    // A night in one place, with positions all around it.
    val around = List(12) { point(it * 2, 45 * cos(it * 2.4), 45 * sin(it * 2.4)) }
    val drift = drifts(around + point(24, 0.0, 0.0) + point(600, 2.0, 0.0)).single()
    val hottest = drift.spots.maxBy { it.heat }
    assertEquals(1.0, hottest.heat, 1e-9)
    assertTrue(distanceMeters(0.0, 0.0, hottest.latitude, hottest.longitude) < 15)
    val edge = drift.spots.filter { distanceMeters(0.0, 0.0, it.latitude, it.longitude) > 35 }
    assertTrue(edge.size >= 8)
    assertTrue(edge.all { it.heat in Drifts.LEAST_HEAT..0.7 })
  }

  @Test
  fun `a stray position among many can't be seen`() {
    val still = List(60) { point(it * 2, (it % 7) * 3.0, (it % 5) * 3.0) }
    val drift = drifts(still.take(30) + point(60, 118.0, 0.0) + still.drop(31)).single()
    val stray = drift.spots.maxBy { it.longitude }
    assertTrue("${stray.heat}", stray.heat < Drifts.LEAST_HEAT)
  }

  @Test
  fun `one position is one spot`() {
    val drift = drifts(listOf(point(0, 0.0, 0.0), point(60, 900.0, 0.0))).single()
    assertEquals(listOf(1.0), drift.spots.map { it.heat })
  }

  private companion object {
    const val PER_DEGREE = 111_195.0
  }
}
