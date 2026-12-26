package com.xqus.locationr.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.xqus.locationr.LocationrApp
import com.xqus.locationr.R
import com.xqus.locationr.live.Channels
import com.xqus.locationr.live.Invite
import com.xqus.locationr.live.LivePosition
import com.xqus.locationr.live.LiveSharing
import com.xqus.locationr.live.Protocol
import com.xqus.locationr.live.RelayMonitor
import com.xqus.locationr.live.Settings
import com.xqus.locationr.live.Share
import com.xqus.locationr.vault.Friend
import com.xqus.locationr.vault.Vault
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The friends and where they are. It lives only as long as the app is unlocked. */
@Stable
class Friends(
    private val vault: Vault,
    val live: LiveSharing,
    val settings: Settings,
    val monitor: RelayMonitor,
) {
  var all by mutableStateOf(emptyList<Friend>())
    private set

  /** Moves on with each fetch, so that the ages on the screen do too. */
  var now by mutableStateOf(System.currentTimeMillis())
    private set

  private val positions = mutableStateMapOf<String, LivePosition>()
  /** When the newest message of each friend was sent. An older one is someone replaying it. */
  private val newest = HashMap<String, Long>()
  private val channels = HashMap<String, Channels>()

  fun positionOf(friend: Friend): LivePosition? = positions[friend.id]?.takeIf { it.endsAt > now }

  internal suspend fun load() {
    all = withContext(Dispatchers.IO) { vault.friends() }
  }

  suspend fun invite(name: String): Invite? =
      withContext(Dispatchers.IO) { vault.identity()?.let { Invite(it.publicKey, settings.relay, name) } }

  suspend fun save(friend: Friend) {
    withContext(Dispatchers.IO) { vault.saveFriend(friend) }
    live.rename(friend.id, friend.name)
    load()
  }

  suspend fun remove(friend: Friend) {
    live.stop(friend.id)
    withContext(Dispatchers.IO) { vault.removeFriend(friend) }
    positions -= friend.id
    load()
  }

  suspend fun share(friend: Friend, until: Long) = start(friend, until, isOnce = false)

  /** The next position that [live] is given, and none after it. */
  suspend fun shareOnce(friend: Friend) =
      start(friend, System.currentTimeMillis() + Share.ONCE_MILLIS, isOnce = true)

  private suspend fun start(friend: Friend, until: Long, isOnce: Boolean) {
    val channel = withContext(Dispatchers.IO) { channels(friend)?.toFriend } ?: return
    live.start(Share(friend.id, friend.name, settings.relay, channel, until, isOnce))
  }

  internal suspend fun fetch() = coroutineScope {
    now = System.currentTimeMillis()
    if (!monitor.isOnline()) return@coroutineScope
    all.map { friend -> async(Dispatchers.IO) { friend to read(friend) } }
        .awaitAll()
        .forEach { (friend, result) ->
          // Without an answer, the last position stays, and its age tells how old it is.
          result.onSuccess { position ->
            when {
              position == null -> positions -= friend.id
              position.sentAt >= (newest[friend.id] ?: Long.MIN_VALUE) -> {
                newest[friend.id] = position.sentAt
                positions[friend.id] = position
                monitor.onReceived(friend.relay, friend.id, position.sentAt)
              }
            }
          }
        }
    now = System.currentTimeMillis()
  }

  private fun read(friend: Friend): Result<LivePosition?> =
      try {
        val channel = channels(friend)?.fromFriend
        Result.success(channel?.let { monitor.relay(friend.relay).get(it.mailbox)?.let(it::open) })
      } catch (e: IOException) {
        Result.failure(e)
      }

  private fun channels(friend: Friend): Channels? =
      synchronized(channels) {
        channels[friend.id]
            ?: vault.identity()?.let { Protocol.channels(it, friend.publicKey) }?.also { channels[friend.id] = it }
      }
}

@Composable
fun rememberFriends(vault: Vault): Friends {
  val app = LocalContext.current.applicationContext as LocationrApp
  val friends = remember { Friends(vault, app.live, app.settings, app.monitor) }
  LaunchedEffect(friends) { friends.load() }
  return friends
}

/** Asks the relays every 30 seconds, only while the map is on the screen. Also checks the own relay. */
@Composable
fun FetchWhileVisible(friends: Friends) {
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(friends, friends.all) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      try {
        while (true) {
          friends.fetch()
          withContext(Dispatchers.IO) { friends.monitor.run { if (needsCheck()) check() } }
          delay(FETCH_MILLIS)
        }
      } finally {
        friends.monitor.save()
      }
    }
  }
}

/** A friend sends at most once a minute. */
private const val FETCH_MILLIS = 30_000L

@Composable
fun friendMarkers(friends: Friends): List<Marker> =
    friends.all.mapNotNull { friend ->
      friends.positionOf(friend)?.let {
        Marker(it.latitude, it.longitude, Marker.Kind.Friend, "${friend.name}, ${age(it, friends.now)}")
      }
    }

/** How long ago the friend was known to be there. */
@Composable
fun age(position: LivePosition, now: Long): String {
  // A repeat says that the friend was still there when it was sent.
  val seen = if (position.isRepeat) position.sentAt else position.measuredAt
  val minutes = ((now - seen) / 60_000).toInt()
  return when {
    minutes < 1 -> stringResource(R.string.age_now)
    minutes < 60 -> stringResource(R.string.age_minutes, minutes)
    else -> stringResource(R.string.age_hours, minutes / 60)
  }
}
