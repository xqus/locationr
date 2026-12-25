package app.locationr.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.locationr.R
import app.locationr.geo.Geo
import app.locationr.track.Insights
import app.locationr.track.Spot
import app.locationr.track.Stay
import app.locationr.track.Summary
import app.locationr.track.Tracks
import app.locationr.track.distanceMeters
import app.locationr.vault.Post
import java.time.LocalDate
import java.time.ZoneId

/** Something that happened on a day, in the order it happened. */
private sealed interface Event {
  val time: Long

  class Stayed(val stay: Stay, val name: String, val isPrivate: Boolean) : Event {
    override val time = stay.start
  }

  class Scanned(val post: Post) : Event {
    override val time = post.timeMillis
  }

  class Reached(val name: String, val height: Int, override val time: Long) : Event
}

private class Day(val title: String?, val summary: Summary, val events: List<Event>)

@Composable
fun TimelineScreen(history: History) = Page {
  val today = LocalDate.now()
  var date by remember { mutableStateOf(today) }
  val zone = ZoneId.systemDefault()
  val geo = history.geo
  val insights = history.insights
  val homeName = stringResource(R.string.home)
  val workName = stringResource(R.string.work)
  val unnamed = stringResource(R.string.unnamed_place)

  Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    RoundButton(R.drawable.ic_back, stringResource(R.string.previous_day)) { date = date.minusDays(1) }
    Text(if (date == today) stringResource(R.string.today) else Format.longDate(date), style = Kit.label)
    if (date < today) {
      RoundButton(R.drawable.ic_chevron, stringResource(R.string.next_day)) { date = date.plusDays(1) }
    } else {
      Box(Modifier.height(48.dp))
    }
  }

  if (geo == null || insights == null) {
    Headline(stringResource(R.string.tab_timeline))
    EmptyNote(stringResource(R.string.working))
    return@Page
  }

  val day =
      remember(date, insights, history.points, history.posts) {
        val from = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        day(history, geo, insights, from, to, homeName, workName, unnamed)
      }

  Headline(day.title ?: stringResource(R.string.nothing_this_day))
  if (day.events.isEmpty() && day.summary.points.isEmpty()) {
    EmptyNote(stringResource(R.string.timeline_empty))
    return@Page
  }

  val content =
      remember(day) {
        MapContent(
            legs = day.summary.legs,
            markers =
                day.events.mapNotNull {
                  when (it) {
                    is Event.Stayed -> Marker(it.stay.latitude, it.stay.longitude, Marker.Kind.Stay, it.name)
                    is Event.Scanned ->
                        if (it.post.hasPosition) {
                          Marker(it.post.latitude, it.post.longitude, Marker.Kind.Post, it.post.label)
                        } else null
                    is Event.Reached -> null
                  }
                },
            fit =
                day.summary.points.map { it.latitude to it.longitude }.ifEmpty {
                  day.events.filterIsInstance<Event.Stayed>().map { it.stay.latitude to it.stay.longitude }
                },
        )
      }
  val shape = RoundedCornerShape(20.dp)
  TrackMap(
      content,
      ready = true,
      insets = MapInsets(40.dp, 32.dp, 40.dp),
      modifier = Modifier.fillMaxWidth().height(230.dp).clip(shape).border(1.dp, Kit.line, shape),
      fitKey = date,
      isInteractive = false,
  )
  Text(stringResource(R.string.map_credit), style = Kit.caption)

  Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
    val stays = day.events.filterIsInstance<Event.Stayed>()
    StatTile(
        stringResource(R.string.places),
        "${stays.distinctBy { it.name }.size}",
        R.drawable.ic_pin,
        Tone.Voyage,
        Modifier.weight(1f),
        stringResource(R.string.places_hint),
    )
    StatTile(
        stringResource(R.string.moved),
        Tracks.formatDistance(day.summary.footMeters + day.summary.vehicleMeters),
        R.drawable.ic_route,
        Tone.Trail,
        Modifier.weight(1f),
        stringResource(R.string.on_foot_detail, Tracks.formatDistance(day.summary.footMeters)),
    )
  }

  if (day.events.isEmpty()) {
    EmptyNote(stringResource(R.string.no_stops))
  } else {
    KitCard {
      day.events.forEachIndexed { i, event ->
        if (i > 0) RowDivider()
        EventRow(event, date, zone)
      }
    }
  }
}

