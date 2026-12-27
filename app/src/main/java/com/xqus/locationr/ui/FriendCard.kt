package com.xqus.locationr.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xqus.locationr.R
import com.xqus.locationr.live.LivePosition
import com.xqus.locationr.live.PhoneDetails
import com.xqus.locationr.live.Share
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.distanceMeters
import com.xqus.locationr.vault.Friend
import kotlin.math.ceil

/** What is known about a friend on the map, over the bottom of it. */
@Composable
internal fun FriendCard(
    friends: Friends,
    id: String,
    access: LocationAccess,
    /** Gets true if the user wants to change for how long they share. */
    onOpen: (isChanging: Boolean) -> Unit,
    onClose: () -> Unit,
) {
  val friend = friends.friends.firstOrNull { it.id == id }
  if (friend == null) {
    LaunchedEffect(Unit) { onClose() }
    return
  }
  MapSheet(onClose) {
    val position = friends.positionOf(friend)
    Title(friend, position?.let { seen(it, friends.now) }, onClose)
    if (position != null) Facts(friend, position, friends.now, access.isGranted)
    Column(
        Modifier.fillMaxWidth().border(1.dp, Kit.line, RoundedCornerShape(14.dp)).padding(12.dp),
        Arrangement.spacedBy(12.dp),
    ) {
      TheirSharing(friend, position)
      RowDivider()
      MySharing(friends, friend, onOpen)
    }
    PrimaryButton(stringResource(R.string.open_friend, friend.name), { onOpen(false) }, Modifier.fillMaxWidth())
  }
}

@Composable
private fun Title(friend: Friend, seen: String?, onClose: () -> Unit) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
      Avatar(friend.name, 48)
      Column(Modifier.weight(1f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(friend.name, Modifier.weight(1f, fill = false).semantics { heading() }, style = Kit.title)
          if (friend.isVerified) Badge(stringResource(R.string.verified), Tone.Summit)
        }
        if (seen != null) Text(seen, style = Kit.caption.copy(fontSize = 13.sp, lineHeight = 18.sp))
      }
      CloseButton(onClose)
    }

@Composable
private fun seen(position: LivePosition, now: Long): String {
  val age = age(position, now)
  return if (position.accuracyMeters.isNaN()) stringResource(R.string.friend_seen, age)
  else stringResource(R.string.friend_seen_accuracy, age, ceil(position.accuracyMeters).toInt())
}

@Composable
private fun Facts(friend: Friend, position: LivePosition, now: Long, hasAccess: Boolean) {
  val context = LocalContext.current
  val here = remember(now, hasAccess) { if (hasAccess) context.lastPosition(now) else null }
  val details = position.details
  // What was true then says little about now.
  val isMotionOld = now - position.measuredAt > STALE_MILLIS
  val speed = details.speedKmh?.takeIf { !isMotionOld }
  val isStill =
      if (position.isRepeat) now - position.sentAt <= OLD_MILLIS else speed != null && speed < STILL_KMH

  val tiles = mutableListOf<Tile>()
  if (here != null) {
    val meters = distanceMeters(here.latitude, here.longitude, position.latitude, position.longitude)
    val label = stringResource(R.string.from_you)
    tiles += Tile { Fact(label, Tracks.formatDistance(meters), it) }
  }
  if (isStill) {
    tiles += Tile(2) { Fact(stringResource(R.string.movement), stringResource(R.string.standing_still), it) }
  } else if (speed != null) {
    tiles += Tile { Fact(stringResource(R.string.speed), stringResource(R.string.km_h, speed), it) }
    val course = details.course
    if (course != null) tiles += Tile { Heading(course, it) }
  }
  if (details.batteryPercent != null) {
    tiles += Tile { Battery(details.batteryPercent, details.power, position.sentAt.takeIf { at -> now - at > STALE_MILLIS }, it) }
  }
  if (details.height != null) {
    tiles += Tile { Fact(stringResource(R.string.height), stringResource(R.string.meters, details.height), it) }
  }
  if (details.network != null) {
    val network = if (details.network == PhoneDetails.Network.Wifi) R.string.wifi else R.string.mobile
    tiles += Tile { Fact(stringResource(R.string.network), stringResource(network), it) }
  }
  TileGrid(tiles)
  if (details.batteryPercent == null) {
    Text(
        stringResource(R.string.friend_app_is_old, friend.name),
        style = Kit.caption.copy(fontSize = 13.sp, lineHeight = 18.sp),
    )
  }
}

private const val STALE_MILLIS = 5 * 60_000L

/** Slower than this is noise in the position. */
private const val STILL_KMH = 1.0

private const val COLUMNS = 3

private class Tile(val columns: Int = 1, val content: @Composable (Modifier) -> Unit)

