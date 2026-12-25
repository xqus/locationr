package com.xqus.locationr.ui

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class SpanTest {
  private val date = LocalDate.of(2028, 2, 29)

  @Test
  fun `a month is made of its days`() {
    val start = Span.Month.start(date)
    assertEquals(LocalDate.of(2028, 2, 1), start)
    assertEquals(29, Span.Month.parts(start).size)
    assertEquals(date, Span.Month.parts(start).last())
    assertEquals("February 2028", Span.Month.format(start))
  }

  @Test
  fun `a year is made of its months`() {
    val start = Span.Year.start(date)
    assertEquals(12, Span.Year.parts(start).size)
    assertEquals(LocalDate.of(2028, 12, 1), Span.Year.parts(start).last())
    assertEquals(LocalDate.of(2027, 1, 1), Span.Year.previous(start))
  }

  @Test
  fun `a day has no parts`() {
    assertEquals(emptyList<LocalDate>(), Span.Day.parts(date))
    assertEquals(LocalDate.of(2028, 3, 1), Span.Day.next(date))
  }
}
