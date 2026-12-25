package app.locationr.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.locationr.R
import app.locationr.geo.Grid
import app.locationr.live.LivePosition
import app.locationr.move.MoveOut
import app.locationr.track.Hotspot
import app.locationr.track.Hotspots
import app.locationr.track.Summary
import app.locationr.track.Tracks
import app.locationr.track.distanceMeters
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.cos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.owntracks.android.services.Recorder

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
fun MapScreen(
    history: History,
    access: LocationAccess,
    friends: Friends,
    onLock: () -> Unit,
    onDeleteEverything: () -> Unit,
) {
  val context = LocalContext.current
  var showsHotspots by rememberSaveable { mutableStateOf(false) }
  var follow by remember { mutableIntStateOf(0) }
  var mapFailed by remember { mutableStateOf(false) }
  var showAbout by remember { mutableStateOf(false) }
  var showFriends by remember { mutableStateOf(false) }
  /** The friend to center on, and how many times one was picked. */
  var focus by remember { mutableStateOf<Pair<LivePosition, Int>?>(null) }
  var showMove by remember { mutableStateOf(false) }
  var canMove by remember { mutableStateOf(false) }
  LifecycleResumeEffect(Unit) {
    canMove = MoveOut.isNewAppInstalled(context)
    onPauseOrDispose {}
  }
  var confirmDelete by remember { mutableStateOf(false) }

  FetchWhileVisible(friends)
  val friendMarkers = friendMarkers(friends)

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
  val hotspots by
      produceState<Hotspots?>(null, history.points, history.isRead, history.geo, period, showsHotspots) {
        val geo = history.geo
        if (!showsHotspots || !history.isRead || geo == null) return@produceState
        value =
            withContext(Dispatchers.Default) {
              val now = System.currentTimeMillis().takeIf { Recorder.recording.value }
              Hotspots.of(history.points, geo, now, from = period.startMillis())
            }
      }
  val insights = history.insights
  val ofHistory =
      remember(showsHotspots, summary, hotspots, insights) {
        if (showsHotspots) hotspots?.squares.orEmpty().let { MapContent(squares = it, fit = aroundTheTop(it)) }
        else routes(summary ?: Summary.Empty, history)
      }
  val content =
      remember(ofHistory, friendMarkers, focus) {
        val picked = focus?.first
        ofHistory.copy(
            markers = ofHistory.markers + friendMarkers,
            fit = if (picked == null) ofHistory.fit else listOf(picked.latitude to picked.longitude),
        )
      }
  Box(Modifier.fillMaxSize()) {
    TrackMap(
        content = content,
        ready = if (showsHotspots) hotspots != null else summary != null,
        insets = MapInsets(top = 160.dp, bottom = 260.dp, side = 64.dp),
        modifier = Modifier.fillMaxSize(),
        fitKey = showsHotspots to focus?.second,
        showPosition = access.isGranted,
        followRequest = follow,
        onFailed = { mapFailed = it },
    )
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp, 16.dp, 16.dp, NAV_SPACE - 8.dp),
        Arrangement.SpaceBetween,
    ) {
      Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth()) {
          Box(Modifier.align(Alignment.CenterStart)) { ModeButton(access) }
          Box(Modifier.align(Alignment.Center)) { PeriodButton(period) { period = it } }
          Box(Modifier.align(Alignment.CenterEnd)) {
            HotspotsSwitch(showsHotspots) { showsHotspots = it }
          }
        }
        if (mapFailed) FloatingCard { Text(stringResource(R.string.map_failed), style = Kit.body) }
        if (canMove) {
          FloatingCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(stringResource(R.string.move_hint), Modifier.weight(1f), style = Kit.body)
              TextButton({ showMove = true }) {
                Text(stringResource(R.string.move_open), style = Kit.label, color = Kit.trail)
              }
            }
          }
        }
        if (access.needsAttention) FloatingCard { RecordingNotice(access) }
      }
      Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.End) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.Bottom) {
          Box(Modifier.weight(1f)) {
            FloatingCard { if (showsHotspots) TimeSpent(hotspots) else Distances(summary) }
          }
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RoundButton(R.drawable.ic_friends, stringResource(R.string.friends)) { showFriends = true }
            RoundButton(R.drawable.ic_info, stringResource(R.string.about)) { showAbout = true }
            RoundButton(R.drawable.ic_lock, stringResource(R.string.lock_now), onLock)
            RoundButton(R.drawable.ic_position, stringResource(R.string.my_position)) {
              access.use { follow++ }
            }
          }
        }
        Surface(shape = RoundedCornerShape(8.dp), color = Kit.surfaceRaised) {
          Text(stringResource(R.string.map_credit), Modifier.padding(6.dp, 2.dp), style = Kit.caption)
        }
      }
    }
  }

  if (showMove) MoveSheet { showMove = false }
  if (showAbout) {
    About(
        onClose = { showAbout = false },
        onDelete = {
          showAbout = false
          confirmDelete = true
        },
    )
  }
  if (showFriends) {
    FriendsSheet(
        friends,
        access,
        onShow = {
          showFriends = false
          follow = 0
          focus = it to (focus?.second ?: 0) + 1
        },
        onClose = { showFriends = false },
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
  val near = centers.filter { distanceMeters(top.first, top.second, it.first, it.second) < 4_000 }
  // Room around the top square, which would fill the screen if it were the only one.
  val north = 0.007
  val east = north / cos(Math.toRadians(top.first))
  return near + listOf(top.first - north to top.second - east, top.first + north to top.second + east)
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
private fun FloatingCard(content: @Composable ColumnScope.() -> Unit) =
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Kit.surfaceRaised,
        border = BorderStroke(1.dp, Kit.line),
        shadowElevation = 4.dp,
    ) {
      Column(Modifier.padding(12.dp, 8.dp), Arrangement.spacedBy(4.dp), content = content)
    }

/** Shows the period of the map. A tap opens a dialog with the others. */
@Composable
private fun PeriodButton(selected: Period, onSelect: (Period) -> Unit) {
  var isOpen by remember { mutableStateOf(false) }
  val description = stringResource(R.string.period_button, stringResource(selected.label))
  Surface(
      { isOpen = true },
      Modifier.semantics { contentDescription = description },
      shape = CircleShape,
      color = Kit.surfaceRaised,
      border = BorderStroke(1.dp, Kit.line),
      shadowElevation = 4.dp,
  ) {
    Row(
        Modifier.height(48.dp).padding(start = 18.dp, end = 12.dp).clearAndSetSemantics {},
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically,
    ) {
      Text(stringResource(selected.label), style = Kit.label, maxLines = 1)
      Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(18.dp).rotate(90f), Kit.inkMuted)
    }
  }
  if (!isOpen) return

  AlertDialog(
      onDismissRequest = { isOpen = false },
      containerColor = Kit.surfaceRaised,
      title = { Text(stringResource(R.string.period_title), style = Kit.title) },
      text = {
        Column(Modifier.selectableGroup()) {
          for (period in Period.entries) {
            val isSelected = period == selected
            Row(
                Modifier.fillMaxWidth()
                    .selectable(isSelected, role = Role.RadioButton) {
                      isOpen = false
                      onSelect(period)
                    }
                    .heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(stringResource(period.label), Modifier.weight(1f), style = Kit.rowTitle)
              if (isSelected) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(24.dp), Kit.trail)
            }
          }
        }
      },
      confirmButton = {
        TextButton({ isOpen = false }) { Text(stringResource(R.string.cancel), style = Kit.label) }
      },
  )
}

