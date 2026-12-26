package com.xqus.locationr.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.xqus.locationr.R
import com.xqus.locationr.track.Insights
import com.xqus.locationr.track.Spot
import com.xqus.locationr.track.at
import com.xqus.locationr.vault.Zone
import kotlinx.coroutines.launch

/**
 * The zones of the user, and the page to make or change one.
 *
 * @param start the zone to open at once, stored or new
 */
@Composable
fun ZonesSheet(history: History, start: Zone? = null, onClose: () -> Unit) {
  val scope = rememberCoroutineScope()
  var open by remember { mutableStateOf(start) }
  val back: () -> Unit = { if (open == null || start != null) onClose() else open = null }
  Sheet(back) {
    val zone = open
    if (zone == null) {
      ZoneList(history, { open = it }, back)
    } else {
      ZonePage(
          zone,
          others = history.zones.orEmpty().filter { it.id != zone.id },
          isNew = history.zones.orEmpty().none { it.id == zone.id },
          onSave = {
            scope.launch {
              history.saveZone(it)
              back()
            }
          },
          onRemove = {
            scope.launch {
              history.removeZone(zone)
              back()
            }
          },
          back,
      )
    }
  }
}

@Composable
private fun ZoneList(history: History, onOpen: (Zone) -> Unit, onBack: () -> Unit) =
    SubPage(stringResource(R.string.zones), onBack) {
      Text(stringResource(R.string.zones_intro), style = Kit.body)
      val zones = history.zones.orEmpty()
      if (zones.isNotEmpty()) {
        KitCard {
          zones.forEachIndexed { i, zone ->
            if (i > 0) RowDivider()
            PlaceRow(
                zone.name,
                if (zone.isPrivate) R.drawable.ic_lock else R.drawable.ic_pin,
                Tone.Lake,
                stringResource(if (zone.isPrivate) R.string.zone_is_private else R.string.zone_is_open, radius(zone.radiusMeters)),
                onClick = { onOpen(zone) },
            )
          }
        }
      }
      val guesses = guesses(history.insights, zones)
      if (guesses.isNotEmpty()) {
        Text(stringResource(R.string.zone_guesses), style = Kit.body)
        KitCard {
          guesses.forEachIndexed { i, zone ->
            if (i > 0) RowDivider()
            PlaceRow(
                zone.name,
                R.drawable.ic_pin,
                Tone.Neutral,
                stringResource(R.string.zone_guess_hint),
                isReached = false,
                onClick = { onOpen(zone) },
            )
          }
        }
      }
      PrimaryButton(
          stringResource(R.string.add_zone),
          {
            val last = history.points.lastOrNull()
            onOpen(Zone("", last?.latitude ?: Double.NaN, last?.longitude ?: Double.NaN, 250, isPrivate = false))
          },
          Modifier.fillMaxWidth(),
      )
    }

/** Home and work as the app guesses them, unless the user already has a zone there. */
@Composable
private fun guesses(insights: Insights?, zones: List<Zone>): List<Zone> {
  val home = stringResource(R.string.home)
  val work = stringResource(R.string.work)
  return remember(insights, zones) {
    fun guess(spot: Spot?, name: String) =
        spot
            ?.takeIf { zones.at(it.latitude, it.longitude) == null && !zones.hasName(name) }
            ?.let { zoneAt(it.latitude, it.longitude, name) }
    listOfNotNull(guess(insights?.home, home), guess(insights?.work, work))
  }
}

/** A new zone for a guessed place. It hides as much as the guess did. */
fun zoneAt(latitude: Double, longitude: Double, name: String) =
    Zone(name, latitude, longitude, Insights.PRIVATE_METERS.toInt(), isPrivate = true)

fun List<Zone>.hasName(name: String) = any { it.name.equals(name, ignoreCase = true) }

