package com.xqus.locationr

import com.xqus.locationr.track.HOUR
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.cutAt
import com.xqus.locationr.ui.Period
import com.xqus.locationr.ui.PickedDays
import com.xqus.locationr.vault.TrackPoint
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PeriodTest {
  private val today = LocalDate.of(2026, 3, 1)

  private fun date(text: String) = LocalDate.parse(text)

  private fun point(hour: Int, new: Boolean = false) =
      TrackPoint(hour * HOUR, 60.0, 5.0 + hour * 0.01, 10f, Float.NaN, new)

  @Test
  fun `periods count today`() {
    assertEquals(today to today, Period.Today.days(today))
    assertEquals(date("2026-02-28") to date("2026-02-28"), Period.Yesterday.days(today))
    assertEquals(date("2026-02-23") to today, Period.Week.days(today))
    assertEquals(date("2026-01-31") to today, Period.Days30.days(today))
    assertEquals(today to today, Period.Month.days(today))
    assertEquals(date("2026-01-01") to today, Period.Year.days(today))
    assertNull(Period.All.days(today))
  }

  @Test
  fun `a day has as many hours as the clock says`() {
    // Summer time begins.
    val (from, until) = PickedDays(date("2026-03-29"), date("2026-03-29")).millis(ZoneId.of("Europe/Oslo"))
    assertEquals(23 * HOUR, until - from)
  }

  @Test
  fun `short names leave out this year`() {
    fun short(first: String, last: String) = PickedDays(date(first), date(last)).formatShort(today)
    assertEquals("9 Feb", short("2026-02-09", "2026-02-09"))
    assertEquals("3–9 Feb", short("2026-02-03", "2026-02-09"))
    assertEquals("28 Jan–9 Feb", short("2026-01-28", "2026-02-09"))
    assertEquals("3–9 Dec 25", short("2025-12-03", "2025-12-09"))
    assertEquals("28 Dec 25–9 Jan 26", short("2025-12-28", "2026-01-09"))
  }

  @Test
  fun `the last position of a day holds until midnight`() {
    val points = listOf(point(1, new = true), point(20), point(30))
    points.cutAt(24 * HOUR, now = 40 * HOUR) { cut, held ->
      assertEquals(points.take(2), cut)
      assertEquals(24 * HOUR, held)
    }
    // The stay lasts until midnight and not until the next morning.
    val summary = points.cutAt(24 * HOUR, null) { cut, now -> Tracks.summarize(cut, 0, now) }
    assertEquals(4 * HOUR, summary.drifts.first { it.longitude > 5.1 }.millis)
  }

  @Test
  fun `nothing holds while the recorder is off`() {
    val points = listOf(point(1, new = true), point(20), point(30, new = true))
    points.cutAt(24 * HOUR, now = 40 * HOUR) { _, held -> assertNull(held) }
    points.cutAt(Long.MAX_VALUE, now = null) { cut, held ->
      assertEquals(points, cut)
      assertNull(held)
    }
    points.cutAt(48 * HOUR, now = 40 * HOUR) { _, held -> assertEquals(40 * HOUR, held) }
  }
}
