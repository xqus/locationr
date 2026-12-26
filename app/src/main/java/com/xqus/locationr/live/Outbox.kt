package com.xqus.locationr.live

import com.xqus.locationr.track.distanceMeters
import kotlin.math.max
import kotlin.math.min

/** A position as the phone measured it. */
data class Fix(
    val latitude: Double,
    val longitude: Double,
    /** NaN if unknown. */
    val accuracyMeters: Float,
    val measuredAt: Long,
)

/** What a friend was last sent, and when. */
data class Sent(val fix: Fix, val at: Long)

/** One friend who can see this phone. */
data class Share(
    val friendId: String,
    val friendName: String,
    val relay: String,
    val channel: Channel,
    /** When it ends, or [OPEN_ENDED]. */
    val until: Long,
    /** One position and nothing after it. */
    val isOnce: Boolean = false,
    /** The user has stopped it, but the relay has not been told yet. */
    val isStopped: Boolean = false,
    val sent: Sent? = null,
    /** Until when the relay may hold a message, also one that it did not confirm. */
    val heldUntil: Long = 0,
    /** Requests in a row that failed, and when the last one did. */
    val failures: Int = 0,
    val failedAt: Long = 0,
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
          newest != null && hasMoved(sent.fix, newest) -> sent.at + LEAST_MILLIS
          else -> sent.at + REPEAT_MILLIS
        }
    return if (failures == 0) wanted else max(wanted, failedAt + pause(failures))
  }

  companion object {
    const val OPEN_ENDED = Long.MAX_VALUE
    /** How long a friend sees a position that was sent once. */
    const val ONCE_MILLIS = 60 * 60_000L

    /** A friend is sent a new position after this far, */
    const val LEAST_METERS = 50.0
    /** but never more often than this, */
    const val LEAST_MILLIS = 60_000L
    /** and after this long also if the phone lies still. */
    const val REPEAT_MILLIS = 15 * 60_000L

    /** Compared with what the friend has, and not with the last fix, so that slow movement adds up. */
    private fun hasMoved(from: Fix, to: Fix): Boolean {
      val noise = if (to.accuracyMeters.isNaN()) 0.0 else to.accuracyMeters.toDouble()
      return distanceMeters(from.latitude, from.longitude, to.latitude, to.longitude) >= max(LEAST_METERS, noise)
    }

    /** 1, 2, 4, 8 and then 15 minutes. */
    private fun pause(failures: Int) = min(60_000L shl min(failures - 1, 4), REPEAT_MILLIS)
  }
}

/**
 * Decides what is sent to whom, and when. It costs battery to be wrong here, so it knows nothing
 * of Android and is tested with a made-up clock. Not thread safe.
 */
class Outbox(private val post: Post, private val now: () -> Long) {
  /** The requests. They wait for the network and return false if they failed. */
  interface Post {
    fun isOnline(): Boolean

    fun put(share: Share, position: LivePosition, seconds: Long): Boolean

    fun delete(share: Share): Boolean
  }

  var shares: List<Share> = emptyList()
    private set

  /** The last position that the phone found. */
  var newest: Fix? = null
    private set

  /** Something should be sent, but the phone has no network. */
  var isOffline = false
    private set

  fun restore(stored: List<Share>) {
    shares = stored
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
    if (it.friendId == friendId && it.isLive) it.copy(until = until, sent = null, failures = 0) else it
  }

  fun stop(which: (Share) -> Boolean) = edit {
    if (which(it) && !it.isStopped) it.copy(isStopped = true, failures = 0) else it
  }

  /** True if this makes a request due earlier than [plannedAt]. */
  fun offer(fix: Fix, plannedAt: Long?): Boolean {
    if (fix.measuredAt < (newest?.measuredAt ?: Long.MIN_VALUE)) return false
    newest = fix
    val due = nextAt() ?: return false
    return due < (plannedAt ?: Long.MAX_VALUE)
  }

  /** The network is back, so what failed can soon be tried again. */
  fun onOnline() = edit { it.copy(failures = min(it.failures, 1)) }

  /** Makes the requests that are due. */
  fun work() {
    val time = now()
    shares = shares.filterNot { it.isOver(time) }
    val due = shares.filter { share -> share.dueAt(newest)?.let { it <= time } == true }
    isOffline = due.isNotEmpty() && !post.isOnline()
    if (!isOffline) due.forEach(::request)
  }

  /** When [work] has something to send, or null. While offline, a rare look is enough. */
  fun nextAt(): Long? {
    val next = shares.mapNotNull { it.dueAt(newest) }.minOrNull() ?: return null
    return if (isOffline) max(next, now() + Share.REPEAT_MILLIS) else next
  }

  /** When [work] has something to forget, or null. */
  fun overAt(): Long? =
      shares.minOfOrNull { if (it.isStopped) it.heldUntil else it.until }?.takeIf { it != Share.OPEN_ENDED }

  private fun request(share: Share) {
    val time = now()
    val done = if (share.isStopped) null else share.withPosition(time)
    val worked =
        if (done == null) post.delete(share) else post.put(share, done.second, (done.first.heldUntil - time) / 1000)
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
  }

  /** The share as it is once the position has been sent, and that position. */
  private fun Share.withPosition(time: Long): Pair<Share, LivePosition> {
    val fix = newest ?: checkNotNull(sent).fix
    val ends = if (isOnce) time + Share.ONCE_MILLIS else until
    val held = min(ends, time + MOST_HELD_MILLIS)
    val position =
        LivePosition(
            fix.latitude,
            fix.longitude,
            fix.accuracyMeters,
            fix.measuredAt,
            time,
            held,
            isRepeat = fix == sent?.fix,
            isOpenEnded = until == Share.OPEN_ENDED,
            isOnce = isOnce,
        )
    return copy(until = ends, sent = Sent(fix, time), heldUntil = held, failures = 0) to position
  }

  private companion object {
    /** The relay keeps nothing longer. */
    const val MOST_HELD_MILLIS = 24 * 60 * 60_000L
  }
}
