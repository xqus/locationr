package com.xqus.locationr.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.xqus.locationr.R
import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Kind
import com.xqus.locationr.track.Insights
import com.xqus.locationr.track.Spot
import com.xqus.locationr.track.Stay
import com.xqus.locationr.track.Summary
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.at
import com.xqus.locationr.track.Visits
import com.xqus.locationr.track.distanceMeters
import com.xqus.locationr.vault.Post
import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Zone
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Something that happened on a day, in the order it happened. */
private sealed interface Event {
  val time: Long

  class Stayed(val stay: Stay, val name: String, val isPrivate: Boolean) : Event {
    override val time = stay.start
  }

  class Scanned(val post: Post) : Event {
    override val time = post.timeMillis
  }

  class Reached(val name: String, val height: Int?, override val time: Long) : Event
}

/** What happened in one [span] from [start], and in each day or month of it. */
private class Chapter(
    val span: Span,
    val start: LocalDate,
    /** Towns and regions, the one with the most time first. */
    val towns: List<String>,
    val summary: Summary,
    val events: List<Event>,
    val parts: List<Chapter>,
) {
  val isEmpty
    get() = events.isEmpty() && summary.points.isEmpty()

  val stays
    get() = events.filterIsInstance<Event.Stayed>()

  val placeCount
    get() = stays.distinctBy { it.name }.size

  val meters
    get() = summary.footMeters + summary.vehicleMeters
}

private class Names(val home: String, val work: String, val unnamed: String)

/** @param day to be shown first, instead of today */
@Composable
fun TimelineScreen(history: History, day: LocalDate? = null) = Page {
  val today = LocalDate.now()
  var span by remember { mutableStateOf(Span.Day) }
  var date by remember { mutableStateOf(day ?: today) }
  val zone = ZoneId.systemDefault()
  val geo = history.geo
  val insights = history.insights
  val visits = history.visits
  val zones = history.zones
  var openZone by remember { mutableStateOf<Zone?>(null) }
  openZone?.let { ZoneSheet(history, it) { openZone = null } }
  val names =
      Names(stringResource(R.string.home), stringResource(R.string.work), stringResource(R.string.unnamed_place))
  val start = span.start(date)
  val isLatest = start == span.start(today)

  Segmented(Span.entries.map { it to stringResource(it.label) }, span) { span = it }
  Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    RoundButton(R.drawable.ic_back, stringResource(R.string.previous)) { date = span.previous(start) }
    Text(
        if (span == Span.Day && isLatest) stringResource(R.string.today) else span.format(start),
        style = Kit.label,
    )
    if (isLatest) {
      Box(Modifier.size(48.dp))
    } else {
      RoundButton(R.drawable.ic_chevron, stringResource(R.string.next)) { date = span.next(start) }
    }
  }

  // The chapter before stays on the screen for the moment that the next one takes to work out.
  val worked by
      produceState<Chapter?>(null, span, start, insights, visits, zones, history.points, history.posts) {
        if (geo != null && insights != null && visits != null && zones != null) {
          value = withContext(Dispatchers.Default) { chapter(history, geo, insights, visits, span, start, zone, names) }
        }
      }
  val chapter = worked
  if (chapter == null) {
    Headline(stringResource(R.string.tab_timeline))
    EmptyNote(stringResource(R.string.working))
    return@Page
  }

  Headline(title(chapter) ?: stringResource(R.string.nothing_recorded))
  if (chapter.isEmpty) {
    EmptyNote(stringResource(R.string.timeline_empty))
    return@Page
  }

  val content = remember(chapter) { mapOf(chapter) }
  val shape = RoundedCornerShape(20.dp)
  TrackMap(
      content,
      ready = true,
      insets = MapInsets(40.dp, 32.dp, 40.dp),
      modifier = Modifier.fillMaxWidth().height(230.dp).clip(shape).border(1.dp, Kit.line, shape),
      fitKey = chapter.span to chapter.start,
      isInteractive = false,
  )
  Text(stringResource(R.string.map_credit), style = Kit.caption)

  Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
    StatTile(
        stringResource(R.string.places),
        "${chapter.placeCount}",
        R.drawable.ic_pin,
        Tone.Voyage,
        Modifier.weight(1f),
        stringResource(R.string.places_hint),
    )
    StatTile(
        stringResource(R.string.moved),
        Tracks.formatDistance(chapter.meters),
        R.drawable.ic_route,
        Tone.Trail,
        Modifier.weight(1f),
        stringResource(R.string.on_foot_detail, Tracks.formatDistance(chapter.summary.footMeters)),
    )
  }

  if (chapter.span == Span.Day) {
    if (chapter.events.isEmpty()) {
      EmptyNote(stringResource(R.string.no_stops))
    } else {
      KitCard {
        chapter.events.forEachIndexed { i, event ->
          if (i > 0) RowDivider()
          EventRow(event, chapter.start, zone) { stay ->
            openZone =
                zones?.at(stay.latitude, stay.longitude)
                    ?: when (event.let { it as? Event.Stayed }?.name) {
                      names.home -> zoneAt(stay.latitude, stay.longitude, names.home)
                      names.work -> zoneAt(stay.latitude, stay.longitude, names.work)
                      else -> Zone("", stay.latitude, stay.longitude, 250, isPrivate = false)
                    }
          }
        }
      }
      if (chapter.stays.isNotEmpty()) Text(stringResource(R.string.tap_to_name), style = Kit.caption)
    }
  } else {
    KitCard {
      chapter.parts.forEachIndexed { i, part ->
        if (i > 0) RowDivider()
        PartRow(part) {
          span = part.span
          date = part.start
        }
      }
    }
  }
}

