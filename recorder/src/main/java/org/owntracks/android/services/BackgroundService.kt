package org.owntracks.android.services

// Derived from OwnTracks' BackgroundService. Modified for Locationr, 2026: messaging, contacts,
// geofences and geocoding are removed, the foreground service type is "location", and accepted
// fixes go to Recorder.sink. The app can change the notification. Fast movement is followed closely,
// the location ping looks for a new position instead of repeating the last one, and Everyday mode
// rests while the phone lies still, also if a single position is wrong.

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
import android.location.Location
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.owntracks.android.location.AospLocationProviderClient
import org.owntracks.android.location.LocationAvailability
import org.owntracks.android.location.LocationCallback
import org.owntracks.android.location.LocationProviderClient
import org.owntracks.android.location.LocationRequest
import org.owntracks.android.location.LocationResult
import org.owntracks.android.recorder.R

class BackgroundService : LifecycleService() {
  private lateinit var locationProviderClient: LocationProviderClient
  private val locationThread = HandlerThread("locations")
  /** Everything about locations runs on this. */
  private lateinit var handler: Handler
  private lateinit var checkAlarm: PendingIntent
  private lateinit var checkLock: PowerManager.WakeLock
  private val alarms by lazy { getSystemService(AlarmManager::class.java) }
  private val distance = { a: Fix, b: Fix ->
    FloatArray(1)
        .also { Location.distanceBetween(a.latitude, a.longitude, b.latitude, b.longitude, it) }[0]
  }
  private val processor = LocationProcessor(distance)
  private val pace = Pace(distance)
  private val stillness = Stillness(AFTER_MOVING.inWholeMilliseconds, distance)
  private lateinit var motion: MotionSensor

  /** No locations are asked for, because the phone has not moved for a while. */
  private var isResting = false

  /** The phone seems to have moved while it rested, and is asked once more. */
  private var isConfirming = false
  private val confirm = Runnable(::lookOnce)

  private val callback = callback({ onLocationChanged(it) })
  private val checkCallback = callback(::onChecked) { onChecked(null) }
  private val onceCallback = callback(::onFoundOnce) { onFoundOnce(null) }

