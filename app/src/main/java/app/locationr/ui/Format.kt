package app.locationr.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Numbers, dates and times the way the design kit writes them. */
object Format {
  private val day = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
  private val longDay = DateTimeFormatter.ofPattern("EEEE d MMM yyyy", Locale.ENGLISH)
  private val time = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

  fun date(millis: Long): String = day.format(local(millis))

  fun longDate(date: LocalDate): String = longDay.format(date)

  fun time(millis: Long): String = time.format(local(millis))

  /** "37 min", "1 h 04 min". */
  fun duration(millis: Long): String {
    val minutes = millis / 60_000
    return if (minutes < 60) "$minutes min" else String.format(Locale.ROOT, "%d h %02d min", minutes / 60, minutes % 60)
  }

  /** One decimal while it is small, and never "0%" for something that was visited. */
  fun percent(value: Double): String =
      when {
        value <= 0 -> "0%"
        value < 0.1 -> "<0.1%"
        value < 10 -> String.format(Locale.ROOT, "%.1f%%", value)
        // Almost all of it is not all of it.
        value < 100 -> "${value.roundToInt().coerceAtMost(99)}%"
        else -> "100%"
      }

  /** "4 381", with a space that does not break. */
  fun count(value: Int): String = String.format(Locale.ROOT, "%,d", value).replace(',', '\u00a0')

  /** 0 never, then the four shades of the kit. */
  fun level(percent: Double): Int =
      when {
        percent <= 0 -> 0
        percent < 1 -> 1
        percent < 5 -> 2
        percent < 20 -> 3
        else -> 4
      }

  private fun local(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
}
