package com.xqus.locationr.export

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NeedsBackupTest {
  private val now = 1_798_000_000_000
  private val day = 24 * 60 * 60_000L

  @Test
  fun `a reminder comes after 14 days`() {
    assertFalse(needsBackup(now, now))
    assertFalse(needsBackup(now - 14 * day + 1, now))
    assertTrue(needsBackup(now - 14 * day, now))
  }

  @Test
  fun `a reminder comes when there never was a backup`() = assertTrue(needsBackup(0, now))

  @Test
  fun `a clock that was set back brings no reminder`() = assertFalse(needsBackup(now + day, now))
}
