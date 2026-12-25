package app.locationr.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.locationr.R
import org.owntracks.android.services.Recorder

/** What Android lets the recorder do, and the questions that change it. */
@Stable
class LocationAccess internal constructor(private val context: Context) {
  var isGranted by mutableStateOf(false)
    private set

  /** "Allow all the time", which Android asks for before it lets recording start after a restart. */
  var isGrantedAlways by mutableStateOf(false)
    private set

  var isTurnedOn by mutableStateOf(true)
    private set

  var isDenied by mutableStateOf(false)
    internal set

  internal var askOnce: () -> Unit = {}
  internal var askAlways: () -> Unit = {}
  internal var afterGrant: () -> Unit = {}

  init {
    refresh()
  }

  internal fun refresh() {
    isGranted = context.has(Manifest.permission.ACCESS_FINE_LOCATION)
    isGrantedAlways = context.has(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    isTurnedOn =
        LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java))
    if (isGranted) isDenied = false
  }

  /** Runs [action] now, or after the user has allowed location. */
  fun use(action: () -> Unit) {
    if (isGranted) return action()
    afterGrant = action
    askOnce()
  }

  fun openAppSettings() =
      context.startActivity(
          Intent(
              Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
              Uri.fromParts("package", context.packageName, null),
          ),
      )

  fun openLocationSettings() =
      context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
}

@Composable
fun rememberLocationAccess(): LocationAccess {
  val context = LocalContext.current
  val access = remember { LocationAccess(context) }
  val once =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access.refresh()
        access.isDenied = !access.isGranted
        if (access.isGranted) access.afterGrant()
      }
  val always =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { access.refresh() }
  access.askOnce = {
    once.launch(
        buildList {
              add(Manifest.permission.ACCESS_FINE_LOCATION)
              add(Manifest.permission.ACCESS_COARSE_LOCATION)
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
              }
            }
            .toTypedArray(),
    )
  }
  access.askAlways = { always.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { access.refresh() }
  // Like OwnTracks, record from the first moment it is allowed, unless the user paused it.
  LaunchedEffect(access.isGranted) {
    if (access.isGranted && !Recorder.hasBeenSet(context)) Recorder.start(context)
  }
  return access
}

/** The one thing that keeps the recorder from working fully, if there is one. */
@Composable
fun RecordingNotice(access: LocationAccess, modifier: Modifier = Modifier) {
  val recording by Recorder.recording.collectAsStateWithLifecycle()
  when {
    access.isDenied -> Notice(R.string.location_needed, R.string.open_settings, modifier, access::openAppSettings)
    !access.isGranted ->
        Notice(R.string.location_intro, R.string.allow, modifier) { access.use {} }
    !access.isTurnedOn ->
        Notice(R.string.location_off, R.string.open_settings, modifier, access::openLocationSettings)
    recording && !access.isGrantedAlways ->
        Notice(R.string.always_hint, R.string.allow, modifier) { access.askAlways() }
  }
}

@Composable
private fun Notice(text: Int, action: Int, modifier: Modifier, onClick: () -> Unit) =
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(text), Modifier.weight(1f), style = Kit.body)
      TextButton(onClick) { Text(stringResource(action), style = Kit.label, color = Kit.trail) }
    }

private fun Context.has(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