@Composable
private fun EventRow(event: Event, date: LocalDate, zone: ZoneId) =
    when (event) {
      is Event.Stayed -> {
        val dayStart = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val startsHere = event.stay.start >= dayStart
        val endsHere = !event.stay.isOngoing && event.stay.end < dayEnd
        val times =
            when {
              startsHere && endsHere ->
                  stringResource(R.string.from_to, Format.time(event.stay.start), Format.time(event.stay.end))
              startsHere -> stringResource(R.string.since, Format.time(event.stay.start))
              endsHere -> stringResource(R.string.until, Format.time(event.stay.end))
              else -> stringResource(R.string.all_day)
            }
        PlaceRow(
            event.name,
            if (event.isPrivate) R.drawable.ic_lock else R.drawable.ic_pin,
            Tone.Voyage,
            if (event.isPrivate) "$times. " + stringResource(R.string.hidden_from_cards) else times,
            Format.duration(minOf(event.stay.end, dayEnd) - maxOf(event.stay.start, dayStart)),
        )
      }
      is Event.Scanned ->
          PlaceRow(
              event.post.label,
              R.drawable.ic_post,
              Tone.Trail,
              stringResource(R.string.post_found),
              Format.time(event.time),
          )
      is Event.Reached ->
          PlaceRow(
              event.name,
              R.drawable.ic_peak,
              Tone.Summit,
              stringResource(R.string.reached_height, event.height),
              Format.time(event.time),
          )
    }

private fun day(
    history: History,
    geo: Geo,
    insights: Insights,
    from: Long,
    to: Long,
    homeName: String,
    workName: String,
    unnamed: String,
): Day {
  val summary = Tracks.summarize(history.points.filter { it.timeMillis in from until to })
  val stays =
      insights.stays
          .filter { it.start < to && it.end > from }
          .map { stay ->
            fun isAt(spot: Spot?) =
                spot != null && distanceMeters(spot.latitude, spot.longitude, stay.latitude, stay.longitude) < 200
            val peak = insights.peaks.keys.firstOrNull {
              distanceMeters(geo.peaks[it].latitude, geo.peaks[it].longitude, stay.latitude, stay.longitude) < 200
            }
            val name =
                when {
                  isAt(insights.home) -> homeName
                  isAt(insights.work) -> workName
                  // Someone who stops at a summit is at the summit, not in the nearest village.
                  peak != null -> geo.peaks[peak].name
                  else -> geo.nameOf(stay.latitude, stay.longitude) ?: unnamed
                }
            Event.Stayed(stay, name, insights.isPrivate(stay.latitude, stay.longitude))
          }
  val posts = history.posts.filter { it.timeMillis in from until to }.map { Event.Scanned(it) }
  val peaks =
      insights.peaks
          .filterValues { it in from until to }
          .map { (index, time) -> Event.Reached(geo.peaks[index].name, geo.peaks[index].height, time) }

  // The city where most of the day was spent, or else the country region.
  val positions =
      insights.stays
          .filter { it.start < to && it.end > from }
          .map { Triple(it.latitude, it.longitude, minOf(it.end, to) - maxOf(it.start, from)) }
          .ifEmpty { summary.points.map { Triple(it.latitude, it.longitude, 1L) } }
  val title =
      positions
          .groupBy { (latitude, longitude) ->
            geo.cityAt(latitude, longitude)?.let { geo.cities[it].name }
                ?: geo.where(latitude, longitude)?.let { at ->
                  at.kommune?.let { geo.kommuner[it].name } ?: geo.regions[at.region].name
                }
          }
          .maxByOrNull { (_, group) -> group.sumOf { it.third } }
          ?.key
  return Day(title ?: unnamed.takeIf { positions.isNotEmpty() }, summary, (stays + posts + peaks).sortedBy { it.time })
}
