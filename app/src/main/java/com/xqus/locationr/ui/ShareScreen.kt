package com.xqus.locationr.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.xqus.locationr.R
import com.xqus.locationr.geo.Geo
import com.xqus.locationr.share.CardContent
import com.xqus.locationr.share.CardTone
import com.xqus.locationr.share.ShareCard
import com.xqus.locationr.track.Insights
import com.xqus.locationr.track.Stays
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.Visit
import com.xqus.locationr.track.withoutPrivate
import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Zone
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ShareScreen(history: History, onZones: () -> Unit) = Page {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  Headline(stringResource(R.string.share_title))
  val geo = history.geo
  val insights = history.insights
  val zones = history.zones
  if (geo == null || insights == null || zones == null) {
    EmptyNote(stringResource(R.string.working))
    return@Page
  }
  if (insights.countries.isEmpty()) {
    EmptyNote(stringResource(R.string.share_empty))
    return@Page
  }

  var tone by remember { mutableStateOf(CardTone.Voyage) }
  var hidePrivate by remember { mutableStateOf(true) }
  var showRoutes by remember { mutableStateOf(false) }
  var drawn by remember { mutableStateOf<Drawn?>(null) }
  var savedUri by remember { mutableStateOf<Uri?>(null) }
  var hasFailed by remember { mutableStateOf(false) }

  val shareable by
      produceState<Shareable?>(null, insights, zones) {
        value = withContext(Dispatchers.Default) { shareable(history.points, geo, insights, zones) }
      }
  val choice = Choice(tone, hidePrivate, showRoutes, zones)
  LaunchedEffect(shareable, choice) {
    // Never a card from before a zone became private.
    val source = shareable?.takeIf { it.zones == zones } ?: return@LaunchedEffect
    val bitmap =
        withContext(Dispatchers.Default) {
          ShareCard.draw(context, geo, cardContent(context, source, geo, insights, hidePrivate, showRoutes), tone)
        }
    drawn = Drawn(choice, bitmap)
    savedUri = null
  }
  // What can be saved is only what fits the choices on the screen now.
  val card = drawn?.takeIf { it.choice == choice }?.bitmap

  // The frame keeps its size, so the page does not jump when the card is drawn.
  Box(
      Modifier.align(Alignment.CenterHorizontally)
          .widthIn(max = 288.dp)
          .fillMaxWidth()
          .aspectRatio(ShareCard.WIDTH.toFloat() / ShareCard.HEIGHT)
          .clip(RoundedCornerShape(28.dp))
          .background(Kit.surfaceSunken),
  ) {
    drawn?.bitmap?.let { Image(it.asImageBitmap(), stringResource(R.string.card_preview), Modifier.fillMaxSize()) }
  }
  Segmented(
      listOf(
          CardTone.Voyage to stringResource(R.string.tone_voyage),
          CardTone.Trail to stringResource(R.string.tone_trail),
          CardTone.Night to stringResource(R.string.tone_night),
          CardTone.Paper to stringResource(R.string.tone_paper),
      ),
      tone,
  ) {
    tone = it
  }
  KitCard {
    ZonesRow(zones.count { it.isPrivate }, onZones)
    RowDivider()
    Toggle(R.string.hide_private, R.string.hide_private_hint, hidePrivate) { hidePrivate = it }
    RowDivider()
    Toggle(R.string.show_routes, R.string.show_routes_hint, showRoutes) { showRoutes = it }
  }
  if (hasFailed) Text(stringResource(R.string.save_failed), style = Kit.body, color = Kit.danger)
  val uri = savedUri?.takeIf { card != null }
  if (uri == null) {
    PrimaryButton(
        stringResource(R.string.save_image),
        {
          val bitmap = card ?: return@PrimaryButton
          scope.launch {
            try {
              savedUri = withContext(Dispatchers.IO) { ShareCard.save(context, bitmap) }
              hasFailed = false
            } catch (_: IOException) {
              hasFailed = true
            } catch (_: IllegalStateException) {
              hasFailed = true
            }
          }
        },
        Modifier.fillMaxWidth(),
        enabled = card != null,
    )
  } else {
    PrimaryButton(stringResource(R.string.share_image), { context.share(uri) }, Modifier.fillMaxWidth())
    Text(stringResource(R.string.saved_to_pictures), style = Kit.body)
  }
}

