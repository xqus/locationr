package com.xqus.locationr.live

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.icu.text.ListFormatter
import com.xqus.locationr.LocationrApp
import com.xqus.locationr.MainActivity
import com.xqus.locationr.R
import com.xqus.locationr.ui.Format
import com.xqus.locationr.ui.midnight
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.owntracks.android.services.MonitoringMode
import org.owntracks.android.services.Recorder
import org.owntracks.android.services.RecorderNotice

/** What the notifications say about recording and sharing. Their buttons work while the app is locked. */
internal class Notices(private val context: Context) {
  private val manager = context.getSystemService(NotificationManager::class.java)

  /** On the ongoing notification while the phone records. */
  fun recording(mode: MonitoringMode, shares: List<Share>): RecorderNotice {
    val live = shares.filter { it.isLive }
    val others = actions(mode, isSharing = live.isNotEmpty())
    val recording = context.getString(R.string.notice_recording, context.getString(label(mode)))
    if (live.isEmpty()) {
      return RecorderNotice(recording, context.getString(R.string.notice_stored), actions = others, onOpen = openMap())
    }
    val endings = endings(live)
    val lines =
        when (live.size) {
          1 -> listOf(context.getString(R.string.notice_encrypted, sentence(until(endings.single().until))))
          2 -> listOf(endings.joinToString { line(it) })
          else -> endings.take(MOST_LINES).map(::line) + listOfNotNull(rest(endings.drop(MOST_LINES)))
        }
    val next = endings.first()
    return RecorderNotice(
        title =
            when (live.size) {
              1 -> context.getString(R.string.notice_sharing_one, live.single().friendName)
              2 -> context.getString(R.string.notice_sharing, names(live.map { it.friendName }))
              else -> context.getString(R.string.notice_sharing_many, live.size)
            },
        text =
            when {
              live.size < 3 -> lines.single()
              next.until == Share.OPEN_ENDED -> sentence(until(next.until))
              else -> context.getString(R.string.notice_next, names(next.names), time(next.until))
            },
        lines = lines + recording,
        actions =
            listOf(RecorderNotice.Action(context.getString(R.string.stop_sharing), broadcast<LiveReceiver>(LiveReceiver.STOP))) +
                others,
        onOpen = openMap(),
        publicTitle = context.getString(R.string.notice_sharing_public),
    )
  }

  /** Stays after the user pauses, as the way back. @param friends those who could see the user until now */
  fun showPaused(friends: List<String>) {
    val nothing = context.getString(R.string.notice_nothing)
    val ended = if (friends.isEmpty()) null else context.getString(R.string.notice_ended, names(friends))
    val notice =
        RecorderNotice(
            context.getString(R.string.mode_paused),
            ended ?: nothing,
            lines = listOfNotNull(nothing, ended),
            actions = AUTOMATIC.map(::pick),
            onOpen = openMap(),
            publicTitle = if (ended == null) null else context.getString(R.string.mode_paused),
        )
    manager.notify(PAUSED_ID, notice.build(context, isOngoing = false))
  }

  fun hidePaused() = manager.cancel(PAUSED_ID)

  private fun line(ending: Ending) = "${names(ending.names)} ${until(ending.until)}"

  private fun rest(endings: List<Ending>): String? {
    val count = endings.sumOf { it.names.size }
    return if (count == 0) null else context.getString(R.string.notice_more, count)
  }

  private fun until(until: Long) =
      if (until == Share.OPEN_ENDED) context.getString(R.string.until_you_stop)
      else context.getString(R.string.until_time, time(until))

  private fun time(time: Long) = if (time == midnight()) context.getString(R.string.midnight) else Format.time(time)

  private fun sentence(text: String) = text.replaceFirstChar { it.titlecase(Locale.ROOT) }

  /** Like the rest of the app, in English. */
  private fun names(names: List<String>) = ListFormatter.getInstance(Locale.UK).format(names)

  /** Android shows three buttons, and the one that stops the sharing is the first of them. */
  private fun actions(mode: MonitoringMode, isSharing: Boolean): List<RecorderNotice.Action> {
    val first = if (mode == MonitoringMode.Manual) listOf(action(R.string.record_now, NoticeReceiver.RECORD)) else emptyList()
    // Those after the current one, and then from the start, so that repeated taps reach them all.
    val others = AUTOMATIC.drop(AUTOMATIC.indexOf(mode) + 1) + AUTOMATIC.takeWhile { it != mode }
    val room = (if (isSharing) 1 else 2) - first.size
    return first + others.distinct().take(room).map(::pick) + action(R.string.pause, NoticeReceiver.PAUSE)
  }

  private fun pick(mode: MonitoringMode) = action(label(mode), mode.name)

  private fun label(mode: MonitoringMode) =
      when (mode) {
        MonitoringMode.Move -> R.string.mode_move
        MonitoringMode.Everyday -> R.string.mode_everyday
        MonitoringMode.Significant -> R.string.mode_significant
        MonitoringMode.Manual -> R.string.mode_manual
      }

  private fun action(label: Int, action: String) =
      RecorderNotice.Action(context.getString(label), broadcast<NoticeReceiver>(action))

  private fun openMap() =
      PendingIntent.getActivity(
          context,
          0,
          Intent(context, MainActivity::class.java).setAction(MainActivity.OPEN_MAP),
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

  private inline fun <reified T : BroadcastReceiver> broadcast(action: String) =
      PendingIntent.getBroadcast(
          context,
          0,
          Intent(context, T::class.java).setAction(action),
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

  /** Friends whose sharing ends at the same time. */
  data class Ending(val until: Long, val names: List<String>)

  companion object {
    private const val PAUSED_ID = 2
    private const val MOST_LINES = 4

    /** The modes that record by themselves. */
    private val AUTOMATIC = MonitoringMode.entries - MonitoringMode.Manual

    /** The first to end comes first. */
    fun endings(live: List<Share>): List<Ending> =
        live.groupBy({ it.until }, { it.friendName }).map { (until, names) -> Ending(until, names) }.sortedBy { it.until }
  }
}

/** The mode buttons of the notifications. */
class NoticeReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action == PAUSE) return pause(context)
    if (intent.action == RECORD) return Recorder.recordOnce()
    val mode = MonitoringMode.entries.firstOrNull { it.name == intent.action } ?: return
    Recorder.setMode(context, mode)
    if (Recorder.recording.value) return
    try {
      Recorder.start(context)
    } catch (_: IllegalStateException) {
      // Android refuses a start from the background. The app begins to record when it is opened.
    }
  }

  /** Without the service, only this keeps the app alive until the relay has been told. */
  private fun pause(context: Context) {
    val live = (context.applicationContext as LocationrApp).live
    val pending = goAsync()
    Recorder.stop(context)
    CoroutineScope(Dispatchers.Default).launch {
      try {
        withTimeoutOrNull(MOST_MILLIS) { live.settle() }
      } finally {
        pending.finish()
      }
    }
  }

  companion object {
    /** Android gives a receiver 10 seconds. */
    private const val MOST_MILLIS = 9_000L
    const val PAUSE = "pause"
    const val RECORD = "record"
  }
}
