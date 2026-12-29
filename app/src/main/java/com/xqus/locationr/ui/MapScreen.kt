package com.xqus.locationr.ui

import android.location.Location
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xqus.locationr.LocationrApp
import com.xqus.locationr.R
import com.xqus.locationr.export.BACKUP_DAYS
import com.xqus.locationr.geo.Grid
import com.xqus.locationr.geo.Poi
import com.xqus.locationr.geo.Pois
import com.xqus.locationr.live.LivePosition
import com.xqus.locationr.track.Hotspot
import com.xqus.locationr.track.Hotspots
import com.xqus.locationr.track.Leg
import com.xqus.locationr.track.Summary
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.cutAt
import com.xqus.locationr.track.distanceMeters
import java.time.LocalDate
import kotlin.math.cos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.owntracks.android.services.Recorder

/**
 * @param place to be shown first, larger than the others
 * @param wantsMap true to close what covers the map, as the notifications do
 * @param onList opens a place list
 * @param onDay opens a day of the timeline
 */
@Composable
fun MapScreen(
    history: History,
    access: LocationAccess,
    friends: Friends,
    place: Poi?,
    wantsMap: Boolean,
    onMapShown: () -> Unit,
    onList: (String) -> Unit,
    onDay: (LocalDate) -> Unit,
    onLock: () -> Unit,
    onDeleteEverything: () -> Unit,
) {
  val context = LocalContext.current
  var showsHotspots by rememberSaveable { mutableStateOf(false) }
  var follow by remember { mutableIntStateOf(0) }
  var mapFailed by remember { mutableStateOf(false) }
  var showAbout by remember { mutableStateOf(false) }
  var showFriends by remember { mutableStateOf(false) }
  var friendsStart by remember { mutableStateOf<FriendStart?>(null) }
  /** The id of the friend who was tapped on the map. */
  var tapped by remember { mutableStateOf<String?>(null) }
  /** The index of the place that was tapped, and the lists it is an index into on the map. */
  var tappedPlace by remember { mutableStateOf<Pair<Pois, Int>?>(null) }
  /** The friend to center on, and how many times one was picked. */
  var focus by remember { mutableStateOf<Pair<LivePosition, Int>?>(null) }
  var confirmDelete by remember { mutableStateOf(false) }
  LaunchedEffect(wantsMap) {
    if (wantsMap) {
      showAbout = false
      showFriends = false
      tapped = null
      tappedPlace = null
      confirmDelete = false
      onMapShown()
    }
  }

  FetchWhileVisible(friends)
  val friendPins = friendPins(friends)

  var period by remember { mutableStateOf<MapPeriod>(Period.Today) }
  var summary by remember { mutableStateOf<Summary?>(null) }
  /** The period that the summary and the hotspots are of. They are a moment behind the one that was picked. */
  var summaryPeriod by remember { mutableStateOf(period) }
  var hotspotsPeriod by remember { mutableStateOf(period) }
  LaunchedEffect(history, period) {
    history.eachPoints { points ->
      summary =
          withContext(Dispatchers.Default) {
            val (from, until) = period.millis()
            points.cutAt(until, recordingNow()) { cut, now -> Tracks.summarize(cut, from, now) }
          }
      summaryPeriod = period
    }
  }
  val hotspots by
      produceState<Hotspots?>(null, history, history.geo, history.zones, period, showsHotspots) {
        val geo = history.geo
        if (!showsHotspots || geo == null) return@produceState
        history.eachPoints { points ->
          value =
              withContext(Dispatchers.Default) {
                val (from, until) = period.millis()
                points.cutAt(until, recordingNow()) { cut, now ->
                  Hotspots.of(cut, geo, now, from, history.zones.orEmpty())
                }
              }
          hotspotsPeriod = period
        }
      }
  val insights = history.insights
  val ofHistory =
      remember(showsHotspots, summary, hotspots, insights) {
        if (showsHotspots) hotspots?.squares.orEmpty().let { MapContent(squares = it, fit = aroundTheTop(it)) }
        else routes(summary ?: Summary.Empty, history, summaryPeriod.millis())
      }
  val visits = history.visits
  val placePins =
      remember(visits, history.lists, place) {
        val on = history.lists?.filter { it.isOn }?.map { it.list }
        if (visits == null || on == null) null else PlacePins(
              visits.pois,
              visits.byPlace.keys,
              on,
              visits.pois.places.indexOf(place).takeIf { it >= 0 },
          )
      }
  val content =
      remember(ofHistory, friendPins, placePins, focus, history.zones, place) {
        val picked = focus?.first
        ofHistory.copy(
            zones = history.zones.orEmpty(),
            places = placePins,
            friends = friendPins,
            fit =
                when {
                  picked != null -> listOf(picked.latitude to picked.longitude)
                  place != null -> around(place)
                  else -> ofHistory.fit
                },
        )
      }
  // Until the next position is recorded, a line shows the way since the last one.
  val toHere: ((Location) -> Leg?)? =
      remember(summary, summaryPeriod, showsHotspots) {
        val route = summary
        if (showsHotspots || route == null) return@remember null
        { location ->
          val (from, until) = summaryPeriod.millis()
          val isNow = System.currentTimeMillis() in from..<until
          if (isNow && Recorder.isOnTrack) Tracks.toHere(route, location.latitude, location.longitude, location.time)
          else null
        }
      }
  Box(Modifier.fillMaxSize()) {
    TrackMap(
        content = content,
        ready = place != null || if (showsHotspots) hotspots != null else summary != null,
        insets = MapInsets(top = 120.dp, bottom = 260.dp, side = 96.dp),
        modifier = Modifier.fillMaxSize(),
        // Another period can be somewhere else in the world.
        fitKey = Triple(showsHotspots, if (showsHotspots) hotspotsPeriod else summaryPeriod, focus?.second),
        showPosition = access.isGranted,
        toHere = toHere,
        followRequest = follow,
        onFriend = { tapped = it },
        onPlace = { index -> visits?.let { tappedPlace = it.pois to index } },
        onFailed = { mapFailed = it },
    )
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp, 8.dp, 16.dp, NAV_SPACE - 8.dp),
        Arrangement.SpaceBetween,
    ) {
      Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        TopBar {
          PeriodButton(period) {
            period = it
            // Show the period now, and no longer the user's own position or a friend.
            follow = 0
            focus = null
          }
          VerticalDivider(Modifier.height(24.dp), color = Kit.lineStrong)
          Box(Modifier.weight(1f)) { if (showsHotspots) MostTime(hotspots) else Distances(summary) }
          HotspotsButton(showsHotspots) { showsHotspots = it }
        }
        if (mapFailed) FloatingCard { Text(stringResource(R.string.map_failed), style = Kit.body) }
        if (access.needsAttention) FloatingCard { RecordingNotice(access) }
      }
      Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.End) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.Bottom) {
          ModeButton(access)
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val relay = relayStats(friends)?.takeIf { it.isKnown }
            val hasNews = friends.requests.isNotEmpty() || friends.all.any { it.isNote }
            val name = stringResource(if (hasNews) R.string.friends_news else R.string.friends)
            RoundButton(
                R.drawable.ic_friends,
                if (relay == null) name else stringResource(R.string.friends_relay, name, relayState(relay)),
                if (hasNews) Kit.summit else relay?.let(::relayColor),
            ) {
              friendsStart = null
              showFriends = true
            }
            // Backups are made in About, so look again once it is closed.
            val needsBackup =
                remember(showAbout) { (context.applicationContext as LocationrApp).exports.needsBackup() }
            val about = stringResource(R.string.about)
            RoundButton(
                R.drawable.ic_info,
                if (needsBackup) stringResource(R.string.about_no_backup, about, BACKUP_DAYS) else about,
                if (needsBackup) Kit.summit else null,
            ) {
              showAbout = true
            }
            RoundButton(R.drawable.ic_lock, stringResource(R.string.lock_now), onClick = onLock)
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

  if (showAbout) {
    About(
        onClose = { showAbout = false },
        onDelete = {
          showAbout = false
          confirmDelete = true
        },
    )
  }
  tapped?.let { id ->
    FriendCard(
        friends,
        id,
        access,
        onOpen = {
          tapped = null
          friendsStart = FriendStart(id, isChanging = it)
          showFriends = true
        },
        onClose = { tapped = null },
    )
  }
  tappedPlace?.let { (pois, index) ->
    // Another list may have been added since, and then the index is of something else.
    if (visits != null && visits.pois === pois) {
      PlaceCard(
          visits,
          index,
          history.geo,
          access,
          onDay = {
            tappedPlace = null
            onDay(it)
          },
          onList = {
            tappedPlace = null
            onList(it)
          },
          onClose = { tappedPlace = null },
      )
    }
  }
  if (showFriends) {
    FriendsSheet(
        friends,
        access,
        friendsStart,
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

/** Enough of the land around a place to see where it is. */
private fun around(place: Poi): List<Pair<Double, Double>> {
  val north = 0.015
  val east = north / cos(Math.toRadians(place.latitude))
  return listOf(place.latitude - north to place.longitude - east, place.latitude + north to place.longitude + east)
}

/** The time now if positions are being recorded, so that the last one still holds. */
private fun recordingNow() = System.currentTimeMillis().takeIf { Recorder.isFollowing }

private fun routes(summary: Summary, history: History, period: Pair<Long, Long>): MapContent {
  val (from, until) = period
  val posts =
      history.posts
          .filter { it.timeMillis in from until until && it.hasPosition }
          .map { Marker(it.latitude, it.longitude, Marker.Kind.Post, it.label) }
  // A position without a line can be a false first fix, so it counts only if there is no line.
  val shown =
      (summary.legs.flatMap { it.points }.map { it.latitude to it.longitude } +
              summary.drifts.map { it.latitude to it.longitude })
          .ifEmpty { summary.points.map { it.latitude to it.longitude } }
  return MapContent(
      legs = summary.legs,
      markers = posts,
      drifts = summary.drifts,
      fit = shown,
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

/** What the map shows, and for which period. */
@Composable
private fun TopBar(content: @Composable RowScope.() -> Unit) =
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = Kit.surfaceRaised,
        border = BorderStroke(1.dp, Kit.lineStrong),
        shadowElevation = 4.dp,
    ) {
      Row(
          Modifier.heightIn(min = 52.dp).padding(start = 8.dp, end = 4.dp),
          Arrangement.spacedBy(8.dp),
          Alignment.CenterVertically,
          content,
      )
    }

/** Shows the period of the map. A tap opens a dialog with the others. */
@Composable
private fun PeriodButton(selected: MapPeriod, onSelect: (MapPeriod) -> Unit) {
  var isOpen by remember { mutableStateOf(false) }
  var isPicking by remember { mutableStateOf(false) }
  val picked = selected as? PickedDays
  val description = stringResource(R.string.period_button, picked?.format() ?: selected.label())
  Row(
      Modifier.clip(CircleShape)
          .clickable(role = Role.Button) { isOpen = true }
          .height(48.dp)
          .padding(horizontal = 8.dp)
          .clearAndSetSemantics { contentDescription = description },
      Arrangement.spacedBy(4.dp),
      Alignment.CenterVertically,
  ) {
    Text(selected.label(), style = Kit.label, maxLines = 1)
    Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(16.dp).rotate(90f), Kit.inkMuted)
  }
  if (isPicking) {
    DaysDialog(picked, onDismiss = { isPicking = false }) {
      isPicking = false
      onSelect(it)
    }
  }
  if (!isOpen) return

  AlertDialog(
      onDismissRequest = { isOpen = false },
      containerColor = Kit.surfaceRaised,
      title = { Text(stringResource(R.string.period_title), style = Kit.title) },
      text = {
        // Small phones have no room for them all.
        Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
          for (period in Period.entries) {
            PeriodRow(stringResource(period.label), null, period == selected) {
              isOpen = false
              onSelect(period)
            }
          }
          PeriodRow(stringResource(R.string.choose_dates), picked?.format(), picked != null) {
            isOpen = false
            isPicking = true
          }
        }
      },
      confirmButton = {
        TextButton({ isOpen = false }) { Text(stringResource(R.string.cancel), style = Kit.label) }
      },
  )
}

@Composable
private fun PeriodRow(title: String, hint: String?, isSelected: Boolean, onPick: () -> Unit) =
    Row(
        Modifier.fillMaxWidth()
            .selectable(isSelected, role = Role.RadioButton, onClick = onPick)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(Modifier.weight(1f)) {
        Text(title, style = Kit.rowTitle)
        if (hint != null) Text(hint, style = Kit.caption)
      }
      if (isSelected) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(24.dp), Kit.trail)
    }

/** Off shows the routes, on shows where the time was spent. */
@Composable
private fun HotspotsButton(isOn: Boolean, onChange: (Boolean) -> Unit) =
    Box(
        Modifier.size(48.dp).clip(CircleShape).toggleable(isOn, role = Role.Switch, onValueChange = onChange),
        Alignment.Center,
    ) {
      Icon(
          painterResource(if (isOn) R.drawable.ic_hotspots_on else R.drawable.ic_hotspots),
          stringResource(R.string.show_hotspots),
          Modifier.size(24.dp),
          Color.Unspecified,
      )
    }

private val barData = Kit.data.copy(fontSize = 12.sp)

@Composable
private fun BarNote(text: Int) =
    Text(stringResource(text), style = Kit.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)

/** The legend of the lines on the map, with how far each kind goes. */
@Composable
private fun Distances(summary: Summary?) {
  val recording by Recorder.recording.collectAsStateWithLifecycle()
  if (summary == null || summary.legs.isEmpty()) {
    BarNote(
        when {
          summary == null -> R.string.working
          recording -> R.string.recording_first
          else -> R.string.nothing_yet
        },
    )
    return
  }
  // Below each other where large letters leave no room for both.
  FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Distance(R.string.on_foot, summary.footMeters, Kit.trail, isDashed = false)
    Distance(R.string.travelled, summary.vehicleMeters, Kit.voyage, isDashed = true)
  }
}

