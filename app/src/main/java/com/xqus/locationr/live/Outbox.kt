package com.xqus.locationr.live

import com.xqus.locationr.track.distanceMeters
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

/** A position as the phone measured it. */
data class Fix(
    val latitude: Double,
    val longitude: Double,
    /** NaN if unknown. */
    val accuracyMeters: Float,
    val measuredAt: Long,
    /** The user chose to be followed closely. */
    val isClose: Boolean = false,
)

/** What a friend was last sent, and when. */
data class Sent(val fix: Fix, val at: Long)

/** One friend who can see this phone. */
data class Share(
    val friendId: String,
    val friendName: String,
    val relay: String,
    /** With a friend who still uses version 1. The others have a [Line]. */
    val channel: Channel?,
    /** When it ends, or [OPEN_ENDED]. */
    val until: Long,
    /** One position and nothing after it. */
    val isOnce: Boolean = false,
    /** The user has stopped it, but the relay has not been told yet. */
    val isStopped: Boolean = false,
    val sent: Sent? = null,
    /** Something else than the position is new, which the friend should know at once. */
    val hasNews: Boolean = false,
    /** When a repeat was left out, because the phone could not know that it is still there. */
    val skippedAt: Long = 0,
    /** Until when the relay may hold a message, also one that it did not confirm. */
    val heldUntil: Long = 0,
    /** Requests in a row that failed, and when the last one did. */
    val failures: Int = 0,
    val failedAt: Long = 0,
    /** When the user chose [until], or 0 if that was not kept. */
    val since: Long = 0,
) {
  /** True while new positions are sent to the friend. */
  val isLive
    get() = !isOnce && !isStopped

  internal fun isOver(now: Long) = (if (isStopped) heldUntil else until) <= now

  /** When the next request should be made, or null if nothing is planned. */
  internal fun dueAt(newest: Fix?): Long? {
    val wanted =
        when {
          isStopped -> 0
          sent == null -> if (newest == null) return null else 0
          isOnce -> return null
          hasNews -> 0
          newest != null && hasMoved(sent.fix, newest) -> sent.at + leastMillis(sent.fix, newest)
          else -> max(sent.at, skippedAt) + REPEAT_MILLIS
        }
    return if (failures == 0) wanted else max(wanted, failedAt + pause(failures))
  }

  /** True if there is nothing to tell but that the phone is still there. */
  internal fun isRepeat(newest: Fix?) =
      isLive && sent != null && !hasNews && (newest == null || !hasMoved(sent.fix, newest))

  /** True if a repeat is due so soon that it should not wake the phone once more. */
  internal fun canJoin(newest: Fix?, now: Long) =
      failures == 0 && isRepeat(newest) && checkNotNull(dueAt(newest)) <= now + JOIN_MILLIS

  companion object {
    const val OPEN_ENDED = Long.MAX_VALUE
    /** How long a friend sees a position that was sent once. */
    const val ONCE_MILLIS = 60 * 60_000L

    /** A friend is sent a new position after this far, */
    const val LEAST_METERS = 50.0
    /** but not more often than this, */
    const val LEAST_MILLIS = 60_000L
    /** unless it went this far, which is faster than on foot, */
    const val FAR_METERS = 250.0
    /** or is followed closely. Then this is the limit, as often as OwnTracks in its Move mode, */
    const val CLOSE_MILLIS = 10_000L
    /** and after this long also if the phone lies still. */
    const val REPEAT_MILLIS = 15 * 60_000L
    /** Repeats that are due within this time are sent together. */
    const val JOIN_MILLIS = 7 * 60_000L

    /** Compared with what the friend has, and not with the last fix, so that slow movement adds up. */
    internal fun hasMoved(from: Fix, to: Fix) = isAway(from, to, LEAST_METERS)

    private fun isAway(from: Fix, to: Fix, meters: Double): Boolean {
      val noise = if (to.accuracyMeters.isNaN()) 0.0 else to.accuracyMeters.toDouble()
      return distanceMeters(from.latitude, from.longitude, to.latitude, to.longitude) >= max(meters, noise)
    }

    private fun leastMillis(from: Fix, to: Fix) =
        if (to.isClose || isAway(from, to, FAR_METERS)) CLOSE_MILLIS else LEAST_MILLIS

    /** The wait after a failure at [failedAt]. What need not wake the phone should not keep it awake either. */
    internal fun pause(failures: Int, failedAt: Long, urgentUntil: Long) =
        if (failedAt < urgentUntil) pause(failures) else 6 * 60 * 60_000L

    /** 1, 2, 4, 8 and then 15 minutes. */
    internal fun pause(failures: Int) = min(60_000L shl min(failures - 1, 4), REPEAT_MILLIS)
  }
}

