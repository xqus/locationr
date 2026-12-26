package org.owntracks.android.services

// Added for Locationr, 2026. Not part of OwnTracks.

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Duration

/** The two OwnTracks monitoring modes that Locationr offers. */
enum class MonitoringMode(val interval: Duration, val displacementMeters: Float) {
  /** All-day recording. */
  Significant(Duration.ofSeconds(60), 30f),
  /** Dense recording for a hike. */
  Move(Duration.ofSeconds(5), 5f),
}

/** Where accepted positions go. Called on a background thread. */
fun interface LocationSink {
  fun record(location: Location, startsNewTrack: Boolean)
}

/** Shown on the ongoing notification in place of the usual text. */
class RecorderNotice(
    val title: String,
    val text: String,
    val action: String,
    val onAction: PendingIntent,
)

/** What the rest of the app uses to control the background service. */
object Recorder {
  private const val PREFS = "recorder"
  private const val KEY_RECORDING = "recording"
  private const val KEY_MODE = "mode"

  @Volatile
  lateinit var sink: LocationSink
    private set

  private val _recording = MutableStateFlow(false)
  val recording: StateFlow<Boolean> = _recording

  private val _mode = MutableStateFlow(MonitoringMode.Significant)
  val mode: StateFlow<MonitoringMode> = _mode

  /** Null for the usual text. */
  val notice = MutableStateFlow<RecorderNotice?>(null)

  @Volatile internal var nextFixStartsNewTrack = false

  @Volatile internal var isServiceRunning = false

  /** True if a movement would be noticed now. */
  fun isWatching(context: Context): Boolean =
      recording.value &&
          isServiceRunning &&
          context.isGranted(Manifest.permission.ACCESS_FINE_LOCATION) &&
          LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java))

  /** Must run in Application.onCreate, before Android can restart the service. */
  fun init(context: Context, sink: LocationSink) {
    this.sink = sink
    val prefs = prefs(context)
    _recording.value = prefs.getBoolean(KEY_RECORDING, false)
    _mode.value =
        MonitoringMode.entries.firstOrNull { it.name == prefs.getString(KEY_MODE, null) }
            ?: MonitoringMode.Significant
  }

  /** False until recording was started or stopped for the first time. */
  fun hasBeenSet(context: Context): Boolean = prefs(context).contains(KEY_RECORDING)

  /** Call while the app is on screen and location permission is granted. */
  fun start(context: Context) {
    nextFixStartsNewTrack = true
    setRecording(context, true)
    resume(context)
  }

  /** Makes sure the service runs if the user left recording on. */
  fun resume(context: Context) {
    // Android ends the app if a service started this way can't go to the foreground.
    if (!recording.value || !context.isGranted(Manifest.permission.ACCESS_FINE_LOCATION)) return
    context.startForegroundService(Intent(context, BackgroundService::class.java))
  }

  fun stop(context: Context) {
    setRecording(context, false)
    context.stopService(Intent(context, BackgroundService::class.java))
  }

  fun setMode(context: Context, mode: MonitoringMode) {
    prefs(context).edit().putString(KEY_MODE, mode.name).apply()
    _mode.value = mode
  }

  private fun setRecording(context: Context, value: Boolean) {
    prefs(context).edit().putBoolean(KEY_RECORDING, value).apply()
    _recording.value = value
  }

  private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

internal fun Context.isGranted(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