/** The town with the most time, and for a month or a year also the next one. */
@Composable
private fun title(chapter: Chapter): String? {
  val towns = chapter.towns
  return when {
    chapter.isEmpty -> null
    towns.isEmpty() -> stringResource(R.string.unnamed_place)
    chapter.span == Span.Day || towns.size == 1 -> towns[0]
    towns.size == 2 -> stringResource(R.string.two_towns, towns[0], towns[1])
    else -> stringResource(R.string.more_towns, towns[0], towns[1], towns.size - 2)
  }
}

/** A day of a month or a month of a year. A tap opens it. */
@Composable
private fun PartRow(part: Chapter, onOpen: () -> Unit) {
  val summits = part.events.filterIsInstance<Event.Reached>()
  val places = pluralStringResource(R.plurals.places_count, part.placeCount, part.placeCount)
  PlaceRow(
      part.span.formatShort(part.start),
      if (summits.isEmpty()) R.drawable.ic_pin else R.drawable.ic_peak,
      if (summits.isEmpty()) Tone.Voyage else Tone.Summit,
      listOfNotNull(title(part), summits.firstOrNull()?.name ?: places).joinToString(" · "),
      Tracks.formatDistance(part.meters),
      onClick = onOpen,
  )
}

private fun mapOf(chapter: Chapter): MapContent {
  val markers =
      chapter.events.mapNotNull {
        when (it) {
          is Event.Stayed -> Marker(it.stay.latitude, it.stay.longitude, Marker.Kind.Stay, it.name)
          is Event.Scanned ->
              if (it.post.hasPosition) {
                Marker(it.post.latitude, it.post.longitude, Marker.Kind.Post, it.post.label)
              } else null
          is Event.Reached -> null
        }
      }
  return MapContent(
      legs = chapter.summary.legs,
      // Home is stayed at every night, and needs one marker.
      markers = markers.distinctBy { Triple(it.label, (it.latitude * 100).toInt(), (it.longitude * 100).toInt()) },
      fit =
          chapter.summary.points.map { it.latitude to it.longitude }.ifEmpty {
            chapter.stays.map { it.stay.latitude to it.stay.longitude }
          },
  )
}

