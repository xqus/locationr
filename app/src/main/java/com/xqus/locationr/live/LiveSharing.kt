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
import com.xqus.locationr.vault.Vault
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
import kotlinx.coroutines.withContext
import org.owntracks.android.services.Recorder
import org.owntracks.android.services.RecorderNotice

/**
 * Sends the position to the friends who may see it now, also while the app is locked. The [Outbox]
 * decides when.
 *
 * Everything that touches the network or the stored shares runs one at a time.
 */
class LiveSharing(private val context: Context, private val monitor: RelayMonitor, vault: Vault) {
  private val store = ShareStore(context)
  private val oneAtATime = Dispatchers.IO.limitedParallelism(1)
  private val scope = CoroutineScope(SupervisorJob() + oneAtATime)
  private val alarms = context.getSystemService(AlarmManager::class.java)
  private val power = context.getSystemService(PowerManager::class.java)
  private val network = context.getSystemService(ConnectivityManager::class.java)
  private val outbox = Outbox(RelayPost(), store::write, System::currentTimeMillis)
  private val book = vault.book
  private val circle = Circle(book, outbox, Settings::isAddress, System::currentTimeMillis)

  private val _shares = MutableStateFlow(emptyList<Share>())

  /** Also those that were stopped but that the relay does not know of yet, and those over by now. */
  val shares: StateFlow<List<Share>> = _shares

  private val _state = MutableStateFlow(Outbox.State())

  /** What is kept for sending, also to friends who see nothing now. */
  internal val state: StateFlow<Outbox.State> = _state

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
      show()
      if (outbox.state != Outbox.State()) work()
      Recorder.recording.collect { isRecording ->
        if (!isRecording && outbox.shares.any { it.isLive }) {
          outbox.stop { it.isLive }
          outbox.save()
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

  /**
   * Changes who the friends are. Sending waits, because both use the same keys. Null if the app was
   * locked, and then what was not finished is finished at the next unlock.
   */
  internal suspend fun <T> withCircle(edit: Circle.() -> T): T? =
      withContext(oneAtATime) {
        if (!book.isOpen) return@withContext null
        val before = outbox.state
        try {
          circle.edit()
        } catch (_: VaultLockedException) {
          null
        } finally {
          outbox.save()
          show()
          if (outbox.state !== before) scope.launch { work() }
        }
      }

  /** Ends all friendships on both phones. */
  fun endAll() = change { outbox.endAll() }

  /** The app is open, so this is a time for what waits for one. */
  internal fun workNow() = change {}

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
        // Before any request, or a stop is lost if the app dies while the relay is slow.
        outbox.save()
        work()
      }

  private fun work() {
    // Not itself, if it is the one that called.
    later?.cancel()
    later = null
    outbox.work()
    show()
    isReachable.value = !outbox.isOffline && outbox.shares.none { it.failures > 0 }
    waitForNetwork(outbox.isOffline)
    plan()
  }

  private fun show() {
    _state.value = outbox.state
    if (outbox.shares == _shares.value) return
    _shares.value = outbox.shares
    Recorder.notice.value = notice()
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

    override fun put(relay: String, mailbox: ByteArray, message: ByteArray, seconds: Long, isPosition: Boolean) =
        talk {
          monitor.relay(relay).put(mailbox, message, seconds)
          if (isPosition) monitor.onSent(relay)
        } != null

    override fun delete(relay: String, mailbox: ByteArray) = talk { monitor.relay(relay).delete(mailbox) } != null

    override fun get(relay: String, mailbox: ByteArray) =
        talk { Outbox.Answer(monitor.relay(relay).get(mailbox)) }

    /** Null if it failed. */
    private fun <T : Any> talk(request: () -> T): T? {
      val lock = stayAwake()
      return try {
        request()
      } catch (e: IOException) {
        if (BuildConfig.DEBUG) Log.w("Live", "The relay could not be reached", e)
        null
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
