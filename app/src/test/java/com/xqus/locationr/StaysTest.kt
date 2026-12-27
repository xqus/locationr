package com.xqus.locationr

import com.xqus.locationr.track.HOUR
import com.xqus.locationr.track.Insights
import com.xqus.locationr.track.Spot
import com.xqus.locationr.track.Stay
import com.xqus.locationr.track.Stays
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.distanceMeters
import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Zone
import java.time.ZoneOffset
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Made-up positions around a place on the equator, in meters east and north of it. */
class StaysTest {
  private val minute = 60_000L

  private fun point(minutes: Double, east: Double, north: Double = 0.0, accuracy: Float = 15f, new: Boolean = false) =
      TrackPoint((minutes * minute).toLong(), north / PER_DEGREE, east / PER_DEGREE, accuracy, Float.NaN, new)

  private fun away(stay: Stay) = distanceMeters(0.0, 0.0, stay.latitude, stay.longitude)

  private fun stays(points: List<TrackPoint>, hours: Int = 18) = Stays.find(points, hours * HOUR).map { it.stay }

  @Test
  fun `the way in does not pull a stay`() {
    val arriving = List(8) { point(it * 1.0, -115.0 + it * 15) } + point(8.0, 0.0)
    val stay = stays(arriving).single()
    assertTrue("${away(stay)} m", away(stay) < 3)
  }

  @Test
  fun `inaccurate positions do not pull a stay`() {
    val points =
        listOf(point(0.0, -90.0, 40.0, accuracy = 95f), point(180.0, 4.0, 0.0), point(300.0, -85.0, 30.0, accuracy = 80f), point(390.0, 0.0, 3.0))
    val stay = stays(points).single()
    assertTrue("${away(stay)} m", away(stay) < 10)
  }

  @Test
  fun `a short stop next door does not decide where a stay is`() {
    // Twelve minutes 100 m away, then home, with a position between them that is too far off to belong.
    val points = listOf(point(0.0, -100.0), point(12.0, 60.0), point(14.0, 0.0), point(300.0, 2.0))
    val longest = stays(points).maxBy { it.millis }
    assertTrue("${away(longest)} m", away(longest) < 5)
    val summary = Tracks.summarize(points, 0, 18 * HOUR)
    val drift = summary.drifts.first()
    assertTrue(distanceMeters(0.0, 0.0, drift.latitude, drift.longitude) < 5)
    assertEquals(18 * HOUR, summary.drifts.sumOf { it.millis })
  }

  @Test
  fun `noise around a phone at rest evens out`() {
    val random = Random(7)
    val points = List(200) { point(it * 5.0, random.nextDouble(-55.0, 55.0), random.nextDouble(-55.0, 55.0), 40f) }
    stays(points).forEach { assertTrue("${away(it)} m", away(it) < 25) }
  }

  @Test
  fun `positions without an accuracy or at one time do no harm`() {
    val points = listOf(point(0.0, 0.0, accuracy = Float.NaN), point(0.0, 1.0, accuracy = 0f), point(1.0, 0.0))
    assertTrue(away(stays(points).single()) < 2)
  }

  @Test
  fun `zones made from a stay move with it, and others stay`() {
    val points = List(8) { point(it * 1.0, -115.0 + it * 15) } + point(8.0, 0.0) + point(600.0, 4_000.0)
    val average = points.take(9).map { it.longitude }.average()
    val stay = stays(points).first()
    val home = Spot(stay.latitude, stay.longitude, listOf(stay), ZoneOffset.UTC)
    val insights =
        Insights(listOf(stay), home, null, listOf(home), emptyMap(), emptySet(), emptySet(), emptyMap(), emptyMap())
    val made = Zone("Home", 0.0, average, 100, isPrivate = true)
    val placed = Zone("Garden", 0.0, average + 20 / PER_DEGREE, 100, isPrivate = true)

    val moved = Stays.moveZones(listOf(made, placed), points, insights).single()
    assertEquals(made.copy(latitude = stay.latitude, longitude = stay.longitude), moved)
    assertEquals(emptyList<Zone>(), Stays.moveZones(listOf(moved, placed), points, insights))
  }

  private companion object {
    const val PER_DEGREE = 111_195.0
  }
}
