package org.owntracks.android.services

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Test

class StillnessTest {
  /** Test positions lie on one meridian, and "latitude" is simply meters. */
  private val stillness = Stillness(300_000L) { a, b -> abs(a.latitude - b.latitude).toFloat() }

  private fun secondsAfter(seconds: Int, meters: Double) =
      stillness.after(Fix(1_000_000 + seconds * 1000L, meters, 0.0, 10f, "gps")) / 1000

  @Test
  fun `a jump and back does not start the wait again`() {
    assertEquals(300, secondsAfter(0, 0.0))
    assertEquals(300, secondsAfter(120, 300.0))
    assertEquals(120, secondsAfter(180, 20.0))
    // Another one, when the phone would have rested long ago.
    assertEquals(300, secondsAfter(400, 280.0))
    assertEquals(0, secondsAfter(460, 0.0))
  }

  @Test
  fun `every step of a walk starts it again, also on the way back`() {
    for (i in 0..5) assertEquals(300, secondsAfter(i * 60, i * 80.0))
    for (i in 6..10) assertEquals(300, secondsAfter(i * 60, (10 - i) * 80.0))
  }

  @Test
  fun `going somewhere else starts it again`() {
    secondsAfter(0, 0.0)
    assertEquals(300, secondsAfter(60, 500.0))
    assertEquals(300, secondsAfter(120, 1_000.0))
    assertEquals(300, secondsAfter(180, 1_010.0))
  }

  @Test
  fun `a visit of some minutes was real`() {
    secondsAfter(0, 0.0)
    secondsAfter(60, 300.0)
    assertEquals(300, secondsAfter(400, 0.0))
  }
}
