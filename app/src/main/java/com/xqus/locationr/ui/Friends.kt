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
import com.xqus.locationr.live.Circle
import com.xqus.locationr.live.Friendship
import com.xqus.locationr.live.Incoming
import com.xqus.locationr.live.Invite
import com.xqus.locationr.live.LivePosition
import com.xqus.locationr.live.LiveSharing
import com.xqus.locationr.live.Outbox
import com.xqus.locationr.live.Protocol
import com.xqus.locationr.live.RelayMonitor
import com.xqus.locationr.live.Settings
import com.xqus.locationr.live.Share
import com.xqus.locationr.live.VaultLockedException
import com.xqus.locationr.live.Watcher
import com.xqus.locationr.vault.Friend
import com.xqus.locationr.vault.Vault
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** The friends, those who want to be, and where they are. It lives only as long as the app is unlocked. */
@Stable
class Friends(
    private val vault: Vault,
    val live: LiveSharing,
    val settings: Settings,
    val monitor: RelayMonitor,
) {
  /** Also those who were asked, and notes about those who no longer are. */
  internal var all by mutableStateOf(emptyList<Friend>())
    private set

  val friends
    get() = all.filter { it.isFriend }

  /** Those who wait for the user to approve. */
  internal var requests by mutableStateOf(emptyList<Incoming>())
    private set

  /** Null until it is loaded. */
  private var myKey by mutableStateOf<ByteArray?>(null)

  /** Moves on with each fetch, so that the ages on the screen do too. */
  var now by mutableStateOf(System.currentTimeMillis())
    private set

  private val positions = mutableStateMapOf<String, LivePosition>()
  /** When the newest message of version 1 from each friend was sent. An older one is someone replaying it. */
  private val newest = HashMap<String, Long>()
  private val channels = HashMap<String, Channels>()
  private var lookedAt = 0L
  private val movedLookedAt = HashMap<String, Long>()
  /** Relays that have to be asked for news. */
  private val oldRelays = mutableSetOf<String>()

  fun positionOf(friend: Friend): LivePosition? = positions[friend.id]?.takeIf { it.endsAt > now }

  /** The same 60 digits as on the friend's phone. */
  fun fingerprint(publicKey: ByteArray): String? = myKey?.let { Friendship.fingerprint(it, publicKey) }

  /** At each unlock. */
  internal suspend fun load() {
    live.withCircle { open(settings.relay, settings.name) }
    live.workNow()
    refresh()
  }

  private suspend fun refresh() =
      withContext(Dispatchers.IO) {
        try {
          val book = vault.book
          myKey = book.identity().publicKey
          requests = book.requests().filterNot { it.isApproved }
          all = book.friends()
        } catch (_: VaultLockedException) {
          // This is about to go away.
        }
      }

  /** The code to show, which lets one friend ask. */
  suspend fun invite(name: String): Invite? =
      live.withCircle { code(settings.relay) }?.let { code ->
        withContext(Dispatchers.IO) { myKey ?: ifOpen { vault.book.identity().publicKey } }
            ?.let { Invite(it, code.token, code.relay, name) }
      }

  suspend fun isMe(publicKey: ByteArray): Boolean {
    if (myKey == null) refresh()
    return myKey.contentEquals(publicKey)
  }

  internal suspend fun ask(invite: Invite, name: String): Circle.Asked? =
      live.withCircle { ask(invite, name, settings.relay, settings.name) }.also { refresh() }

  /** Null if the friend's relay could not be asked whether the request still stands. */
  internal suspend fun approve(incoming: Incoming, name: String): Circle.Approved? {
    val start = live.withCircle { prepare(incoming) } ?: return null
    val answer = look(incoming.request.relay, start.fromFriend.mailbox) ?: return null
    return live.withCircle { approve(incoming, start, answer.message, name, settings.relay) }.also { refresh() }
  }

  internal suspend fun decline(incoming: Incoming) {
    live.withCircle { decline(incoming, settings.relay) }
    refresh()
  }

  /** Ends the friendship, takes a request back, or clears a note. */
  suspend fun remove(friend: Friend) {
    live.withCircle { remove(friend.id) }
    positions -= friend.id
    refresh()
  }

  suspend fun verify(friend: Friend, isVerified: Boolean) {
    live.withCircle { verify(friend.id, isVerified) }
    refresh()
  }

  suspend fun share(friend: Friend, until: Long) = start(friend, until, isOnce = false)

  /** The next position that [live] is given, and none after it. */
  suspend fun shareOnce(friend: Friend) =
      start(friend, System.currentTimeMillis() + Share.ONCE_MILLIS, isOnce = true)

  private suspend fun start(friend: Friend, until: Long, isOnce: Boolean) {
    val now = System.currentTimeMillis()
    val line = live.state.value.lines.firstOrNull { it.friendId == friend.id }
    if (line != null) {
      live.start(Share(friend.id, friend.name, line.relay, null, until, isOnce, since = now))
      return
    }
    if (friend.stage != Friend.Stage.Old) return
    val channel = withContext(Dispatchers.IO) { channels(friend)?.toFriend } ?: return
    live.start(Share(friend.id, friend.name, settings.relay, channel, until, isOnce, since = now))
  }

  /** Looks for requests to this phone. */
  internal suspend fun lookForRequests() {
    if (!monitor.isOnline()) return
    lookedAt = System.currentTimeMillis()
    val looks = live.withCircle { looks(settings.relay) } ?: return
    for (look in looks) {
      val message = look(look.relay, look.mailbox)?.message ?: continue
      live.withCircle { onRequest(look, message) }
    }
    approveAgain()
    if (looks.isNotEmpty()) refresh()
  }

  private suspend fun approveAgain() {
    // The user has said yes to these before.
    val approved = withContext(Dispatchers.IO) { ifOpen { vault.book.requests() } }.orEmpty().filter { it.isApproved }
    for (request in approved) {
      if (live.withCircle { isNotYet(request) } != false) continue
      // The answer to the user's own request may have come in the meantime.
      val asked = live.withCircle { sources() }.orEmpty().firstOrNull { it.friend.id == request.friendId }
      if (asked?.friend?.stage == Friend.Stage.Asked && !fetch(asked)) continue
      approve(request, request.request.name)
    }
    if (approved.isNotEmpty()) refresh()
  }

  internal suspend fun lookNowAndThen() {
    if (System.currentTimeMillis() - lookedAt >= REQUEST_MILLIS) lookForRequests()
  }

  internal fun watcher(scope: CoroutineScope) = Watcher(scope, oldRelays, monitor::stream)

  /** Has the [watcher] listen for all news, and asks for what it can't get. */
  internal suspend fun fetch(watcher: Watcher) = coroutineScope {
    now = System.currentTimeMillis()
    if (!monitor.isOnline()) return@coroutineScope
    val sources = live.withCircle { sources() } ?: return@coroutineScope
    val looks = live.withCircle { looks(settings.relay) }.orEmpty()
    watcher.follow(sources.mapNotNull(::target) + looks.map(::target))
    watcher.settle()
    val others = sources.filterNot { it.mailbox != null && watcher.isLive(it.friend.relay, it.mailbox) }
    if (others.isEmpty()) return@coroutineScope
    others.map { async(Dispatchers.IO) { fetch(it) } }.awaitAll()
    now = System.currentTimeMillis()
    refresh()
  }

  /** Null for a friend who may use version 1. Which of the two mailboxes counts then takes asking. */
  private fun target(source: Circle.Source): Watcher.Target? {
    if (source.mailbox == null || source.isOldAllowed) return null
    return Watcher.Target(source.friend.relay, source.mailbox) { message ->
      onAnswer(source.friend, message)
      now = System.currentTimeMillis()
      refresh()
    }
  }

  private fun target(look: Circle.Look) =
      Watcher.Target(look.relay, look.mailbox) { message ->
        if (message != null) {
          live.withCircle { onRequest(look, message) }
          approveAgain()
          refresh()
        }
      }

  /** Only from this friend, for whom the user waits. */
  internal suspend fun fetch(friend: Friend) {
    if (!monitor.isOnline()) return
    val source = live.withCircle { sources() }?.firstOrNull { it.friend.id == friend.id } ?: return
    fetch(source)
    refresh()
  }

  /** The map was opened. */
  internal fun onOpened() = synchronized(movedLookedAt) { movedLookedAt.clear() }

  /** Whether a friend of version 1 has moved to version 2 is not worth a request each time. */
  private fun canHaveMoved(friend: Friend): Boolean =
      synchronized(movedLookedAt) {
        val time = System.currentTimeMillis()
        (time - (movedLookedAt[friend.id] ?: 0) >= REQUEST_MILLIS).also { if (it) movedLookedAt[friend.id] = time }
      }

  /**
   * Without an answer the last position stays, and its age tells how old it is.
   *
   * @return false if the relay did not answer
   */
  private suspend fun fetch(source: Circle.Source): Boolean {
    val friend = source.friend
    // Until it is known that the friend has moved, version 1 has the news.
    val isOldFirst = friend.stage == Friend.Stage.Old
    if (isOldFirst) {
      val position = fetchOld(friend).getOrElse { return false }
      if (position != null || source.mailbox == null || !canHaveMoved(friend)) {
        show(friend, position)
        return true
      }
    }
    if (source.mailbox == null) return true
    val answer = look(friend.relay, source.mailbox) ?: return false
    if (answer.message == null && source.isOldAllowed && !isOldFirst) {
      show(friend, fetchOld(friend).getOrElse { return false })
    } else {
      onAnswer(friend, answer.message)
    }
    return true
  }

  /** What was in the friend's mailbox of version 2. */
  private suspend fun onAnswer(friend: Friend, message: ByteArray?) {
    if (message != null) {
      show(friend, live.withCircle { onMessage(friend.id, message) })
    } else {
      live.withCircle { onNothing(friend.id) }
      show(friend, null)
    }
  }

  private suspend fun show(friend: Friend, position: LivePosition?) =
      withContext(Dispatchers.Main) {
        if (position == null) {
          positions -= friend.id
        } else {
          positions[friend.id] = position
          monitor.onReceived(friend.relay, friend.id, position.sentAt)
        }
      }

  private fun fetchOld(friend: Friend): Result<LivePosition?> {
    val channel = channels(friend)?.fromFriend ?: return Result.success(null)
    val message =
        try {
          monitor.relay(friend.relay).get(channel.mailbox)
        } catch (e: IOException) {
          return Result.failure(e)
        }
    val position = message?.let(channel::open)?.takeIf { it.endsAt > System.currentTimeMillis() }
    synchronized(newest) {
      if (position != null && position.sentAt < (newest[friend.id] ?: 0)) return Result.success(null)
      if (position != null) newest[friend.id] = position.sentAt
    }
    return Result.success(position)
  }

  /** Null if the relay did not answer. */
  private suspend fun look(relay: String, mailbox: ByteArray): Outbox.Answer? =
      withContext(Dispatchers.IO) {
        try {
          Outbox.Answer(monitor.relay(relay).get(mailbox))
        } catch (_: IOException) {
          null
        }
      }

  private fun channels(friend: Friend): Channels? =
      synchronized(channels) {
        channels[friend.id]
            ?: ifOpen { Protocol.channels(vault.book.identity(), friend.publicKey) }?.also { channels[friend.id] = it }
      }

  private fun <T> ifOpen(read: () -> T): T? =
      try {
        read()
      } catch (_: VaultLockedException) {
        null
      }
}

