package com.xqus.locationr.ui

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xqus.locationr.R
import com.xqus.locationr.live.LivePosition
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.distanceMeters
import com.xqus.locationr.vault.Friend
import kotlin.math.ceil

/** What is known about a friend on the map, over the bottom of it. */
@OptIn(ExperimentalMaterial3Api::class)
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
  ModalBottomSheet(
      onDismissRequest = onClose,
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
      containerColor = Kit.surfaceRaised,
      dragHandle = null,
  ) {
    Column(
        Modifier.navigationBarsPadding().padding(16.dp, 20.dp, 16.dp, 16.dp),
        Arrangement.spacedBy(12.dp),
    ) {
      val position = friends.positionOf(friend)
      Title(friend, position?.let { seen(it, friends.now) }, onClose)
      if (position == null) {
        Text(stringResource(R.string.friend_not_seen, friend.name), style = Kit.body)
      } else {
        Facts(position, friends.now, access.isGranted)
      }
      RowDivider()
      MySharing(friends, friend, onOpen)
      PrimaryButton(stringResource(R.string.open_friend, friend.name), { onOpen(false) }, Modifier.fillMaxWidth())
    }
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
      IconButton(onClose, Modifier.size(48.dp)) {
        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close), tint = Kit.ink)
      }
    }

@Composable
private fun seen(position: LivePosition, now: Long): String {
  val age = age(position, now)
  return if (position.accuracyMeters.isNaN()) stringResource(R.string.friend_seen, age)
  else stringResource(R.string.friend_seen_within, age, ceil(position.accuracyMeters).toInt())
}

@Composable
private fun Facts(position: LivePosition, now: Long, hasAccess: Boolean) {
  val context = LocalContext.current
  val here = remember(now, hasAccess) { if (hasAccess) context.lastPosition(now) else null }
  Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
    if (here != null) {
      val meters = distanceMeters(here.latitude, here.longitude, position.latitude, position.longitude)
      Fact(stringResource(R.string.from_you), Tracks.formatDistance(meters), Modifier.weight(1f))
    }
    val end =
        when {
          position.isOnce -> stringResource(R.string.one_position)
          position.isOpenEnded -> stringResource(R.string.no_end_set)
          else -> stringResource(R.string.until_time, clock(position.endsAt))
        }
    Fact(stringResource(R.string.shares_with_you_now), end, Modifier.weight(1f))
  }
}

@Composable
private fun Fact(label: String, value: String, modifier: Modifier) =
    Column(
        modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(14.dp))
            .background(Kit.surfaceSunken)
            .padding(12.dp)
            .semantics(mergeDescendants = true) {},
    ) {
      Text(label, style = Kit.caption)
      Text(value, style = Kit.data.copy(fontSize = 16.sp, lineHeight = 24.sp))
    }

@Composable
private fun MySharing(friends: Friends, friend: Friend, onOpen: (isChanging: Boolean) -> Unit) {
  val now = rememberNow()
  val shares by friends.live.shares.collectAsStateWithLifecycle()
  val share = shares.firstOrNull { it.friendId == friend.id && !it.isStopped && it.until > now }
  val isLive = share?.isLive == true
  Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      val mine =
          when {
            share == null -> stringResource(R.string.friend_cannot_see_you, friend.name)
            isLive -> stringResource(R.string.friend_sees_you, friend.name, until(share))
            share.sent == null -> stringResource(R.string.sending_once)
            else -> stringResource(R.string.friend_got_position, friend.name, Format.time(share.sent.at))
          }
      Text(mine, style = Kit.label)
      Text(stringResource(R.string.your_sharing, friend.name), style = Kit.caption)
    }
    QuietButton(stringResource(if (isLive) R.string.change else R.string.share), { onOpen(isLive) })
  }
}

/** The newest position that Android has. While the map is open it asks for new ones by itself. */
@SuppressLint("MissingPermission")
private fun Context.lastPosition(now: Long): Location? {
  val manager = getSystemService(LocationManager::class.java)
  return manager.allProviders
      .mapNotNull { manager.getLastKnownLocation(it) }
      .maxByOrNull { it.time }
      ?.takeIf { now - it.time < OLD_MILLIS }
}
