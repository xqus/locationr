package com.xqus.locationr.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xqus.locationr.R
import com.xqus.locationr.track.Insights
import com.xqus.locationr.track.Spot
import com.xqus.locationr.track.at
import com.xqus.locationr.vault.Zone
import kotlin.math.cos
import kotlinx.coroutines.launch

/** Opened from the share cards, because that is where a private zone matters. */
@Composable
fun ZonesScreen(history: History, onBack: () -> Unit) {
  BackHandler(onBack = onBack)
  Page {
    Row(
        Modifier.clickable(role = Role.Button, onClick = onBack).heightIn(min = 48.dp),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically,
    ) {
      Icon(painterResource(R.drawable.ic_back), null, Modifier.size(18.dp), Kit.trail)
      Text(stringResource(R.string.tab_share), style = Kit.label, color = Kit.trail)
    }
    val insights = history.insights
    if (insights == null) EmptyNote(stringResource(R.string.working)) else Zones(history, insights)
  }
}

/** The zones of the user, on a map and as a list, together with the guessed home and work. */
@Composable
private fun Zones(history: History, insights: Insights) {
  var open by remember { mutableStateOf<Zone?>(null) }
  open?.let { ZoneSheet(history, it) { open = null } }
  val zones = history.zones.orEmpty()
  val guesses = guesses(insights, zones)
  val shown = guesses + zones

  Headline(stringResource(R.string.zones))
  Text(stringResource(R.string.zones_intro), style = Kit.body, color = Kit.inkMuted)
  if (shown.isNotEmpty()) {
    val shape = RoundedCornerShape(20.dp)
    TrackMap(
        remember(shown) { MapContent(zones = shown, fit = shown.flatMap(::corners)) },
        ready = true,
        insets = MapInsets(24.dp, 24.dp, 24.dp),
        modifier = Modifier.fillMaxWidth().height(200.dp).clip(shape).border(1.dp, Kit.line, shape),
        fitKey = shown,
        isInteractive = false,
    )
    Text(stringResource(R.string.map_credit), style = Kit.caption)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
      Legend(isPrivate = true)
      Legend(isPrivate = false)
    }
    KitCard {
      shown.forEachIndexed { i, zone ->
        if (i > 0) RowDivider()
        PlaceRow(
            zone.name,
            if (zone.isPrivate) R.drawable.ic_lock else R.drawable.ic_pin,
            if (zone.isPrivate) Tone.Lake else Tone.Trail,
            stringResource(
                when {
                  i < guesses.size -> R.string.zone_guessed
                  zone.isPrivate -> R.string.zone_private
                  else -> R.string.zone_open
                },
            ),
            radius(zone.radiusMeters),
            onClick = { open = zone },
        )
      }
    }
  }
  PrimaryButton(
      stringResource(R.string.add_zone),
      {
        val last = history.points.lastOrNull()
        open = Zone("", last?.latitude ?: Double.NaN, last?.longitude ?: Double.NaN, 250, isPrivate = false)
      },
      Modifier.fillMaxWidth(),
  )
}

@Composable
private fun Legend(isPrivate: Boolean) =
    Row(
        Modifier.semantics(mergeDescendants = true) {},
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically,
    ) {
      Canvas(Modifier.size(14.dp)) { drawCircle(zoneColor(isPrivate), size.width / 2 - 1.dp.toPx(), style = edge(isPrivate, 3.dp)) }
      Text(stringResource(if (isPrivate) R.string.zone_private else R.string.zone_open), style = Kit.caption)
    }

private fun DrawScope.edge(isPrivate: Boolean, dash: Dp) =
    Stroke(
        2.dp.toPx(),
        pathEffect = if (isPrivate) PathEffect.dashPathEffect(floatArrayOf(dash.toPx(), dash.toPx())) else null,
    )

