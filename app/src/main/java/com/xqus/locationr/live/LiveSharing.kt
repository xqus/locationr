package com.xqus.locationr.live

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.net.ConnectivityManager
import android.net.Network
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
import kotlinx.coroutines.launch
import org.owntracks.android.services.Recorder
import org.owntracks.android.services.RecorderNotice

/**
 * Sends the position to the friends who may see it now, also while the app is locked. The [Outbox]
 * decides when.
 *
 * Everything that touches the network or the stored shares runs one at a time.
 */
class LiveSharing(private val context: Context, private val monitor: RelayMonitor) {
  private val store = ShareStore(context)
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
  private val alarms = context.getSystemService(AlarmManager::class.java)
  private val power = context.getSystemService(PowerManager::class.java)
  private val network = context.getSystemService(ConnectivityManager::class.java)
  private val outbox = Outbox(RelayPost(), System::currentTimeMillis)

  private val _shares = MutableStateFlow(emptyList<Share>())

  /** Also those that were stopped but that the relay does not know of yet, and those over by now. */
  val shares: StateFlow<List<Share>> = _shares

  /** False if something waits for the network or the relay. */
  val isReachable = MutableStateFlow(true)

  /** When the alarm is set for, or null. */
  private var plannedAt: Long? = null
  private var later: Job? = null
  private var onlineCallback: ConnectivityManager.NetworkCallback? = null

  /** Must run in Application.onCreate, after the recorder is ready. */
  fun init() {
    scope.launch {
      outbox.restore(store.read())
      _shares.value = outbox.shares
      Recorder.notice.value = notice()
      if (outbox.shares.isNotEmpty()) work()
      Recorder.recording.collect { isRecording ->
        if (!isRecording && outbox.shares.any { it.isLive }) {
          outbox.stop { it.isLive }
          work()
        }
      }
    }
  }

  /** Replaces what was shared with this friend. Recording must be on, unless it is only once. */
  fun start(share: Share) = change { outbox.start(share) }

  fun extend(friendId: String, until: Long) = change { outbox.extend(friendId, until) }

  fun stop(friendId: String) = change { outbox.stop { it.friendId == friendId } }

  fun stopAll() = change { outbox.stop { true } }

  fun rename(friendId: String, name: String) = change {
    outbox.edit { if (it.friendId == friendId) it.copy(friendName = name) else it }
  }

  /** Every position the recorder accepts, and those that the user asked for. */
  fun onPosition(location: Location) {
    val fix =
        Fix(
            location.latitude,
            location.longitude,
            if (location.hasAccuracy()) location.accuracy else Float.NaN,
            location.time,
        )
    scope.launch { if (outbox.offer(fix, plannedAt)) work() }
  }

  /** From the alarm: the phone may have been asleep and still for a while. */
  internal fun wake() {
    // Before this returns, or the phone could go back to sleep.
    val lock = stayAwake()
    scope.launch {
      try {
        work()
      } finally {
        lock.letGo()
      }
    }
  }

  private fun change(edit: () -> Unit) =
      scope.launch {
        edit()
        work()
      }

  private fun work() {
    // Not itself, if it is the one that called.
    later?.cancel()
    later = null
    outbox.work()
    if (outbox.shares != _shares.value) {
      _shares.value = outbox.shares
      store.write(outbox.shares)
      Recorder.notice.value = notice()
    }
    isReachable.value = !outbox.isOffline && outbox.shares.none { it.failures > 0 }
    waitForNetwork(outbox.isOffline)
    plan()
  }

  /** One alarm for all friends that wakes the phone to send, and one that does not, to clean up. */
  private fun plan() {
    val next = outbox.nextAt()
    plannedAt = next
    set(AlarmManager.ELAPSED_REALTIME_WAKEUP, alarm(SEND_ALARM), next)
    set(AlarmManager.ELAPSED_REALTIME, alarm(OVER_ALARM), outbox.overAt())
    val wait = (next ?: return) - System.currentTimeMillis()
    // Alarms are not that precise. If the phone sleeps before this, the alarm is there.
    if (wait in 0..Share.LEAST_MILLIS) {
      later =
          scope.launch {
            delay(wait)
            later = null
            work()
          }
    }
  }

  private fun set(type: Int, alarm: PendingIntent, at: Long?) {
    if (at == null) return alarms.cancel(alarm)
    val wait = max(at - System.currentTimeMillis(), 1_000)
    alarms.setAndAllowWhileIdle(type, SystemClock.elapsedRealtime() + wait, alarm)
  }

  private fun alarm(code: Int) = broadcast(code, LiveReceiver.WAKE)

  private fun broadcast(code: Int, action: String) =
      PendingIntent.getBroadcast(
          context,
          code,
          Intent(context, LiveReceiver::class.java).setAction(action),
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

  private fun waitForNetwork(isNeeded: Boolean) {
    val current = onlineCallback
    if (isNeeded && current == null) {
      val callback =
          object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
              scope.launch {
                outbox.onOnline()
                work()
              }
            }
          }
      network.registerDefaultNetworkCallback(callback)
      onlineCallback = callback
    } else if (!isNeeded && current != null) {
      network.unregisterNetworkCallback(current)
      onlineCallback = null
    }
  }

  /** What the ongoing notification says while someone can see the user. */
  private fun notice(): RecorderNotice? {
    val live = outbox.shares.filter { it.isLive }
    if (live.isEmpty()) return null
    val until = live.maxOf { it.until }
    return RecorderNotice(
        title = context.getString(R.string.live_notice_title, live.joinToString { it.friendName }),
        text =
            if (until == Share.OPEN_ENDED) context.getString(R.string.live_notice_open)
            else context.getString(R.string.live_notice_text, Format.time(until)),
        action = context.getString(R.string.stop_sharing),
        onAction = broadcast(STOP_ACTION, LiveReceiver.STOP),
    )
  }

  private inner class RelayPost : Outbox.Post {
    override fun isOnline() = monitor.isOnline()

    override fun isWatching() = Recorder.isWatching(context)

    override fun put(share: Share, position: LivePosition, seconds: Long) = talk {
      monitor.relay(share.relay).put(share.channel.mailbox, share.channel.seal(position), seconds)
      monitor.onSent(share.relay)
    }

    override fun delete(share: Share) = talk { monitor.relay(share.relay).delete(share.channel.mailbox) }

    private fun talk(request: () -> Unit): Boolean {
      val lock = stayAwake()
      return try {
        request()
        true
      } catch (e: IOException) {
        if (BuildConfig.DEBUG) Log.w("Live", "The relay could not be reached", e)
        false
      } finally {
        lock.letGo()
      }
    }
  }

  /** A lock of its own for each use, so that none lets go of another's. */
  private fun stayAwake() =
      power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "locationr:live").apply {
        setReferenceCounted(false)
        acquire(60_000)
      }

  private fun PowerManager.WakeLock.letGo() {
    if (isHeld) release()
  }

  private companion object {
    const val SEND_ALARM = 0
    const val STOP_ACTION = 1
    const val OVER_ALARM = 2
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