/** Where a friend's messages are, and what one that ends the friendship starts with. */
internal class Box(val relay: String, val mailbox: ByteArray, val endProof: ByteArray)

/**
 * What the phone needs to send to one friend in version 2, and to find out that the friend has ended
 * it. It is here also when nothing is shared.
 */
internal data class Line(
    val friendId: String,
    /** The relay that the friend was told of. */
    val relay: String,
    val sending: Sending,
    /** What ends the friendship from this side. */
    val endProof: ByteArray,
    val theirs: Box,
    /** The friend has read something from this phone. */
    val isConfirmed: Boolean = false,
    /** When an accept message should be sent, unless a position does it before, or null. */
    val acceptAt: Long? = null,
    /** It is sent once a day until the friend has read one, but not after this. */
    val repeatUntil: Long = 0,
    val acceptedAt: Long = 0,
    /** Until when it is worth waking the phone for. */
    val urgentUntil: Long = 0,
    /** When the friend's mailbox was last looked in for the end. */
    val checkedAt: Long = 0,
    val failures: Int = 0,
    val failedAt: Long = 0,
) {
  /** After something was sent that the friend can answer. */
  internal fun afterSending(time: Long) =
      copy(
          acceptAt = (time + AGAIN).takeIf { !isConfirmed && it < repeatUntil },
          acceptedAt = time,
          failures = 0,
      )

  /** Asks for an accept message, at most once a day. */
  internal fun wantsAccept(time: Long) =
      if (acceptAt == null) copy(acceptAt = max(time, acceptedAt + AGAIN)) else this
}

/** Something to put or delete that is not for a friend's eyes: a request, an end, or what is left. */
internal data class Errand(
    val friendId: String,
    val relay: String,
    val mailbox: ByteArray,
    /** Null to delete what is there. */
    val message: ByteArray?,
    /** When to give up. */
    val until: Long,
    /** Until when it is worth waking the phone for. */
    val urgentUntil: Long,
    /** Once a day until it is taken away, or until the friend's own end is found in [theirs]. */
    val isRepeated: Boolean = false,
    val theirs: Box? = null,
    val doneAt: Long = 0,
    val failures: Int = 0,
    val failedAt: Long = 0,
    /** It asks someone to be a friend. */
    val isRequest: Boolean = false,
) {
  internal fun dueAt(): Long {
    val wanted = if (doneAt == 0L) 0 else doneAt + AGAIN
    return if (failures == 0) wanted else max(wanted, failedAt + Share.pause(failures, failedAt, urgentUntil))
  }
}

internal const val DAY = 24 * 60 * 60_000L

/** What is repeated "once a day" must be there before the relay lets go of the one before it. */
internal const val AGAIN = 20 * 60 * 60_000L

/**
 * Decides what is sent to whom, and when. It costs battery to be wrong here, so it knows nothing
 * of Android and is tested with a made-up clock. Not thread safe.
 *
 * @param store must have written the state when it returns, or a key could be used twice. It throws an
 *   [IOException] if it can't
 */
