package org.owntracks.android.support.receiver

// Derived from OwnTracks. Modified for Locationr, 2026: starts only if the user left recording on
// and Android allows location in the background.

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.owntracks.android.services.Recorder
import org.owntracks.android.services.isGranted

class StartBackgroundServiceReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (
        intent.action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            intent.action != Intent.ACTION_BOOT_COMPLETED
    ) {
      return
    }
    if (!context.isGranted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) return
    try {
      Recorder.resume(context)
    } catch (_: IllegalStateException) {
      // Android refused a start from the background. Opening the app starts it again.
    }
  }
}