@Composable
private fun Distance(label: Int, meters: Double, color: Color, isDashed: Boolean) {
  val distance = Tracks.formatDistance(meters)
  val description = "${stringResource(label)} $distance"
  Row(
      Modifier.clearAndSetSemantics { contentDescription = description },
      Arrangement.spacedBy(6.dp),
      Alignment.CenterVertically,
  ) {
    Canvas(Modifier.size(16.dp, 3.dp)) {
      drawLine(
          color,
          center.copy(x = 0f),
          center.copy(x = size.width),
          size.height,
          pathEffect = if (isDashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 2.dp.toPx())) else null,
      )
    }
    Text(distance, style = barData, maxLines = 1)
  }
}

/** The scale of the squares, and the place with the most time. */
@Composable
private fun MostTime(hotspots: Hotspots?) {
  val top = hotspots?.areas?.firstOrNull()
  if (top == null) {
    BarNote(if (hotspots == null) R.string.working else R.string.no_hotspots)
    return
  }
  Row(
      Modifier.semantics(mergeDescendants = true) {},
      Arrangement.spacedBy(8.dp),
      Alignment.CenterVertically,
  ) {
    Box(Modifier.size(44.dp, 6.dp).clip(CircleShape).background(Brush.horizontalGradient(Kit.heat)))
    val (name, millis) = top
    Text(name, Modifier.weight(1f, fill = false), style = barData, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(Format.duration(millis), style = barData, maxLines = 1)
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