/** Off shows the routes, on shows where the time was spent. */
@Composable
private fun HotspotsSwitch(isOn: Boolean, onChange: (Boolean) -> Unit) {
  val label = stringResource(R.string.show_hotspots)
  Surface(
      Modifier.semantics { contentDescription = label }.toggleable(isOn, role = Role.Switch, onValueChange = onChange),
      shape = CircleShape,
      color = Kit.surfaceRaised,
      border = BorderStroke(1.dp, Kit.line),
      shadowElevation = 4.dp,
  ) {
    Row(
        Modifier.height(48.dp).padding(horizontal = 12.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
      Icon(
          painterResource(if (isOn) R.drawable.ic_hotspots_on else R.drawable.ic_hotspots),
          null,
          Modifier.size(24.dp),
          Color.Unspecified,
      )
      Switch(
          isOn,
          onCheckedChange = null,
          colors =
              SwitchDefaults.colors(
                  checkedThumbColor = Kit.surfaceRaised,
                  checkedTrackColor = Kit.trail,
                  uncheckedThumbColor = Kit.lineStrong,
                  uncheckedTrackColor = Kit.surfaceSunken,
                  uncheckedBorderColor = Kit.lineStrong,
              ),
      )
    }
  }
}

/** The legend of the lines on the map, with how far each kind goes. */
@Composable
private fun Distances(summary: Summary?) {
  val recording by Recorder.recording.collectAsStateWithLifecycle()
  if (summary == null || summary.legs.isEmpty()) {
    Text(stringResource(if (recording) R.string.recording_first else R.string.nothing_yet), style = Kit.caption)
    return
  }
  Distance(R.string.on_foot, summary.footMeters, Kit.trail, isDashed = false)
  Distance(R.string.travelled, summary.vehicleMeters, Kit.voyage, isDashed = true)
}

@Composable
private fun Distance(label: Int, meters: Double, color: Color, isDashed: Boolean) =
    Row(
        Modifier.semantics(mergeDescendants = true) {},
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
      Canvas(Modifier.size(22.dp, 3.dp)) {
        drawLine(
            color,
            center.copy(x = 0f),
            center.copy(x = size.width),
            size.height,
            pathEffect = if (isDashed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.5.dp.toPx())) else null,
        )
      }
      Text(stringResource(label), style = Kit.caption)
      Text(Tracks.formatDistance(meters), style = Kit.data)
    }

@Composable
private fun TimeSpent(hotspots: Hotspots?) {
  if (hotspots == null || hotspots.squares.isEmpty()) {
    Text(stringResource(if (hotspots == null) R.string.working else R.string.no_hotspots), style = Kit.caption)
    return
  }
  for ((name, millis) in hotspots.areas.take(3)) {
    Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(8.dp)) {
      Text(name, Modifier.weight(1f, fill = false), style = Kit.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(Format.duration(millis), style = Kit.data)
    }
  }
  CoverageScale(stringResource(R.string.less), stringResource(R.string.more))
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