@Composable
private fun EventRow(event: Event, date: LocalDate, zone: ZoneId, onOpen: (Stay) -> Unit) =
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
            onClick = { onOpen(event.stay) },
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
              event.height?.let { stringResource(R.string.reached_height, it) } ?: stringResource(R.string.reached),
              Format.time(event.time),
          )
    }

private fun chapter(
    history: History,
    geo: Geo,
    insights: Insights,
    visits: Visits,
    span: Span,
    start: LocalDate,
    zone: ZoneId,
    names: Names,
    withParts: Boolean = true,
): Chapter {
  val zones = history.zones.orEmpty()
  val from = start.atStartOfDay(zone).toInstant().toEpochMilli()
  val to = span.next(start).atStartOfDay(zone).toInstant().toEpochMilli()
  val summary = Tracks.summarize(history.points.between(from, to))
  val stays = insights.stays.filter { it.start < to && it.end > from }
  val events =
      stays.map { stay ->
        val isPrivate =
            insights.isPrivate(stay.latitude, stay.longitude) ||
                zones.any { it.isPrivate && it.contains(stay.latitude, stay.longitude) }
        Event.Stayed(stay, nameOf(stay, geo, insights, visits, zones, names), isPrivate)
      } +
          history.posts.filter { it.timeMillis in from until to }.map { Event.Scanned(it) } +
          visits.byPlace
              .filter { (index, visit) -> visits.pois.places[index].kind == Kind.Peak && visit.first in from until to }
              .map { (index, visit) -> visits.pois.places[index].let { Event.Reached(it.name, it.height, visit.first) } }

  val positions =
      stays
          .map { Triple(it.latitude, it.longitude, minOf(it.end, to) - maxOf(it.start, from)) }
          .ifEmpty { summary.points.map { Triple(it.latitude, it.longitude, 1L) } }
  // The city, or else the municipality or region.
  val towns =
      positions
          .groupBy { (latitude, longitude) ->
            geo.cityAt(latitude, longitude)?.let { geo.cities[it].name }
                ?: geo.where(latitude, longitude)?.let { at ->
                  at.kommune?.let { geo.kommuner[it].name } ?: geo.regions[at.region].name
                }
          }
          .entries
          .sortedByDescending { (_, group) -> group.sumOf { it.third } }
          .mapNotNull { it.key }
  val parts =
      (if (withParts) span.parts(start) else emptyList())
          .map { chapter(history, geo, insights, visits, span.part!!, it, zone, names, withParts = false) }
          .filterNot { it.isEmpty }
          // The newest first, since that is where people look.
          .reversed()
  return Chapter(span, start, towns, summary, events.sortedBy { it.time }, parts)
}

private fun nameOf(stay: Stay, geo: Geo, insights: Insights, visits: Visits, zones: List<Zone>, names: Names): String {
  zones.at(stay.latitude, stay.longitude)?.let { return it.name }
  fun isAt(spot: Spot?) =
      spot != null && distanceMeters(spot.latitude, spot.longitude, stay.latitude, stay.longitude) < 200
  // Someone who made a zone called Home knows better than the guess.
  if (isAt(insights.home) && !zones.hasName(names.home)) return names.home
  if (isAt(insights.work) && !zones.hasName(names.work)) return names.work
  // Someone who stops at a summit is at the summit, not in the nearest village.
  val peak =
      visits.byPlace.keys
          .map { visits.pois.places[it] }
          .firstOrNull {
            it.kind == Kind.Peak && distanceMeters(it.latitude, it.longitude, stay.latitude, stay.longitude) < 200
          }
  if (peak != null) return peak.name
  return geo.nameOf(stay.latitude, stay.longitude) ?: names.unnamed
}

/** The points of a time, found by halving since they are in the order of time. */
private fun List<TrackPoint>.between(from: Long, to: Long): List<TrackPoint> {
  fun firstAt(time: Long) = binarySearch { if (it.timeMillis < time) -1 else 1 }.let { -it - 1 }
  return subList(firstAt(from), firstAt(to))
}
