package org.owntracks.android.services

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaceTest {
  /** Test positions lie on one meridian, and "latitude" is simply meters. */
  private val pace = Pace { a, b -> abs(a.latitude - b.latitude).toFloat() }

  private fun follow(
      seconds: Int,
      meters: Double,
      speedKmh: Double? = null,
      accuracy: Float = 10f,
      mode: MonitoringMode = MonitoringMode.Everyday,
  ) = pace.follow(Fix(1_000_000 + seconds * 1000L, meters, 0.0, accuracy, "gps", speedKmh), mode)

  @Test
  fun `a drive is fast from its first fix with a speed until two minutes after it`() {
    assertFalse(follow(0, 0.0, 0.0))
    assertTrue(follow(60, 600.0, 50.0))
    assertTrue(pace.isFast)
    // A red light.
    assertFalse(follow(70, 700.0, 0.0))
    assertFalse(follow(130, 700.0, 0.0))
    assertFalse(follow(140, 800.0, 40.0))
    assertTrue(pace.isFast)
    assertFalse(follow(250, 900.0, 5.0))
    assertTrue(follow(260, 910.0, 5.0))
    assertFalse(pace.isFast)
  }

  @Test
  fun `without a measured speed it is worked out from the way`() {
    follow(0, 0.0)
    assertTrue(follow(60, 800.0))
  }

  @Test
  fun `walking and poor positions are not fast`() {
    follow(0, 0.0)
    follow(60, 90.0, 5.4)
    follow(70, 900.0, accuracy = 800f)
    assertFalse(pace.isFast)
  }

  @Test
  fun `it ends also if no fix comes`() {
    follow(0, 0.0, 80.0)
    assertFalse(pace.rest(1_000_000 + 60_000L))
    assertTrue(pace.rest(1_000_000 + 300_000L))
  }

  @Test
  fun `move mode needs no help`() {
    assertFalse(follow(0, 0.0, 100.0, mode = MonitoringMode.Move))
    assertEquals(false, pace.isFast)
  }
}