@Composable
private fun ZonePage(
    zone: Zone,
    others: List<Zone>,
    isNew: Boolean,
    onSave: (Zone) -> Unit,
    onRemove: () -> Unit,
    onBack: () -> Unit,
) {
  var name by remember { mutableStateOf(zone.name) }
  var radius by remember { mutableStateOf(zone.radiusMeters) }
  var isPrivate by remember { mutableStateOf(zone.isPrivate) }
  var view by remember { mutableStateOf<MapCenter>(MapCenter(zone.latitude, zone.longitude, 0.0)) }
  var focus by remember {
    mutableStateOf(if (zone.latitude.isNaN()) null else MapFocus(zone.latitude, zone.longitude, zone.radiusMeters))
  }
  var confirmRemove by remember { mutableStateOf(false) }

  Column(Modifier.fillMaxSize()) {
    SubPageTitle(stringResource(if (isNew) R.string.add_zone else R.string.zone), onBack)
    Column(
        Modifier.weight(1f).navigationBarsPadding().padding(20.dp, 4.dp, 20.dp, 12.dp),
        Arrangement.spacedBy(12.dp),
    ) {
      OutlinedTextField(
          name,
          { name = it.take(Zone.MAX_NAME) },
          Modifier.fillMaxWidth(),
          label = { Text(stringResource(R.string.name), style = Kit.caption) },
          singleLine = true,
      )
      val shape = RoundedCornerShape(20.dp)
      Box(Modifier.weight(1f).fillMaxWidth().clip(shape).border(1.dp, Kit.line, shape)) {
        TrackMap(
            remember(others) { MapContent(zones = others) },
            ready = true,
            insets = MapInsets(0.dp, 0.dp, 0.dp),
            modifier = Modifier.fillMaxSize(),
            focus = focus,
            isClipped = true,
            onView = { view = it },
        )
        Canvas(Modifier.fillMaxSize()) {
          val size = view.dpFor(radius).dp.toPx()
          if (size > 0) {
            drawCircle(Kit.lake.copy(alpha = 0.18f), size)
            drawCircle(Kit.lake, size, style = Stroke(2.dp.toPx()))
          }
          drawCircle(Kit.lake, 4.dp.toPx())
        }
      }
      Text(stringResource(R.string.zone_map_hint), style = Kit.caption)
      Segmented(RADII.map { it to radius(it) }, radius) {
        radius = it
        if (view.isKnown) focus = MapFocus(view.latitude, view.longitude, it)
      }
      KitCard { Toggle(R.string.zone_private, R.string.zone_private_hint, isPrivate) { isPrivate = it } }
      PrimaryButton(
          stringResource(R.string.save),
          {
            onSave(
                zone.copy(
                    name = name.trim(),
                    latitude = view.latitude,
                    longitude = view.longitude,
                    radiusMeters = radius,
                    isPrivate = isPrivate,
                ),
            )
          },
          Modifier.fillMaxWidth(),
          enabled = name.isNotBlank() && !view.latitude.isNaN(),
      )
      if (!isNew) {
        TextButton({ confirmRemove = true }) {
          Text(stringResource(R.string.remove_zone), style = Kit.label, color = Kit.danger)
        }
      }
    }
  }
  if (confirmRemove) {
    AlertDialog(
        onDismissRequest = { confirmRemove = false },
        containerColor = Kit.surfaceRaised,
        title = { Text(stringResource(R.string.remove_zone), style = Kit.title) },
        text = { Text(stringResource(R.string.remove_zone_body), style = Kit.body) },
        confirmButton = {
          TextButton(onRemove) { Text(stringResource(R.string.remove_zone), style = Kit.label, color = Kit.danger) }
        },
        dismissButton = {
          TextButton({ confirmRemove = false }) { Text(stringResource(R.string.cancel), style = Kit.label) }
        },
    )
  }
}

private val RADII = listOf(100, 250, 500, 1000)

private fun radius(meters: Int) = if (meters < 1000) "$meters m" else "${meters / 1000} km"
