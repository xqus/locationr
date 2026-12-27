package com.xqus.locationr.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xqus.locationr.R
import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Kind
import com.xqus.locationr.geo.Poi
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.Visit
import com.xqus.locationr.track.Visits
import com.xqus.locationr.track.distanceMeters
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What is known about a place on the map, over the bottom of it. */
@Composable
internal fun PlaceCard(
    visits: Visits,
    index: Int,
    geo: Geo?,
    access: LocationAccess,
    /** Gets the day of the first visit. */
    onDay: (LocalDate) -> Unit,
    /** Gets the id of the list to open. */
    onList: (String) -> Unit,
    onClose: () -> Unit,
) {
  val place = visits.pois.places[index]
  val visit = visits.byPlace[index]
  val listIndex = visits.pois.listOf(index)
  val list = visits.pois.lists[listIndex]
  MapSheet(onClose) {
    val area = remember(geo, place) { geo?.where(place.latitude, place.longitude)?.kommune?.let { geo.kommuner[it].name } }
    Title(place, area, visit != null, onClose)
    if (visit == null) Badge(stringResource(R.string.not_visited), Tone.Neutral)
    else Badge(stringResource(R.string.visited_on, Format.date(visit.first)), Tone.Summit, R.drawable.ic_check)
    Facts(place, visit, access.isGranted)
    RowDivider()
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(list.name, style = Kit.label)
        Text(progress(visits, listIndex), style = Kit.caption)
      }
      if (visit != null) {
        QuietButton(
            stringResource(if (place.kind == Kind.Peak) R.string.see_the_hike else R.string.see_the_day),
            { onDay(Instant.ofEpochMilli(visit.first).atZone(ZoneId.systemDefault()).toLocalDate()) },
        )
      }
    }
    PrimaryButton(stringResource(R.string.open_list), { onList(list.id) }, Modifier.fillMaxWidth())
  }
}

@Composable
internal fun progress(visits: Visits, list: Int) =
    stringResource(
        R.string.x_of_y_visited,
        Format.count(visits.count(list)),
        Format.count(visits.pois.members[list].size),
    )

@Composable
private fun kindName(kind: Kind) =
    stringResource(
        when (kind) {
          Kind.Peak -> R.string.kind_peak
          Kind.Landmark -> R.string.kind_landmark
          Kind.Other -> R.string.kind_other
        },
    )

@Composable
private fun Title(place: Poi, area: String?, isReached: Boolean, onClose: () -> Unit) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
      Box(Modifier.size(48.dp).clip(RoundedCornerShape(20.dp)).background(Kit.trailSoft), Alignment.Center) {
        Image(painterResource(place.kind.mapIcon(isReached)), null, Modifier.size(28.dp))
      }
      Column(Modifier.weight(1f)) {
        Text(place.name, Modifier.semantics { heading() }, style = Kit.title)
        val kind = kindName(place.kind)
        Text(
            if (area == null) kind else stringResource(R.string.kind_in, kind, area),
            style = Kit.caption.copy(fontSize = 13.sp, lineHeight = 18.sp),
        )
      }
      CloseButton(onClose)
    }

@Composable
private fun Facts(place: Poi, visit: Visit?, hasAccess: Boolean) {
  val context = LocalContext.current
  val here = remember(hasAccess) { if (hasAccess) context.lastPosition(System.currentTimeMillis()) else null }
  if (place.height == null && visit == null && here == null) return
  Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
    if (place.height != null) {
      Fact(stringResource(R.string.height), placeHeight(place.height, place.isExact), Modifier.weight(1f))
    }
    if (visit != null) Fact(stringResource(R.string.times), "${visit.days}", Modifier.weight(1f))
    if (here != null) {
      val meters = distanceMeters(here.latitude, here.longitude, place.latitude, place.longitude)
      Fact(stringResource(R.string.from_you), Tracks.formatDistance(meters), Modifier.weight(1f))
    }
  }
}

@Composable
private fun placeHeight(meters: Int, isExact: Boolean) =
    stringResource(if (isExact) R.string.meters else R.string.about_meters, meters)
