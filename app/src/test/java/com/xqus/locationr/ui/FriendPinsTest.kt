package com.xqus.locationr.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FriendPinsTest {
  @Test
  fun `the color follows the name`() {
    assertEquals(friendColor("Kari"), friendColor(" kari "))
    // Fixed, so that a friend keeps the color in the next version too.
    assertEquals(Kit.trail, friendColor("Kari"))
    assertTrue(('a'..'z').map { friendColor("$it") }.toSet().size == 8)
  }

  @Test
  fun `the letter is the first one of the name`() {
    assertEquals("K", initial("kari"))
    assertEquals("Å", initial("  åse"))
    assertEquals("🦊", initial("🦊 fox"))
    assertEquals("?", initial(" "))
  }
}
