package com.xqus.locationr.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FriendPinsTest {
  @Test
  fun `the color follows the name`() {
    assertEquals(friendColor("Kari"), friendColor(" kari "))
    // Fixed, so that a friend keeps the color in the next version too.
    assertEquals(Color(0xFF6B2437), friendColor("Kari"))
    val colors = ('a'..'z').map { friendColor("$it") }.toSet()
    assertEquals(8, colors.size)
    assertTrue(colors.none { it == Kit.trail || it == Kit.voyage })
  }

  @Test
  fun `the letter is the first one of the name`() {
    assertEquals("K", initial("kari"))
    assertEquals("Å", initial("  åse"))
    assertEquals("🦊", initial("🦊 fox"))
    assertEquals("?", initial(" "))
  }
}
