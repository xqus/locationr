package com.xqus.locationr.live

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.xqus.locationr.BuildConfig
import com.xqus.locationr.LocationrApp
import com.xqus.locationr.R
import com.xqus.locationr.ui.Format
import java.io.IOException
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.owntracks.android.services.Recorder
import org.owntracks.android.services.RecorderNotice

/**
 * Sends the position to the friends who may see it now, also while the app is locked.
 *
 * Everything that touches the network or the stored shares runs one at a time.
 */
class LiveSharing(private val context: Context, private val monitor: RelayMonitor) {
  private val store = ShareStore(context)
  private val oneAtATime = Dispatchers.IO.limitedParallelism(1)
  private val scope = CoroutineScope(SupervisorJob() + oneAtATime)
  private val alarms = context.getSystemService(AlarmManager::class.java)
  private val wakeLock =
      context
          .getSystemService(PowerManager::class.java)
          .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "locationr:live")
          .apply { setReferenceCounted(false) }

  private val _shares = MutableStateFlow(emptyList<Share>())

  /** Also those that were stopped but that the relay does not know of yet. */
  val shares: StateFlow<List<Share>> = _shares

  /** False if the relay could not be reached the last time. */
  val isReachable = MutableStateFlow(true)

  @Volatile private var newest: Location? = null
  private var triedAt = 0L
  private var sentAt = 0L
  private var sentLocation: Location? = null
  private var later: Job? = null

  /** Must run in Application.onCreate, after the recorder is ready. */
  fun init() {
    scope.launch {
      _shares.value = store.read()
      Recorder.notice.value = notice(_shares.value.filterNot { it.isStopped })
      if (_shares.value.isNotEmpty()) tidy()
      Recorder.recording.collect { isRecording -> if (!isRecording) endAll() }
    }
  }

  /** Recording must be on. */
  fun start(share: Share, position: Location?) =
      scope.launch {
        change { shares -> shares.filterNot { it.friendId == share.friendId } + share }
        if (position != null && position.time > (newest?.time ?: 0)) newest = position
        send()
      }

  fun stop(friendId: String) =
      scope.launch {
        change { shares -> shares.map { if (it.friendId == friendId) it.stopped() else it } }
        tidy()
      }

  fun stopAll() = scope.launch { endAll() }

  fun rename(friendId: String, name: String) =
      scope.launch {
        change { shares ->
          shares.map {
            if (it.friendId == friendId) Share(it.friendId, name, it.relay, it.channel, it.until, it.isStopped)
            else it
          }
        }
      }

  /** Every position the recorder accepts. */
  fun onPosition(location: Location) {
    newest = location
    if (_shares.value.none { !it.isStopped }) return
    scope.launch {
      val wait = triedAt + MINUTE - now()
      if (wait <= 0) send()
      // If the phone stops here, friends should still get this one, and not the one before.
      else if (later?.isActive != true) {
        later =
            scope.launch {
              delay(wait)
              send()
            }
      }
    }
  }

  /** From the alarm: the phone may have been asleep and still for a while. */
  internal fun wake() {
    // Before this returns, or the phone could go back to sleep.
    wakeLock.acquire(MINUTE)
    scope.launch { if (now() - sentAt >= REPEAT - MINUTE || !isReachable.value) send() else tidy() }
  }

  private fun endAll() {
    if (_shares.value.isEmpty()) return
    change { shares -> shares.map(Share::stopped) }
    tidy()
  }

  private fun send() {
    val location = newest
    if (location != null && _shares.value.any { !it.isStopped && it.until > now() }) {
      awake {
        val time = now()
        triedAt = time
        val isRepeat = location === sentLocation
        var allSent = true
        for (share in _shares.value) {
          if (share.isStopped || share.until <= time) continue
          val position =
              LivePosition(
                  location.latitude,
                  location.longitude,
                  if (location.hasAccuracy()) location.accuracy else Float.NaN,
                  location.time,
                  time,
                  share.until,
                  isRepeat,
              )
          allSent =
              talk {
                monitor.relay(share.relay).put(share.channel.mailbox, share.channel.seal(position), secondsLeft(share))
                monitor.onSent(share.relay)
              } &&
                  allSent
        }
        isReachable.value = allSent
        if (allSent) {
          sentAt = time
          sentLocation = location
        }
      }
    }
    tidy()
  }

  /** Forgets what is over, tells the relay about what was stopped, and plans the next look. */
  private fun tidy() {
    change { shares -> shares.filter { it.until > now() } }
    val stopped = _shares.value.filter { it.isStopped }
    if (stopped.isNotEmpty()) {
      awake {
        val told = stopped.filter { share -> talk { monitor.relay(share.relay).delete(share.channel.mailbox) } }
        change { shares -> shares.filterNot { it in told } }
      }
    }
    plan()
  }

  private fun plan() {
    val alarm =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, LiveReceiver::class.java).setAction(LiveReceiver.WAKE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    val shares = _shares.value
    if (shares.isEmpty()) return alarms.cancel(alarm)
    val isBehind = shares.any { it.isStopped } || !isReachable.value
    val wait = minOf(if (isBehind) MINUTE else REPEAT, shares.minOf { it.until } - now())
    alarms.setAndAllowWhileIdle(
        AlarmManager.ELAPSED_REALTIME_WAKEUP,
        SystemClock.elapsedRealtime() + max(wait, 1_000),
        alarm,
    )
  }

  private fun change(edit: (List<Share>) -> List<Share>) {
    val before = _shares.value
    _shares.update(edit)
    if (_shares.value == before) return
    store.write(_shares.value)
    Recorder.notice.value = notice(_shares.value.filterNot { it.isStopped })
  }

  /** What the ongoing notification says while someone can see the user. */
  private fun notice(shares: List<Share>): RecorderNotice? {
    if (shares.isEmpty()) return null
    val until = Format.time(shares.maxOf { it.until })
    return RecorderNotice(
        title = context.getString(R.string.live_notice_title, shares.joinToString { it.friendName }),
        text = context.getString(R.string.live_notice_text, until),
        action = context.getString(R.string.stop_sharing),
        onAction =
            PendingIntent.getBroadcast(
                context,
                1,
                Intent(context, LiveReceiver::class.java).setAction(LiveReceiver.STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
    )
  }

  private fun talk(request: () -> Unit): Boolean =
      try {
        request()
        true
      } catch (e: IOException) {
        if (BuildConfig.DEBUG) Log.w("Live", "The relay could not be reached", e)
        false
      }

  private fun awake(work: () -> Unit) {
    wakeLock.acquire(MINUTE)
    try {
      work()
    } finally {
      if (wakeLock.isHeld) wakeLock.release()
    }
  }

  private fun secondsLeft(share: Share) = max((share.until - now()) / 1000, 1)

  private fun now() = System.currentTimeMillis()

  private companion object {
    const val MINUTE = 60_000L
    /** Android may let an alarm wait three quarters longer, which makes this 10 minutes at most. */
    const val REPEAT = 6 * MINUTE
  }
}

class LiveReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val live = (context.applicationContext as LocationrApp).live
    if (intent.action == STOP) live.stopAll() else live.wake()
  }

  companion object {
    const val WAKE = "com.xqus.locationr.live.WAKE"
    const val STOP = "com.xqus.locationr.live.STOP"
  }
}
