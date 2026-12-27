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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xqus.locationr.R
import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Peak
import com.xqus.locationr.track.Insights
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.Visit
import com.xqus.locationr.track.distanceMeters
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What is known about a peak on the map, over the bottom of it. */
@Composable
internal fun PeakCard(
    geo: Geo,
    insights: Insights,
    index: Int,
    /** False for a peak that the page of the peaks does not have. */
    isListed: Boolean,
    access: LocationAccess,
    /** Gets the day when the peak was first reached. */
    onHike: (LocalDate) -> Unit,
    onPeaks: () -> Unit,
    onClose: () -> Unit,
) {
  val peak = geo.peaks[index]
  val visit = insights.summits[index]
  MapSheet(onClose) {
    Title(peak, geo.where(peak.latitude, peak.longitude)?.kommune?.let { geo.kommuner[it].name }, visit != null, onClose)
    if (visit == null) Badge(stringResource(R.string.not_reached), Tone.Neutral)
    else Badge(stringResource(R.string.reached_on, Format.date(visit.first)), Tone.Summit, R.drawable.ic_check)
    Facts(peak, visit, access.isGranted)
    val progress = progress(geo, insights, peak, visit)
    if (progress != null) {
      RowDivider()
      Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(progress.first, style = Kit.label)
          Text(progress.second, style = Kit.caption)
        }
        if (visit != null) {
          QuietButton(
              stringResource(R.string.see_the_hike),
              { onHike(Instant.ofEpochMilli(visit.first).atZone(ZoneId.systemDefault()).toLocalDate()) },
          )
        }
      }
    }
    if (isListed) PrimaryButton(stringResource(R.string.open_in_peaks), onPeaks, Modifier.fillMaxWidth())
  }
}

@Composable
private fun Title(peak: Peak, area: String?, isReached: Boolean, onClose: () -> Unit) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
      Box(Modifier.size(48.dp).clip(RoundedCornerShape(20.dp)).background(Kit.trailSoft), Alignment.Center) {
        val icon = if (isReached) R.drawable.ic_peak_reached else R.drawable.ic_peak_unreached
        Image(painterResource(icon), null, Modifier.size(28.dp))
      }
      Column(Modifier.weight(1f)) {
        Text(peak.name, Modifier.semantics { heading() }, style = Kit.title)
        if (area != null) Text(area, style = Kit.caption.copy(fontSize = 13.sp, lineHeight = 18.sp))
      }
      CloseButton(onClose)
    }

@Composable
private fun Facts(peak: Peak, visit: Visit?, hasAccess: Boolean) {
  val context = LocalContext.current
  val here = remember(hasAccess) { if (hasAccess) context.lastPosition(System.currentTimeMillis()) else null }
  Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
    Fact(stringResource(R.string.height), peakHeight(peak.height, peak.isExact), Modifier.weight(1f))
    if (visit != null) Fact(stringResource(R.string.times), "${visit.days}", Modifier.weight(1f))
    if (here != null) {
      val meters = distanceMeters(here.latitude, here.longitude, peak.latitude, peak.longitude)
      Fact(stringResource(R.string.from_you), Tracks.formatDistance(meters), Modifier.weight(1f))
    }
  }
}

/** The list that the peak is on, and how much of it is done. Null for a peak that is only close by. */
@Composable
private fun progress(geo: Geo, insights: Insights, peak: Peak, visit: Visit?): Pair<String, String>? {
  val reached = insights.peaks.keys
  return when {
    peak.isOfSeven ->
        stringResource(R.string.seven_mountains) to
            stringResource(R.string.x_of_seven_reached, reached.count { geo.peaks[it].isOfSeven })
    visit != null ->
        stringResource(R.string.your_summits) to
            pluralStringResource(R.plurals.summits_reached, reached.size, reached.size)
    else -> null
  }
}