private data class Choice(val tone: CardTone, val hidePrivate: Boolean, val showRoutes: Boolean, val zones: List<Zone>)

private class Drawn(val choice: Choice, val bitmap: Bitmap)

/** The part of the history that a card may use: nothing recorded in a private zone. */
private class Shareable(val zones: List<Zone>, val points: List<TrackPoint>, val countries: Map<Int, Visit>)

private fun shareable(points: List<TrackPoint>, geo: Geo, insights: Insights, zones: List<Zone>): Shareable {
  // Again after settling, because the middle of a stay beside a zone can lie inside it.
  val outside = Stays.settle(points.withoutPrivate(zones)).withoutPrivate(zones)
  // A country counts only if something outside the private zones was recorded there.
  val countries =
      if (outside.size == points.size) insights.countries else Insights.of(outside, geo, now = null).countries
  return Shareable(zones, outside, countries)
}

/** Private zones have no switch here, because they are never on a card. */
@Composable
private fun ZonesRow(privateCount: Int, onOpen: () -> Unit) =
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).heightIn(min = 64.dp).padding(16.dp, 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.private_zones), style = Kit.label)
        Text(
            if (privateCount == 0) stringResource(R.string.private_zones_none)
            else pluralStringResource(R.plurals.private_zones_count, privateCount, privateCount),
            style = Kit.caption,
        )
      }
      Text(stringResource(R.string.manage), style = Kit.label, color = Kit.trail)
    }

@Composable
private fun Toggle(title: Int, hint: Int, isOn: Boolean, onChange: (Boolean) -> Unit) =
    Row(
        Modifier.fillMaxWidth()
            .toggleable(isOn, role = Role.Checkbox, onValueChange = onChange)
            .heightIn(min = 64.dp)
            .padding(16.dp, 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(Modifier.weight(1f)) {
        Text(stringResource(title), style = Kit.label)
        Text(stringResource(hint), style = Kit.caption)
      }
      Checkbox(isOn, null)
    }

private fun cardContent(
    context: Context,
    source: Shareable,
    geo: Geo,
    insights: Insights,
    hidePrivate: Boolean,
    showRoutes: Boolean,
): CardContent {
  val year = LocalDate.now().year
  val start = LocalDate.of(year, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
  val summary = Tracks.summarizeSettled(source.points.filter { it.timeMillis >= start })
  val countries = source.countries.filterValues { it.last >= start }.keys
  val counted = countries.map { geo.countries[it].counted }.filter { it >= 0 }.distinct()
  val foot = Tracks.formatDistance(summary.footMeters)
  val total = Tracks.formatDistance(summary.footMeters + summary.vehicleMeters)
  // With a single country the distance says more than "1".
  val isAboutCountries = counted.size > 1 && !showRoutes
  return CardContent(
      overline = "$year",
      number = if (isAboutCountries) "${counted.size}" else total,
      titles =
          if (isAboutCountries) {
            val names = counted.map { geo.countries[it].name }
            names.indices.map { left ->
              val shown = names.dropLast(left).joinToString()
              context.getString(
                  R.string.card_countries,
                  if (left == 0) shown else context.getString(R.string.card_and_more, shown, left),
              )
            }
          } else {
            listOf(context.getString(R.string.card_distance))
          },
      footnote = context.getString(R.string.card_on_foot, foot),
      countries = countries,
      legs =
          if (!showRoutes) null
          else if (hidePrivate) ShareCard.withoutPrivatePlaces(summary.legs, insights)
          else summary.legs,
  )
}

private fun Context.share(uri: Uri) =
    startActivity(
        Intent.createChooser(
            Intent(Intent.ACTION_SEND)
                .setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            null,
        ),
    )
