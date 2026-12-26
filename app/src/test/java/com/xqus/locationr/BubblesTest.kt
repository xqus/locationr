package com.xqus.locationr

import com.xqus.locationr.track.Bubble
import com.xqus.locationr.track.Bubbles
import com.xqus.locationr.track.Leg
import com.xqus.locationr.track.Stay
import com.xqus.locationr.track.Travel
import com.xqus.locationr.track.distanceMeters
import com.xqus.locationr.vault.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BubblesTest {
  private val minute = 60_000L

  /** As long as the longer stay in the design. */
  private val bubble = Bubble(60.0, 5.0, 130 * minute)
  private val radius = bubble.radiusDp

  private fun leg(vararg latitudes: Double) =
      Leg(Travel.Foot, latitudes.mapIndexed { i, it -> TrackPoint(i * minute, it, 5.0, 5f, Float.NaN, false) })

  @Test
  fun `grows with the time as in the design`() {
    assertEquals(34.0, radius, 0.5)
    assertEquals(18.0, bubble.copy(millis = 35 * minute).radiusDp, 0.5)
    assertEquals(Bubble.MAX_DP, bubble.copy(millis = 6000 * minute).radiusDp, 0.0)
  }

  @Test
  fun `a line through a bubble becomes two that end at its edge`() {
    val parts = Bubbles.cut(listOf(leg(59.99, 60.0, 60.01)), listOf(bubble), 2.0)
    assertEquals(2, parts.size)
    // 2 m per dp at the equator is 1 m at 60 degrees north.
    val end = parts[0].points.last()
    assertEquals(radius, distanceMeters(end.latitude, end.longitude, 60.0, 5.0), 0.5)
    val start = parts[1].points.first()
    assertEquals(radius, distanceMeters(start.latitude, start.longitude, 60.0, 5.0), 0.5)
  }

  @Test
  fun `one long step over a bubble is cut as well`() {
    assertEquals(2, Bubbles.cut(listOf(leg(59.9, 60.1)), listOf(bubble), 2.0).size)
  }

  @Test
  fun `lines inside vanish and lines elsewhere stay`() {
    assertTrue(Bubbles.cut(listOf(leg(60.0, 60.0001)), listOf(bubble), 2.0).isEmpty())
    val away = leg(60.1, 60.2, 60.3)
    assertEquals(listOf(away), Bubbles.cut(listOf(away), listOf(bubble), 2.0))
  }

  @Test
  fun `overlapping bubbles hide the line between them`() {
    val next = bubble.copy(latitude = 60.0004)
    val parts = Bubbles.cut(listOf(leg(59.99, 60.01)), listOf(bubble, next), 2.0)
    assertEquals(2, parts.size)
    assertEquals(60.0004 + radius / 111_195, parts[1].points.first().latitude, 1e-5)
  }

  @Test
  fun `adds up the stays in one place within the period`() {
    val stays =
        listOf(
            Stay(60.0, 5.0, 0, 60 * minute),
            Stay(61.0, 5.0, 70 * minute, 90 * minute),
            Stay(60.0002, 5.0, 100 * minute, 200 * minute),
        )
    assertEquals(listOf(130 * minute, 20 * minute), Bubbles.of(stays, from = 30 * minute).map { it.millis })
  }
}
