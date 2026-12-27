package com.xqus.locationr.export

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class PeriodTest {
  private val today = LocalDate.of(2026, 12, 27)
  private val oslo = ZoneId.of("Europe/Oslo")

  @Test
  fun `a period starts at midnight where the user is`() {
    assertEquals(Instant.parse("2026-11-30T23:00:00Z").toEpochMilli(), Period.Month.start(today, oslo))
    assertEquals(Instant.parse("2025-12-31T23:00:00Z").toEpochMilli(), Period.Year.start(today, oslo))
    assertEquals(Long.MIN_VALUE, Period.Everything.start(today, oslo))
  }

  @Test
  fun `the file is named after its period`() {
    assertEquals("locationr-2026-12.gpx", Period.Month.fileName(today))
    assertEquals("locationr-2026.gpx", Period.Year.fileName(today))
    assertEquals("locationr-everything-2026-12-27.gpx", Period.Everything.fileName(today))
  }
}
