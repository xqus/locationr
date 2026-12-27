package org.owntracks.android.services

// Added for Locationr, 2026. The notification comes from BackgroundService in OwnTracks.

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import org.owntracks.android.recorder.R

/** What a notification of the recorder says. */
class RecorderNotice(
    val title: String,
    val text: String,
    /** In place of [text] when the notification is unfolded. */
    val lines: List<String> = listOf(text),
    val actions: List<Action> = emptyList(),
    /** Null opens the app. */
    val onOpen: PendingIntent? = null,
) {
  class Action(val label: String, val onPress: PendingIntent)

  /** @param isOngoing true while it belongs to the service */
  fun build(context: Context, isOngoing: Boolean): Notification {
    context
        .getSystemService(NotificationManager::class.java)
        .createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.recorder_channel), NotificationManager.IMPORTANCE_LOW),
        )
    val open =
        onOpen
            ?: context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
              PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
            }
    return NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_recording)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
        .apply { for (action in actions) addAction(0, action.label, action.onPress) }
        .setContentIntent(open)
        .setOngoing(isOngoing)
        .setOnlyAlertOnce(true)
        .apply {
          if (isOngoing) {
            setCategory(NotificationCompat.CATEGORY_SERVICE)
            setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
          }
        }
        .build()
  }

  private companion object {
    const val CHANNEL = "O"
  }
}