internal class Outbox(
    private val post: Post,
    private val store: (State) -> Unit = {},
    private val now: () -> Long,
) {
  /** All that has to survive a restart. */
  data class State(
      val shares: List<Share> = emptyList(),
      val lines: List<Line> = emptyList(),
      val errands: List<Errand> = emptyList(),
      /** Friends who have ended it, which the vault must be told when it is open. */
      val ended: Set<String> = emptySet(),
  )

  /** What the relay had. Null in it if the mailbox was empty. */
  class Answer(val message: ByteArray?)

  /** The requests. They wait for the network. */
  interface Post {
    fun isOnline(): Boolean

    /** True if the phone would notice that it moves. */
    fun isWatching(): Boolean

    /** The phone as it is now, and how it moved at the time of the position. */
    fun details(measuredAt: Long): PhoneDetails

    /** False if it failed. */
    fun put(relay: String, mailbox: ByteArray, message: ByteArray, seconds: Long, isPosition: Boolean): Boolean

    /** False if it failed. */
    fun delete(relay: String, mailbox: ByteArray): Boolean

    /** Null if it failed. */
    fun get(relay: String, mailbox: ByteArray): Answer?
  }

  var state = State()
    private set

  private var stored = state

  var shares: List<Share>
    get() = state.shares
    private set(value) {
      if (value != state.shares) state = state.copy(shares = value)
    }

  /** The last position that the phone found. */
  var newest: Fix? = null
    private set

  /** Something should be sent, but the phone has no network. */
  var isOffline = false
    private set

  fun restore(from: State) {
    state = from
    stored = from
  }

  /** Writes what has changed. False if the disk is full, and then nothing may be sent with new keys. */
  fun save(): Boolean {
    if (state === stored) return true
    try {
      store(state)
    } catch (_: IOException) {
      return false
    }
    stored = state
    return true
  }

  fun edit(change: (Share) -> Share) {
    shares = shares.map(change)
  }

  /** Replaces what was shared with the same friend before. */
  fun start(share: Share) {
    val before = shares.firstOrNull { it.friendId == share.friendId }
    shares = shares - setOfNotNull(before) + share.copy(heldUntil = before?.heldUntil ?: 0)
  }

  /** Changes the end of what is shared now, and tells the friend. */
  fun extend(friendId: String, until: Long) = edit {
    if (it.friendId == friendId && it.isLive) it.copy(until = until, hasNews = true, failures = 0) else it
  }

  fun stop(which: (Share) -> Boolean) = edit {
    if (which(it) && !it.isStopped) it.copy(isStopped = true, failures = 0) else it
  }

  fun line(friendId: String) = state.lines.firstOrNull { it.friendId == friendId }

  fun editLine(friendId: String, change: (Line) -> Line) {
    state = state.copy(lines = state.lines.map { if (it.friendId == friendId) change(it) else it })
  }

  /** From now on version 2 is used with this friend, also for what is shared already. */
  fun open(line: Line) {
    state = state.copy(lines = state.lines.filterNot { it.friendId == line.friendId } + line)
    val before = shares.firstOrNull { it.friendId == line.friendId } ?: return
    // The friend could not read what was sent with other keys of version 2.
    if (before.channel == null) {
      return edit { if (it === before) it.copy(relay = line.relay, hasNews = true, failures = 0) else it }
    }
    // A single position that was sent is gone within the hour.
    val old = before.channel.takeUnless { before.isOnce && before.sent != null } ?: return
    add(Errand(line.friendId, before.relay, old.mailbox, null, before.heldUntil, before.heldUntil))
    shares =
        shares.mapNotNull {
          when {
            it !== before -> it
            it.isStopped -> null
            else -> it.copy(relay = line.relay, channel = null, hasNews = true, heldUntil = 0, failures = 0)
          }
        }
  }

  /** Nothing more is sent to this friend but what is in the errands. */
  fun close(friendId: String) {
    state =
        state.copy(
            shares = state.shares.filterNot { it.friendId == friendId && it.channel == null },
            lines = state.lines.filterNot { it.friendId == friendId },
        )
  }

  /** Ends the friendship from this side, and goes on until the friend's phone has answered. */
  fun end(line: Line) {
    val held = shares.filter { it.friendId == line.friendId }.maxOfOrNull { it.heldUntil } ?: 0
    close(line.friendId)
    end(line.friendId, line.relay, line.sending.mailbox, line.endProof, line.theirs, held)
  }

  /** @param held until when the friend can read the last position, if this does not replace it */
  fun end(friendId: String, relay: String, mailbox: ByteArray, endProof: ByteArray, theirs: Box, held: Long) {
    val time = now()
    val message = Friendship.end(endProof)
    add(Errand(friendId, relay, mailbox, message, time + END_MILLIS, max(held, time + HOUR), true, theirs))
  }

  /** True if the user has ended the friendship that sends there. */
  fun isEnding(mailbox: ByteArray) = state.errands.any { it.theirs != null && it.mailbox.contentEquals(mailbox) }

  /** Works also while the vault is locked. */
  fun endAll() {
    stop { true }
    state.lines.forEach(::end)
    // Nobody may become a friend of a key that is about to be deleted.
    val requests = state.errands.filter { it.isRequest }
    state = state.copy(errands = state.errands - requests.toSet(), ended = emptySet())
    val time = now()
    requests.forEach { add(Errand(it.friendId, it.relay, it.mailbox, null, time + DAY, time + HOUR)) }
  }

  fun add(errand: Errand) {
    if (errand.until > now()) state = state.copy(errands = state.errands + errand)
  }

  fun dropErrand(mailbox: ByteArray) {
    state = state.copy(errands = state.errands.filterNot { it.mailbox.contentEquals(mailbox) })
  }

  /** The friend has ended it. This phone answers with its own end once, so that the friend's can stop. */
  fun onEnded(friendId: String) {
    val line = line(friendId)
    close(friendId)
    if (line != null) {
      val until = now() + DAY
      add(Errand(friendId, line.relay, line.sending.mailbox, Friendship.end(line.endProof), until, now() + HOUR))
    }
    state = state.copy(ended = state.ended + friendId)
  }

  fun forgetEnded(friendId: String) {
    if (friendId in state.ended) state = state.copy(ended = state.ended - friendId)
  }

  /** True if this makes a request due earlier than [plannedAt], or if the alarm for one is late. */
  fun offer(fix: Fix, plannedAt: Long?): Boolean {
    if (fix.measuredAt < (newest?.measuredAt ?: Long.MIN_VALUE)) return false
    newest = fix
    val time = now()
    val due = nextAt()
    if (due != null && (due <= time || due < (plannedAt ?: Long.MAX_VALUE))) return true
    // The phone is awake now, so this is the time for what has no alarm of its own.
    return hasChores(time) && post.isOnline()
  }

  private fun hasChores(time: Long) = state.errands.any { it.dueAt() <= time } || state.lines.any { it.isDue(time) }

  /** The network is back, so what failed can soon be tried again. */
  fun onOnline() {
    edit { it.copy(failures = min(it.failures, 1)) }
    state =
        state.copy(
            lines = state.lines.map { if (it.failures > 1) it.copy(failures = 1) else it },
            errands = state.errands.map { if (it.failures > 1) it.copy(failures = 1) else it },
        )
  }

  /** Makes the requests that are due. */
  fun work() {
    val time = now()
    shares = shares.filterNot { it.isOver(time) || it.channel == null && line(it.friendId) == null }
    if (state.errands.any { it.until <= time }) {
      state = state.copy(errands = state.errands.filter { it.until > time })
    }
    if (!post.isWatching()) {
      edit { if (it.isRepeat(newest) && it.isDue(time)) it.copy(skippedAt = time) else it }
    }
    val due = shares.filter { it.isDue(time) }
    val isOnline = (due.isNotEmpty() || hasChores(time)) && post.isOnline()
    isOffline = !isOnline && (due.isNotEmpty() || urgentAt(time)?.let { it <= time } == true)
    if (isOnline) {
      val joining =
          if (due.isNotEmpty() && post.isWatching()) shares.filter { it !in due && it.canJoin(newest, time) }
          else emptyList()
      (due + joining).forEach(::request)
      state.errands.filter { it.dueAt() <= time }.forEach(::run)
      state.lines.filter { it.isDue(time) }.forEach(::accept)
    }
    save()
  }

  private fun Share.isDue(time: Long) = dueAt(newest)?.let { it <= time } == true

  /** When an accept message is due. A position says the same, and must not be replaced by one. */
  private fun Line.dueAt(): Long? {
    val wanted = acceptAt ?: return null
    if (shares.any { it.friendId == friendId && it.channel == null }) return null
    return if (failures == 0) wanted else max(wanted, failedAt + Share.pause(failures, failedAt, urgentUntil))
  }

  private fun Line.isDue(time: Long) = dueAt()?.let { it <= time } == true

  /** The earliest of the errands and accept messages that may wake the phone. */
  private fun urgentAt(time: Long): Long? {
    val errands = state.errands.filter { it.doneAt == 0L }.map { it.dueAt() to it.urgentUntil }
    val accepts = state.lines.mapNotNull { line -> line.dueAt()?.let { it to line.urgentUntil } }
    return (errands + accepts).filter { (at, until) -> max(at, time) < until }.minOfOrNull { it.first }
  }

  /** When [work] has something to send, or null. While offline, a rare look is enough. */
  fun nextAt(): Long? {
    val next = (shares.mapNotNull { it.dueAt(newest) } + listOfNotNull(urgentAt(now()))).minOrNull() ?: return null
    return if (isOffline) max(next, now() + Share.REPEAT_MILLIS) else next
  }

  /** When [work] has something to forget, or null. */
  fun overAt(): Long? =
      shares.minOfOrNull { if (it.isStopped) it.heldUntil else it.until }?.takeIf { it != Share.OPEN_ENDED }

  private fun request(share: Share) {
    val time = now()
    val line = if (share.channel == null) line(share.friendId) ?: return else null
    val done = if (share.isStopped) null else share.withPosition(time)
    val seconds = done?.let { (it.first.heldUntil - time) / 1000 } ?: 0
    val worked =
        when {
          done != null && line != null -> send(line, done.second.encode(), seconds, isPosition = true)
          done != null -> {
            val channel = checkNotNull(share.channel)
            post.put(share.relay, channel.mailbox, channel.seal(done.second), seconds, isPosition = true)
          }
          // The friend must still get to know that this phone is there.
          line != null && !line.isConfirmed -> sendAccept(line)
          else -> post.delete(share.relay, line?.sending?.mailbox ?: checkNotNull(share.channel).mailbox)
        }
    val after =
        when {
          !worked ->
              share.copy(
                  failures = share.failures + 1,
                  failedAt = now(),
                  // The relay may have got it, and only its answer was lost.
                  heldUntil = max(share.heldUntil, done?.first?.heldUntil ?: 0),
              )
          else -> done?.first
        }
    shares = shares.mapNotNull { if (it === share) after else it }
    if (worked && done != null && line != null) {
      editLine(line.friendId) { it.afterSending(time) }
      lookForEnd(line.friendId)
    }
  }

  /** The key is used up before the message leaves the phone. */
  private fun send(line: Line, body: ByteArray, seconds: Long, isPosition: Boolean): Boolean {
    val sealed = line.sending.seal(body)
    editLine(line.friendId) { it.copy(sending = sealed.next) }
    return save() && post.put(line.relay, line.sending.mailbox, sealed.message, seconds, isPosition)
  }

  private fun sendAccept(line: Line): Boolean {
    val time = now()
    val worked = send(line, Content.Accept(time, time + DAY).encode(), DAY / 1000, isPosition = false)
    if (worked) editLine(line.friendId) { it.afterSending(time) }
    return worked
  }

  private fun accept(line: Line) {
    if (!sendAccept(line)) {
      editLine(line.friendId) { it.copy(failures = it.failures + 1, failedAt = now()) }
    }
  }

  /** The radio is on now, and the app may not be opened for a long time. */
  private fun lookForEnd(friendId: String) {
    val line = line(friendId) ?: return
    val time = now()
    if (time - line.checkedAt < HOUR) return
    val answer = post.get(line.theirs.relay, line.theirs.mailbox)
    if (answer?.message != null && Reading.isEnd(answer.message, line.theirs.endProof)) onEnded(friendId)
    else editLine(friendId) { it.copy(checkedAt = time) }
  }

  private fun run(errand: Errand) {
    val time = now()
    var isOver = false
    var worked = true
    if (errand.doneAt > 0 && errand.theirs != null) {
      // Their relay may be gone for good, which is no reason to stop telling the friend.
      val message = post.get(errand.theirs.relay, errand.theirs.mailbox)?.message
      isOver = message != null && Reading.isEnd(message, errand.theirs.endProof)
    }
    if (!isOver) {
      worked =
          if (errand.message == null) post.delete(errand.relay, errand.mailbox)
          else {
            val seconds = min(errand.until - time, DAY) / 1000
            post.put(errand.relay, errand.mailbox, errand.message, seconds, isPosition = false)
          }
      isOver = worked && !errand.isRepeated
    }
    val after =
        when {
          isOver -> null
          worked -> errand.copy(doneAt = time, failures = 0)
          else -> errand.copy(failures = errand.failures + 1, failedAt = now())
        }
    state = state.copy(errands = state.errands.mapNotNull { if (it === errand) after else it })
  }

  /** The share as it is once the position has been sent, and that position. */
  private fun Share.withPosition(time: Long): Pair<Share, LivePosition> {
    val fix = newest ?: checkNotNull(sent).fix
    val ends = if (isOnce) time + Share.ONCE_MILLIS else until
    // The relay keeps nothing longer than a day.
    val held = min(ends, time + DAY)
    val isRepeat = sent != null && !Share.hasMoved(sent.fix, fix) && post.isWatching()
    val details = post.details(fix.measuredAt)
    val isMotionOld = isRepeat || time - fix.measuredAt > MOTION_MILLIS
    val position =
        LivePosition(
            fix.latitude,
            fix.longitude,
            fix.accuracyMeters,
            fix.measuredAt,
            time,
            held,
            isRepeat = isRepeat,
            isOpenEnded = until == Share.OPEN_ENDED,
            isOnce = isOnce,
            details = if (isMotionOld) details.copy(speedKmh = null, course = null) else details,
        )
    return copy(until = ends, sent = Sent(fix, time), hasNews = false, heldUntil = held, failures = 0) to position
  }

  companion object {
    /** After this long, one phone gives up telling the other. */
    const val END_MILLIS = 30 * DAY
    private const val HOUR = 60 * 60_000L
    /** Speed and course say nothing about now when the position is older than this. */
    private const val MOTION_MILLIS = 2 * 60_000L
  }
}
