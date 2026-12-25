package app.locationr.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.locationr.R
import app.locationr.geo.Grid
import app.locationr.track.Hotspot
import app.locationr.track.Summary
import app.locationr.track.Tracks
import app.locationr.track.distanceMeters
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.owntracks.android.services.Recorder

private enum class View(val label: Int) {
  Countries(R.string.map_countries),
  Routes(R.string.map_routes),
  Hotspots(R.string.map_hotspots),
}

private enum class Period(val label: Int) {
  Today(R.string.today),
  Week(R.string.week),
  All(R.string.all);

  fun startMillis(): Long {
    val today = LocalDate.now()
    val first =
        when (this) {
          Today -> today
          Week -> today.minusDays(6)
          All -> return Long.MIN_VALUE
        }
    return first.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
  }
}

@Composable
fun MapScreen(history: History, access: LocationAccess, onLock: () -> Unit, onDeleteEverything: () -> Unit) {
  val context = LocalContext.current
  var view by remember { mutableStateOf(View.Routes) }
  var follow by remember { mutableIntStateOf(0) }
  var mapFailed by remember { mutableStateOf(false) }
  var showAbout by remember { mutableStateOf(false) }
  var confirmDelete by remember { mutableStateOf(false) }

  val header: @Composable () -> Unit = {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
      Box(Modifier.weight(1f)) {
        Segmented(View.entries.map { it to stringResource(it.label) }, view) { view = it }
      }
      ModeButton(access)
    }
  }

  if (view == View.Countries) {
    CountriesPage(history, access, header)
  } else {
    var period by remember { mutableStateOf(Period.Today) }
    var summary by remember { mutableStateOf<Summary?>(null) }
    LaunchedEffect(history.points, history.isRead, period) {
      if (!history.isRead) return@LaunchedEffect
      summary =
          withContext(Dispatchers.Default) {
            val from = period.startMillis()
            Tracks.summarize(history.points.filter { it.timeMillis >= from })
          }
    }
    val insights = history.insights
    val content =
        remember(view, summary, insights) {
          if (view == View.Routes) routes(summary ?: Summary.Empty, history)
          else
              MapContent(
                  squares = insights?.hotspots.orEmpty(),
                  fit = aroundTheTop(insights?.hotspots.orEmpty()),
              )
        }
    Box(Modifier.fillMaxSize()) {
      TrackMap(
          content = content,
          ready = if (view == View.Routes) summary != null else insights != null,
          insets = MapInsets(top = 120.dp, bottom = 340.dp, side = 48.dp),
          modifier = Modifier.fillMaxSize(),
          fitKey = view,
          showPosition = access.isGranted,
          followRequest = follow,
          onFailed = { mapFailed = it },
      )
      Column(
          Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp, 16.dp, 16.dp, NAV_SPACE - 8.dp),
          Arrangement.SpaceBetween,
      ) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.End) {
          header()
          RoundButton(R.drawable.ic_lock, stringResource(R.string.lock_now), onLock)
          RoundButton(R.drawable.ic_info, stringResource(R.string.about)) { showAbout = true }
        }
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
          Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.Bottom) {
            Surface(shape = RoundedCornerShape(8.dp), color = Kit.surfaceRaised) {
              Text(stringResource(R.string.map_credit), Modifier.padding(6.dp, 2.dp), style = Kit.caption)
            }
            RoundButton(R.drawable.ic_position, stringResource(R.string.my_position)) {
              access.use { follow++ }
            }
          }
          Surface(
              Modifier.fillMaxWidth(),
              shape = RoundedCornerShape(28.dp),
              color = Kit.surfaceRaised,
              border = BorderStroke(1.dp, Kit.line),
              shadowElevation = 6.dp,
          ) {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
              if (mapFailed) Text(stringResource(R.string.map_failed), style = Kit.body)
              if (view == View.Routes) {
                Segmented(Period.entries.map { it to stringResource(it.label) }, period) { period = it }
                Distances(summary)
              } else {
                TimeSpent(history)
              }
              RecordingNotice(access)
            }
          }
        }
      }
    }
  }

  if (showAbout) {
    About(
        onClose = { showAbout = false },
        onDelete = {
          showAbout = false
          confirmDelete = true
        },
    )
  }
  if (confirmDelete) {
    ConfirmDelete(onDismiss = { confirmDelete = false }) {
      confirmDelete = false
      Recorder.stop(context)
      onDeleteEverything()
    }
  }
}

/** The squares near the one with the most time, so that a trip abroad does not zoom the map out. */
private fun aroundTheTop(squares: List<Hotspot>): List<Pair<Double, Double>> {
  val centers = squares.map { Grid.centerLatitude(it.cell) to Grid.centerLongitude(it.cell) }
  val top = centers.getOrNull(squares.indices.maxByOrNull { squares[it].millis } ?: -1) ?: return emptyList()
  return centers.filter { distanceMeters(top.first, top.second, it.first, it.second) < 4_000 }
}