/** As many tiles in a row as fit. The last one of a row fills what is left of it. */
@Composable
private fun TileGrid(tiles: List<Tile>) {
  val rows = mutableListOf<MutableList<Tile>>()
  for (tile in tiles) {
    val last = rows.lastOrNull()
    if (last == null || last.sumOf { it.columns } + tile.columns > COLUMNS) rows += mutableListOf(tile) else last += tile
  }
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    for (row in rows) {
      Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
        row.forEach { it.content(Modifier.weight(it.columns.toFloat())) }
      }
    }
  }
}

@Composable
private fun Heading(course: Int, modifier: Modifier) {
  val name = stringArrayResource(R.array.compass)[(course + 22) / 45 % 8]
  Fact(stringResource(R.string.heading), name, modifier) {
    Icon(painterResource(R.drawable.ic_heading), null, Modifier.size(14.dp).rotate(course.toFloat()), Kit.ink)
  }
}

/** @param readAt when the level was read, if that is a while ago */
@Composable
private fun Battery(percent: Int, power: PhoneDetails.Power?, readAt: Long?, modifier: Modifier) {
  val state =
      when (power) {
        PhoneDetails.Power.Charging -> stringResource(R.string.charging)
        PhoneDetails.Power.Full -> stringResource(R.string.battery_full)
        PhoneDetails.Power.NotCharging -> stringResource(R.string.not_charging)
        null -> null
      }
  val time = readAt?.let { stringResource(R.string.at_time, Format.time(it)) }
  Fact(
      stringResource(R.string.battery),
      "$percent%",
      modifier,
      note = listOfNotNull(state, time).joinToString().ifEmpty { null },
      trailing =
          if (power != PhoneDetails.Power.Charging) null
          else {
            { Image(painterResource(R.drawable.ic_bolt), null, Modifier.size(12.dp, 14.dp)) }
          },
  )
}

@Composable
private fun TheirSharing(friend: Friend, position: LivePosition?) =
    SharingLine(
        from = { Avatar(friend.name, 24) },
        to = { MyDot() },
        title = stringResource(R.string.friend_to_you, friend.name),
        note =
            when {
              position == null -> stringResource(R.string.not_sharing_now)
              position.isOnce -> stringResource(R.string.one_position_until, clock(position.endsAt))
              position.isOpenEnded -> stringResource(R.string.until_they_stop)
              else -> null
            },
        since = position?.sharedSince ?: 0,
        until = position?.endsAt ?: 0,
    )

@Composable
private fun MySharing(friends: Friends, friend: Friend, onOpen: (isChanging: Boolean) -> Unit) {
  val now = rememberNow()
  val shares by friends.live.shares.collectAsStateWithLifecycle()
  val share = shares.firstOrNull { it.friendId == friend.id && !it.isStopped && it.until > now }
  val isLive = share?.isLive == true
  SharingLine(
      from = { MyDot() },
      to = { Avatar(friend.name, 24) },
      title = stringResource(R.string.you_to_friend, friend.name),
      note =
          when {
            share == null -> stringResource(R.string.not_sharing_now)
            !isLive && share.sent == null -> stringResource(R.string.sending_once)
            !isLive -> stringResource(R.string.one_position_sent, Format.time(checkNotNull(share.sent).at))
            share.until == Share.OPEN_ENDED -> stringResource(R.string.until_you_stop_it)
            else -> null
          },
      since = share?.since ?: 0,
      until = share?.until ?: 0,
  ) {
    QuietButton(stringResource(if (isLive) R.string.change else R.string.share), { onOpen(isLive) }, isSmall = true)
  }
}

/**
 * Who sees whom, and for how long still.
 *
 * @param note instead of the time that is left
 * @param since when it began, or 0 if that is not known, and then there is no bar
 */
@Composable
private fun SharingLine(
    from: @Composable () -> Unit,
    to: @Composable () -> Unit,
    title: String,
    note: String?,
    since: Long,
    until: Long,
    button: @Composable () -> Unit = {},
) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        from()
        Icon(painterResource(R.drawable.ic_to), null, Modifier.size(14.dp, 12.dp), Kit.inkMuted)
        to()
      }
      Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
        val now = rememberNow()
        Text(title, style = Kit.label.copy(lineHeight = 18.sp))
        if (note == null && since > 0) {
          Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Kit.line)) {
            Box(Modifier.fillMaxWidth(shareLeft(since, until, now)).fillMaxHeight().background(Kit.trail, CircleShape))
          }
        }
        Text(
            note ?: stringResource(R.string.until_and_left, clock(until), Format.timeLeft(until - now)),
            style = Kit.data.copy(color = Kit.inkMuted, fontSize = 11.sp, lineHeight = 16.sp),
        )
      }
      button()
    }

/** How much of the time from [since] to [until] is left, from 1 to 0. */
internal fun shareLeft(since: Long, until: Long, now: Long): Float =
    if (until <= since) 0f else ((until - now).toFloat() / (until - since)).coerceIn(0f, 1f)

/** The user, as on the map. */
@Composable
private fun MyDot() =
    Box(Modifier.size(24.dp).border(1.5.dp, Kit.trail, CircleShape).padding(4.dp).background(Kit.trail, CircleShape))