@Composable
fun rememberFriends(vault: Vault): Friends {
  val app = LocalContext.current.applicationContext as LocationrApp
  val friends = remember { Friends(vault, app.live, app.settings, app.monitor) }
  LaunchedEffect(friends) { friends.load() }
  return friends
}

/**
 * Gets news from the relays, only while the map is on the screen. It comes at once from those that can
 * keep a connection open. The others are asked every 30 seconds. Also checks the own relay.
 */
@Composable
fun FetchWhileVisible(friends: Friends) {
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  // A new friend should not have to wait for the next round.
  LaunchedEffect(friends, friends.all.map { it.id to it.stage }) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      try {
        friends.onOpened()
        // A connection on a network that is gone would only look open.
        friends.monitor.networks().collectLatest {
          coroutineScope {
            val watcher = friends.watcher(this)
            while (true) {
              friends.fetch(watcher)
              friends.lookNowAndThen()
              withContext(Dispatchers.IO) { friends.monitor.run { if (needsCheck()) check() } }
              delay(FETCH_MILLIS)
            }
          }
        }
      } finally {
        friends.monitor.save()
      }
    }
  }
}

/** While the user waits for someone beside them, who is about to send a request or an answer. */
@Composable
internal fun LookOften(friends: Friends, look: suspend Friends.() -> Unit) {
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(friends) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      while (true) {
        friends.look()
        delay(OFTEN_MILLIS)
      }
    }
  }
}

private const val FETCH_MILLIS = 30_000L

private const val REQUEST_MILLIS = 5 * 60_000L

private const val OFTEN_MILLIS = 5_000L

fun friendPins(friends: Friends): List<FriendPin> =
    friends.friends.mapNotNull { friend ->
      friends.positionOf(friend)?.let {
        FriendPin(friend.id, friend.name, it.latitude, it.longitude, isOld = friends.now - seenAt(it) > OLD_MILLIS)
      }
    }

/** A repeat says that the friend was still there when it was sent. */
private fun seenAt(position: LivePosition) = if (position.isRepeat) position.sentAt else position.measuredAt

/** How long ago the friend was known to be there. */
@Composable
fun age(position: LivePosition, now: Long): String {
  val minutes = ((now - seenAt(position)) / 60_000).toInt()
  return when {
    minutes < 1 -> stringResource(R.string.age_now)
    minutes < 60 -> stringResource(R.string.age_minutes, minutes)
    else -> stringResource(R.string.age_hours, minutes / 60)
  }
}