private fun corners(zone: Zone): List<Pair<Double, Double>> {
  val north = zone.radiusMeters / 111_195.0
  val east = north / cos(Math.toRadians(zone.latitude))
  return listOf(
      zone.latitude - north to zone.longitude - east,
      zone.latitude + north to zone.longitude + east,
  )
}

/** Changes a stored [zone], or makes a new one. */
@Composable
fun ZoneSheet(history: History, zone: Zone, onClose: () -> Unit) {
  val scope = rememberCoroutineScope()
  val zones = history.zones.orEmpty()
  Sheet(onClose) {
    ZonePage(
        zone,
        others = remember(zones) { zones.filter { it.id != zone.id } },
        isNew = zones.none { it.id == zone.id },
        onSave = {
          scope.launch {
            history.saveZone(it)
            onClose()
          }
        },
        onRemove = {
          scope.launch {
            history.removeZone(zone)
            onClose()
          }
        },
        onClose,
    )
  }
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
    SubPageTitle(stringResource(if (isNew) R.string.add_zone else R.string.edit_zone), onBack)
    Column(
        Modifier.weight(1f).navigationBarsPadding().padding(20.dp, 4.dp, 20.dp, 16.dp),
        Arrangement.spacedBy(12.dp),
    ) {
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
          val color = zoneColor(isPrivate)
          val size = view.dpFor(radius).dp.toPx()
          if (size > 0) {
            drawCircle(color.copy(alpha = 0.16f), size)
            drawCircle(color, size, style = edge(isPrivate, 5.dp))
          }
          drawCircle(Kit.surfaceRaised, 6.dp.toPx())
          drawCircle(Kit.ink, 4.dp.toPx())
        }
        Surface(Modifier.padding(8.dp), shape = RoundedCornerShape(8.dp), color = Kit.surfaceRaised) {
          Text(stringResource(R.string.zone_map_hint), Modifier.padding(8.dp, 2.dp), style = Kit.caption)
        }
      }
      Text(stringResource(R.string.map_credit), style = Kit.caption)
      OutlinedTextField(
          name,
          { name = it.take(Zone.MAX_NAME) },
          Modifier.fillMaxWidth(),
          label = { Text(stringResource(R.string.name), style = Kit.caption) },
          singleLine = true,
      )
      Segmented(RADII.map { it to radius(it) }, radius) {
        radius = it
        if (view.isKnown) focus = MapFocus(view.latitude, view.longitude, it)
      }
      KitCard { PrivateSwitch(isPrivate) { isPrivate = it } }
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!isNew) {
          TextButton({ confirmRemove = true }, Modifier.weight(1f).heightIn(min = 48.dp)) {
            Text(stringResource(R.string.delete), style = Kit.label, color = Kit.danger)
          }
        }
        PrimaryButton(
            stringResource(R.string.save_zone),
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
            Modifier.weight(2f),
            enabled = name.isNotBlank() && !view.latitude.isNaN(),
        )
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
          TextButton(onRemove) { Text(stringResource(R.string.delete), style = Kit.label, color = Kit.danger) }
        },
        dismissButton = {
          TextButton({ confirmRemove = false }) { Text(stringResource(R.string.cancel), style = Kit.label) }
        },
    )
  }
}

@Composable
private fun PrivateSwitch(isOn: Boolean, onChange: (Boolean) -> Unit) =
    Row(
        Modifier.fillMaxWidth().toggleable(isOn, role = Role.Switch, onValueChange = onChange).padding(16.dp, 12.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
      Icon(painterResource(R.drawable.ic_lock), null, Modifier.size(20.dp), Kit.ink)
      Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.private_zone), style = Kit.rowTitle)
        Text(stringResource(if (isOn) R.string.private_zone_on else R.string.private_zone_off), style = Kit.caption)
      }
      LakeSwitch(isOn)
    }

private val RADII = listOf(100, 250, 500, 1000)

private fun radius(meters: Int) = if (meters < 1000) "$meters m" else "${meters / 1000} km"
