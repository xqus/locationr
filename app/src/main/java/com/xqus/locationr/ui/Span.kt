package com.xqus.locationr.ui

import com.xqus.locationr.R
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the timeline groups by. */
enum class Span(val label: Int, long: String, short: String) {
  Day(R.string.span_day, "EEEE d MMM yyyy", "EEE d MMM"),
  Month(R.string.span_month, "MMMM yyyy", "MMMM"),
  Year(R.string.span_year, "yyyy", "yyyy");

  private val long = DateTimeFormatter.ofPattern(long, Locale.ENGLISH)
  private val short = DateTimeFormatter.ofPattern(short, Locale.ENGLISH)

  /** What it is made up of, or null for a day. */
  val part: Span?
    get() =
        when (this) {
          Day -> null
          Month -> Day
          Year -> Month
        }

  fun start(date: LocalDate): LocalDate =
      when (this) {
        Day -> date
        Month -> date.withDayOfMonth(1)
        Year -> date.withDayOfYear(1)
      }

  fun next(start: LocalDate): LocalDate = move(start, 1)

  fun previous(start: LocalDate): LocalDate = move(start, -1)

  /** The first day of each part. */
  fun parts(start: LocalDate): List<LocalDate> {
    val part = part ?: return emptyList()
    return generateSequence(start, part::next).takeWhile { it < next(start) }.toList()
  }

  fun format(start: LocalDate): String = long.format(start)

  fun formatShort(start: LocalDate): String = short.format(start)

  private fun move(start: LocalDate, by: Long) =
      when (this) {
        Day -> start.plusDays(by)
        Month -> start.plusMonths(by)
        Year -> start.plusYears(by)
      }
}
