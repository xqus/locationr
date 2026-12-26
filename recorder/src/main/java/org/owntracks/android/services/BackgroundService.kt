package org.owntracks.android.services

// Derived from OwnTracks' BackgroundService. Modified for Locationr, 2026: messaging, contacts,
// geofences and geocoding are removed, the foreground service type is "location", and accepted
// fixes go to Recorder.sink. The app can change the notification.

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
import android.location.Location
import android.os.HandlerThread
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.owntracks.android.location.AospLocationProviderClient
import org.owntracks.android.location.LocationAvailability
import org.owntracks.android.location.LocationCallback
import org.owntracks.android.location.LocationProviderClient
import org.owntracks.android.location.LocationRequest
import org.owntracks.android.location.LocationResult
import org.owntracks.android.location.LocatorPriority
import org.owntracks.android.recorder.R

class BackgroundService : LifecycleService() {
  private lateinit var locationProviderClient: LocationProviderClient
  private val locationThread = HandlerThread("locations")
  private val processor = LocationProcessor { a, b ->
    FloatArray(1)
        .also { Location.distanceBetween(a.latitude, a.longitude, b.latitude, b.longitude, it) }[0]
  }

  private val callback =
      object : LocationCallback {
        override fun onLocationResult(locationResult: LocationResult) =
            onLocationChanged(locationResult.lastLocation)

        override fun onLocationError() {}

        override fun onLocationAvailability(locationAvailability: LocationAvailability) {}
      }

  override fun onCreate() {
    super.onCreate()
    Recorder.isServiceRunning = true
    locationProviderClient = AospLocationProviderClient(applicationContext)
    locationThread.start()
    lifecycleScope.launch {
      // The first value is the mode that onStartCommand already uses.
      Recorder.mode.drop(1).collect { setupLocationRequest() }
    }
    lifecycleScope.launch {
      Recorder.notice.drop(1).collect {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID_ONGOING, notification())
      }
    }
  }

  override fun onDestroy() {
    Recorder.isServiceRunning = false
    locationProviderClient.removeLocationUpdates(callback)
    locationThread.quitSafely()
    stopForeground(STOP_FOREGROUND_REMOVE)
    super.onDestroy()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    super.onStartCommand(intent, flags, startId)
    if (!Recorder.recording.value || !hasLocationPermission() || !startForegroundService()) {
      stopSelf()
      return START_NOT_STICKY
    }
    setupLocationRequest()
    return START_STICKY
  }

  /**
   * Asks to be started again shortly after the user swipes the app off the Recents screen.
   *
   * On AOSP this callback is informational: a started service with an ongoing notification survives
   * task removal, and nothing here is needed. It is for the manufacturers who treat a swipe as
   * something close to a force-stop, killing the process and dropping the [START_STICKY] restart
   * that would otherwise bring the service back.
   */
  override fun onTaskRemoved(rootIntent: Intent?) {
    // Without this permission Android refuses a location service started from the background.
    if (Recorder.recording.value && isGranted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
      try {
        (getSystemService(Context.ALARM_SERVICE) as AlarmManager).setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + TASK_REMOVED_RESTART_DELAY.inWholeMilliseconds,
            PendingIntent.getForegroundService(
                applicationContext,
                0,
                Intent(applicationContext, BackgroundService::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
      } catch (_: Exception) {
        // Nothing here is worth taking the process down for on the way out.
      }
    }
    super.onTaskRemoved(rootIntent)
  }

  private fun onLocationChanged(location: Location) {
    if (!Recorder.recording.value) return
    val fix =
        Fix(
            location.time,
            location.latitude,
            location.longitude,
            if (location.hasAccuracy()) location.accuracy else Float.MAX_VALUE,
            location.provider,
        )
    val verdict = processor.process(fix, Recorder.mode.value, Recorder.nextFixStartsNewTrack)
    if (verdict == Verdict.Drop) return
    Recorder.nextFixStartsNewTrack = false
    Recorder.sink.record(location, startsNewTrack = verdict == Verdict.RecordAsNewTrack)
  }

  private fun hasLocationPermission() = isGranted(Manifest.permission.ACCESS_FINE_LOCATION)

  private fun startForegroundService(): Boolean =
      try {
        startForeground(NOTIFICATION_ID_ONGOING, notification(), FOREGROUND_SERVICE_TYPE_LOCATION)
        true
      } catch (_: IllegalStateException) {
        // ForegroundServiceStartNotAllowedException on Android 12 and later.
        false
      } catch (_: SecurityException) {
        // Started from the background without the "Allow all the time" location permission.
        false
      }

  private fun setupLocationRequest() {
    if (!hasLocationPermission()) return
    val mode = Recorder.mode.value
    val request =
        LocationRequest(
            fastestInterval = mode.interval,
            smallestDisplacement = mode.displacementMeters,
            priority = LocatorPriority.HighAccuracy,
            interval = mode.interval,
        )
    try {
      locationProviderClient.requestLocationUpdates(request, callback, locationThread.looper)
    } catch (_: SecurityException) {
      stopSelf()
    }
  }

  private fun notification(): Notification {
    getSystemService(NotificationManager::class.java)
        .createNotificationChannel(
            NotificationChannel(
                NOTIFICATION_CHANNEL_ONGOING,
                getString(R.string.recorder_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    val open =
        packageManager.getLaunchIntentForPackage(packageName)?.let {
          PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
    val notice = Recorder.notice.value
    return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ONGOING)
        .setSmallIcon(R.drawable.ic_recording)
        .setContentTitle(notice?.title ?: getString(R.string.recorder_title))
        .setContentText(notice?.text ?: getString(R.string.recorder_text))
        .apply { if (notice != null) addAction(0, notice.action, notice.onAction) }
        .setContentIntent(open)
        .setOngoing(true)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .build()
  }

  private companion object {
    const val NOTIFICATION_ID_ONGOING = 1
    const val NOTIFICATION_CHANNEL_ONGOING = "O"
    val TASK_REMOVED_RESTART_DELAY = 5.seconds
  }
}