  private val checkReceiver =
      object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = check()
      }

  private fun callback(onLocation: (Location) -> Unit, onError: () -> Unit = {}) =
      object : LocationCallback {
        override fun onLocationResult(locationResult: LocationResult) = onLocation(locationResult.lastLocation)

        override fun onLocationError() = onError()

        override fun onLocationAvailability(locationAvailability: LocationAvailability) {}
      }

  override fun onCreate() {
    super.onCreate()
    Recorder.isServiceRunning = true
    locationProviderClient = AospLocationProviderClient(applicationContext)
    locationThread.start()
    handler = Handler(locationThread.looper)
    checkLock =
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "locationr:check")
            .apply { setReferenceCounted(false) }
    motion =
        MotionSensor(this) {
          // The phone could sleep again before the handler gets to it. It is let go of there.
          checkLock.acquire(CHECK_LIMIT.inWholeMilliseconds)
          handler.post(::onMotion)
        }
    checkAlarm =
        PendingIntent.getBroadcast(
            this,
            0,
            Intent(ACTION_CHECK).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    ContextCompat.registerReceiver(
        this,
        checkReceiver,
        IntentFilter(ACTION_CHECK),
        null,
        handler,
        ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    lifecycleScope.launch {
      // The first value is the mode that onStartCommand already uses.
      Recorder.mode.drop(1).collect { handler.post(::startMode) }
    }
    lifecycleScope.launch { Recorder.requests.collect { handler.post(::recordOnce) } }
    lifecycleScope.launch {
      Recorder.notice.drop(1).collect {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID_ONGOING, notification())
      }
    }
  }

  override fun onDestroy() {
    Recorder.isServiceRunning = false
    unregisterReceiver(checkReceiver)
    // After what is already waiting there, which could ask for locations.
    handler.post {
      motion.cancel()
      locationProviderClient.removeLocationUpdates(callback)
      alarms.cancel(checkAlarm)
      if (checkLock.isHeld) checkLock.release()
    }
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
    handler.post(::startMode)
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

  private fun startMode() {
    pace.reset()
    motion.cancel()
    isResting = false
    handler.removeCallbacks(confirm)
    isConfirming = false
    setupLocationRequest()
    if (Recorder.mode.value.isChecked) planCheck(AFTER_MOVING) else alarms.cancel(checkAlarm)
  }

  private val MonitoringMode.isChecked
    get() = this == MonitoringMode.Significant || this == MonitoringMode.Everyday

  /** Looking for GPS every minute costs much, and finds nothing new while the phone lies still. */
  private fun rest() {
    if (isResting || !motion.waitForMotion()) return
    isResting = true
    locationProviderClient.removeLocationUpdates(callback)
  }

  private fun onMotion() {
    if (isResting) startMode()
    if (checkLock.isHeld) checkLock.release()
  }

  private fun onLocationChanged(location: Location) {
    val mode = Recorder.mode.value
    // One could be on its way when that changes.
    if (mode == MonitoringMode.Manual || isResting) return
    val fix = location.toFix()
    val hasNewPace = pace.follow(fix, mode)
    if (hasNewPace) setupLocationRequest()
    val isRecorded = record(location, fix, mode)
    val wait = if (isRecorded) stillness.after(fix).milliseconds else AFTER_MOVING
    when {
      hasNewPace && pace.isFast -> planCheck(AFTER_MOVING)
      isRecorded && mode == MonitoringMode.Everyday -> planCheck(wait)
      isRecorded && mode.isChecked -> planCheck(AFTER_MOVING)
    }
  }

  /** True if it was worth keeping. */
  private fun record(
      location: Location,
      fix: Fix,
      mode: MonitoringMode,
      startsNewTrack: Boolean = Recorder.nextFixStartsNewTrack,
      displacementMeters: Float = mode.displacementMeters,
  ): Boolean {
    if (!Recorder.recording.value) return false
    val verdict = processor.process(fix, mode, startsNewTrack, displacementMeters)
    if (verdict == Verdict.Drop) return false
    Recorder.nextFixStartsNewTrack = false
    Recorder.sink.record(location, startsNewTrack = verdict == Verdict.RecordAsNewTrack)
    return true
  }

  private fun Location.toFix() =
      Fix(
          time,
          latitude,
          longitude,
          if (hasAccuracy()) accuracy else Float.MAX_VALUE,
          provider,
          if (hasSpeed()) speed * 3.6 else null,
      )

  /**
   * The location ping of OwnTracks. Significant mode can stop up to 500 m before the place where the
   * phone ends up, so this finds out where that is. Everyday mode rests from the first one on, and the
   * ones after it are for movement that the sensor did not notice.
   */
  private fun planCheck(delay: Duration) =
      alarms.setAndAllowWhileIdle(
          AlarmManager.ELAPSED_REALTIME_WAKEUP,
          SystemClock.elapsedRealtime() + delay.inWholeMilliseconds,
          checkAlarm,
      )

  private fun check() {
    if (!hasLocationPermission()) return
    // Without a signal, as in a garage, nothing else would end it.
    if (pace.rest(System.currentTimeMillis())) setupLocationRequest()
    val mode = Recorder.mode.value
    if (pace.isFast && mode != MonitoringMode.Significant) return planCheck(AFTER_MOVING)
    if (mode == MonitoringMode.Everyday && !isResting) {
      rest()
      if (isResting) planCheck(WHILE_STILL)
      return
    }
    if (!mode.isChecked) return
    planCheck(WHILE_STILL)
    // The phone may sleep again when this returns, and Android gives up after 30 seconds.
    checkLock.acquire(CHECK_LIMIT.inWholeMilliseconds)
    lookOnce()
  }

  private fun lookOnce() {
    try {
      locationProviderClient.singleHighAccuracyLocation(checkCallback, locationThread.looper)
    } catch (_: SecurityException) {
      onChecked(null)
    }
  }

  private fun onChecked(location: Location?) {
    val mode = Recorder.mode.value
    val isFirst = !isConfirming
    isConfirming = false
    if (location != null && isResting && isFirst && processor.wouldRecord(location.toFix(), mode, CHECK_METERS)) {
      // One wrong position is common indoors, and would keep the phone looking for minutes. An alarm
      // could be held back for much longer than this.
      isConfirming = true
      checkLock.acquire((CONFIRM_DELAY + CHECK_LIMIT).inWholeMilliseconds)
      handler.postDelayed(confirm, CONFIRM_DELAY.inWholeMilliseconds)
      return
    }
    // It may have moved, but there is no telling now.
    if (location == null && !isFirst) planCheck(AFTER_MOVING)
    if (location != null && mode.isChecked) {
      val hasMoved = record(location, location.toFix(), mode, displacementMeters = CHECK_METERS)
      if (hasMoved && isResting) startMode() else if (hasMoved) planCheck(AFTER_MOVING)
    }
    if (checkLock.isHeld) checkLock.release()
  }

  private fun recordOnce() {
    if (Recorder.mode.value != MonitoringMode.Manual) return
    try {
      locationProviderClient.singleHighAccuracyLocation(onceCallback, locationThread.looper)
    } catch (_: SecurityException) {
      onFoundOnce(null)
    }
  }

  private fun onFoundOnce(location: Location?) {
    val mode = Recorder.mode.value
    if (mode != MonitoringMode.Manual) return
    val isRecorded = location != null && record(location, location.toFix(), mode, startsNewTrack = true)
    val text = if (isRecorded) R.string.recorder_found else R.string.recorder_not_found
    mainExecutor.execute { Toast.makeText(this, text, Toast.LENGTH_LONG).show() }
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
    if (mode == MonitoringMode.Manual) return locationProviderClient.removeLocationUpdates(callback)
    val rate = if (pace.isFast) MonitoringMode.Move else mode
    val request =
        LocationRequest(
            fastestInterval = rate.interval,
            // While it is fast, a phone that has stopped must be noticed too.
            smallestDisplacement = if (pace.isFast) 0f else mode.displacementMeters,
            priority = rate.priority,
            interval = rate.interval,
        )
    try {
      locationProviderClient.requestLocationUpdates(request, callback, locationThread.looper)
    } catch (_: SecurityException) {
      stopSelf()
    }
  }

  private fun notification(): Notification =
      (Recorder.notice.value ?: RecorderNotice(getString(R.string.recorder_title), getString(R.string.recorder_text)))
          .build(this, isOngoing = true)

  private companion object {
    const val NOTIFICATION_ID_ONGOING = 1
    val TASK_REMOVED_RESTART_DELAY = 5.seconds
    const val ACTION_CHECK = "org.owntracks.android.CHECK"

    /** Less than the 10 minutes that make a stay, or there would be one on the way. */
    val AFTER_MOVING = 5.minutes

    /** Just before friends are told every 15 minutes that the phone is still there. */
    val WHILE_STILL = 14.minutes
    val CHECK_LIMIT = 35.seconds
    const val CHECK_METERS = 30f

    /** Android answers with the last position again if it is less than 30 seconds old. */
    val CONFIRM_DELAY = 40.seconds
  }
}
