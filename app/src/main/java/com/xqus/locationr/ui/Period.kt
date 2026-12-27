package com.xqus.locationr.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.xqus.locationr.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Some whole days. */
interface DaySpan {
  /** The first day and the last one, or null for everything. */
  val days: Pair<LocalDate, LocalDate>?

  /** From the first moment until just after the last. */
  fun millis(zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> {
    val (first, last) = days ?: return Long.MIN_VALUE to Long.MAX_VALUE
    return first.atStartOfDay(zone).toInstant().toEpochMilli() to
        last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
  }
}

/** Days that the user picked in a calendar, for the map or for a card. */
data class PickedDays(val first: LocalDate, val last: LocalDate) : MapPeriod, CardPeriod {
  override val days
    get() = first to last

  /** "9 Dec 2026", "3 to 9 Dec 2026", "28 Nov to 9 Dec 2026". */
  fun format(): String {
    val end = last.with("d MMM yyyy")
    return when {
      first == last -> end
      first.year != last.year -> "${first.with("d MMM yyyy")} to $end"
      first.month != last.month -> "${first.with("d MMM")} to $end"
      else -> "${first.dayOfMonth} to $end"
    }
  }

  /** "9 Dec", "3–9 Dec", "28 Nov–9 Dec", and with the year only if it is not [today]'s. */
  fun formatShort(today: LocalDate = LocalDate.now()): String {
    val end = last.with(if (last.year == today.year && first.year == last.year) "d MMM" else "d MMM yy")
    return when {
      first == last -> end
      first.year != last.year -> "${first.with("d MMM yy")}–$end"
      first.month != last.month -> "${first.with("d MMM")}–$end"
      else -> "${first.dayOfMonth}–$end"
    }
  }

  private fun LocalDate.with(pattern: String) = DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).format(this)
}

/** What the map shows. */
sealed interface MapPeriod : DaySpan

/** The ones that move along with the days. */
enum class Period(val label: Int) : MapPeriod {
  Today(R.string.today),
  Yesterday(R.string.yesterday),
  Week(R.string.week),
  Days30(R.string.days_30),
  Month(R.string.this_month),
  Year(R.string.this_year),
  All(R.string.all_time);

  override val days: Pair<LocalDate, LocalDate>?
    get() = days(LocalDate.now())

  fun days(today: LocalDate): Pair<LocalDate, LocalDate>? =
      when (this) {
        Today -> today to today
        Yesterday -> today.minusDays(1).let { it to it }
        Week -> today.minusDays(6) to today
        Days30 -> today.minusDays(29) to today
        Month -> today.withDayOfMonth(1) to today
        Year -> today.withDayOfYear(1) to today
        All -> null
      }
}

@Composable
fun MapPeriod.label(): String =
    when (this) {
      is Period -> stringResource(label)
      is PickedDays -> formatShort()
    }

@OptIn(ExperimentalMaterial3Api::class)
/** Lets the user pick a first and a last day. */
@Composable
fun DaysDialog(days: PickedDays?, onDismiss: () -> Unit, onPick: (PickedDays) -> Unit) {
  // The picker counts days in UTC, wherever the phone is.
  fun LocalDate.toPicker() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
  fun Long.toDate() = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
  val today = LocalDate.now()
  val state =
      rememberDateRangePickerState(
          initialSelectedStartDateMillis = days?.first?.toPicker(),
          initialSelectedEndDateMillis = days?.last?.toPicker(),
          yearRange = 2000..today.year,
          selectableDates =
              object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis.toDate() <= today
              },
      )
  DatePickerDialog(
      onDismiss,
      confirmButton = {
        TextButton(
            {
              val first = state.selectedStartDateMillis?.toDate() ?: return@TextButton
              // One tap is one day.
              onPick(PickedDays(first, state.selectedEndDateMillis?.toDate() ?: first))
            },
            enabled = state.selectedStartDateMillis != null,
        ) {
          // The text keeps the button's color, which is pale until a day is picked.
          Text(stringResource(R.string.use_dates), style = Kit.label.copy(color = Color.Unspecified))
        }
      },
      dismissButton = {
        TextButton(onDismiss) { Text(stringResource(R.string.cancel), style = Kit.label, color = Kit.trail) }
      },
  ) {
    DateRangePicker(
        state,
        Modifier.weight(1f),
        title = {
          Text(stringResource(R.string.choose_dates), Modifier.padding(24.dp, 16.dp, 24.dp, 0.dp), style = Kit.label)
        },
    )
  }
}
