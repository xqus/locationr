package com.xqus.locationr.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SharingLeftTest {
  @Test
  fun `the bar goes from full to empty`() {
    assertEquals(1f, shareLeft(1_000, 5_000, 1_000), 0f)
    assertEquals(0.5f, shareLeft(1_000, 5_000, 3_000), 0f)
    assertEquals(0f, shareLeft(1_000, 5_000, 6_000), 0f)
    // The clocks of two phones differ a little.
    assertEquals(1f, shareLeft(1_000, 5_000, 500), 0f)
  }

  @Test
  fun `time left is rounded up`() {
    assertEquals("1 min", Format.timeLeft(500))
    assertEquals("59 min", Format.timeLeft(59 * 60_000L))
    assertEquals("1 h", Format.timeLeft(59 * 60_000L + 1))
    assertEquals("2 h 40 min", Format.timeLeft(160 * 60_000L))
  }
}
