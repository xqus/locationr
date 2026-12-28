package org.owntracks.android.services

// Added for Locationr, 2026. Not part of OwnTracks.

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Duration
import org.owntracks.android.location.LocatorPriority

/**
 * The monitoring modes of OwnTracks, with its default numbers, and [Everyday]. Its Quiet mode is a
 * recorder that is stopped.
 */
enum class MonitoringMode(
    val interval: Duration,
    val displacementMeters: Float,
    val priority: LocatorPriority,
) {
  /** Often and accurate, whatever it costs. OwnTracks sets no distance, which Android gets as 10 m. */
  Move(Duration.ofSeconds(10), 10f, LocatorPriority.HighAccuracy),
  /** Not in OwnTracks: Significant, but accurate enough for routes, summits and visits. */
  Everyday(Duration.ofSeconds(60), 30f, LocatorPriority.HighAccuracy),
  /** Only when the phone has gone far, and mostly without GPS. */
  Significant(Duration.ofSeconds(60), 500f, LocatorPriority.BalancedPowerAccuracy),
  /** Only when the user asks. */
  Manual(Duration.ZERO, 0f, LocatorPriority.NoPower),
}

/** Where accepted positions go. Called on a background thread. */
fun interface LocationSink {
  fun record(location: Location, startsNewTrack: Boolean)
}

/** What the rest of the app uses to control the background service. */
object Recorder {
  private const val PREFS = "recorder"
  private const val KEY_RECORDING = "recording"
  private const val KEY_MODE = "monitoring"

  /** Until 0.16.1, when Everyday was stored as "Significant". */
  private const val KEY_OLD_MODE = "mode"

  @Volatile
  lateinit var sink: LocationSink
    private set

  private val _recording = MutableStateFlow(false)
  val recording: StateFlow<Boolean> = _recording

  private val _mode = MutableStateFlow(MonitoringMode.Everyday)
  val mode: StateFlow<MonitoringMode> = _mode

  /** What the ongoing notification says. Null for the usual text. */
  val notice = MutableStateFlow<RecorderNotice?>(null)

  /** The user asks for one position. */
  internal val requests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

  @Volatile internal var nextFixStartsNewTrack = false

  @Volatile internal var isServiceRunning = false

  /** True if positions come by themselves, so that the last one holds until there is another. */
  val isFollowing: Boolean
    get() = recording.value && mode.value != MonitoringMode.Manual

  /** True if the next position comes by itself and continues the route. */
  val isOnTrack: Boolean
    get() = isFollowing && !nextFixStartsNewTrack

  /** True if a movement would be noticed now. */
  fun isWatching(context: Context): Boolean =
      isFollowing &&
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
            ?: if (prefs.getString(KEY_OLD_MODE, null) == "Move") MonitoringMode.Move else MonitoringMode.Everyday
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
    // Nobody knows the way from a position that was asked for.
    if (_mode.value == MonitoringMode.Manual && mode != _mode.value) nextFixStartsNewTrack = true
    _mode.value = mode
  }

  /** Records where the phone is now, in [MonitoringMode.Manual]. The service says how it went. */
  fun recordOnce() {
    requests.tryEmit(Unit)
  }

  private fun setRecording(context: Context, value: Boolean) {
    prefs(context).edit().putBoolean(KEY_RECORDING, value).apply()
    _recording.value = value
  }

  private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

internal fun Context.isGranted(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