private fun routes(summary: Summary, history: History): MapContent {
  val from = summary.points.firstOrNull()?.timeMillis
  val geo = history.geo
  val peaks =
      if (from == null || geo == null) emptyList()
      else
          history.insights?.peaks.orEmpty().filterValues { it >= from }.keys.map {
            val peak = geo.peaks[it]
            Marker(peak.latitude, peak.longitude, Marker.Kind.Peak, peak.name)
          }
  val posts =
      history.posts
          .filter { from != null && it.timeMillis >= from && it.hasPosition }
          .map { Marker(it.latitude, it.longitude, Marker.Kind.Post, it.label) }
  // A position without a line can be a false first fix, so it counts only if there is no line.
  val shown = summary.legs.flatMap { it.points }.ifEmpty { summary.points }
  return MapContent(
      legs = summary.legs,
      markers = peaks + posts,
      fit = shown.map { it.latitude to it.longitude },
  )
}

@Composable
private fun Distances(summary: Summary?) {
  val recording by Recorder.recording.collectAsStateWithLifecycle()
  if (summary == null || summary.legs.isEmpty()) {
    Text(stringResource(if (recording) R.string.recording_first else R.string.nothing_yet), style = Kit.body)
    return
  }
  Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
    Distance(R.string.on_foot, summary.footMeters, Tone.Trail, Modifier.weight(1f))
    Distance(R.string.travelled, summary.vehicleMeters, Tone.Voyage, Modifier.weight(1f))
  }
}

@Composable
private fun Distance(label: Int, meters: Double, tone: Tone, modifier: Modifier) =
    Column(modifier) {
      Text(stringResource(label), style = Kit.label, color = tone.ink)
      Text(Tracks.formatDistance(meters), style = Kit.headline)
    }

@Composable
private fun TimeSpent(history: History) {
  val areas = history.insights?.areas.orEmpty()
  Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    Text(stringResource(R.string.time_spent), style = Kit.title)
    CoverageScale(stringResource(R.string.less), stringResource(R.string.more))
  }
  if (areas.isEmpty()) {
    Text(
        stringResource(if (history.insights == null) R.string.working else R.string.no_hotspots),
        style = Kit.body,
    )
  }
  for ((name, millis) in areas.take(3)) {
    Row(Modifier.fillMaxWidth()) {
      Text(name, Modifier.weight(1f), style = Kit.label)
      Text(Format.duration(millis), style = Kit.data)
    }
  }
}

@Composable
private fun CountriesPage(history: History, access: LocationAccess, header: @Composable () -> Unit) = Page {
  header()
  Badge(stringResource(R.string.stored_here), Tone.Neutral, R.drawable.ic_lock)
  Headline(stringResource(R.string.where_you_have_been))
  val geo = history.geo
  val insights = history.insights
  if (geo == null || insights == null) {
    EmptyNote(stringResource(R.string.working))
    return@Page
  }
  var area by remember { mutableStateOf(MapArea.Europe) }
  Segmented(
      listOf(
          MapArea.Europe to stringResource(R.string.europe),
          MapArea.World to stringResource(R.string.world),
      ),
      area,
  ) {
    area = it
  }
  val percents = insights.countries.keys.associateWith { insights.percentOfCountry(geo, it) }
  // Visited but without regions in the data, such as a small island: the lightest shade.
  val levels = percents.mapValues { (_, percent) -> Format.level(percent ?: 0.5).coerceAtLeast(1) }
  val counted = insights.countedCountries(geo).size
  WorldMap(geo, levels, area, stringResource(R.string.world_map_description, counted))
  CoverageScale(stringResource(R.string.none), stringResource(R.string.most))
  Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
    StatTile(
        stringResource(R.string.countries),
        "$counted",
        R.drawable.ic_flag,
        Tone.Voyage,
        Modifier.weight(1f),
        stringResource(R.string.of_195),
    )
    StatTile(
        stringResource(R.string.cities),
        "${insights.cities.size}",
        R.drawable.ic_city,
        Tone.Voyage,
        Modifier.weight(1f),
        stringResource(R.string.visited),
    )
  }
  RecordingNotice(access)
  if (insights.countries.isEmpty()) {
    EmptyNote(stringResource(R.string.no_countries))
  } else {
    KitCard {
      insights.countries.entries.sortedByDescending { it.value.first }.forEachIndexed { i, (index, visit) ->
        if (i > 0) RowDivider()
        PlaceRow(
            geo.countries[index].name,
            R.drawable.ic_flag,
            Tone.Voyage,
            stringResource(R.string.first_visit, Format.date(visit.first)),
            percents[index]?.let(Format::percent),
        )
      }
    }
  }
}

@Composable
fun ConfirmDelete(onDismiss: () -> Unit, onConfirm: () -> Unit) =
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_title), style = Kit.title) },
        text = { Text(stringResource(R.string.delete_body), style = Kit.body) },
        confirmButton = {
          TextButton(onConfirm) {
            Text(stringResource(R.string.delete_history), style = Kit.label, color = Kit.danger)
          }
        },
        dismissButton = {
          TextButton(onDismiss) { Text(stringResource(R.string.cancel), style = Kit.label) }
        },
    )
