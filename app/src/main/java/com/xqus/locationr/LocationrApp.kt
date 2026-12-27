package com.xqus.locationr

import android.app.Application
import com.xqus.locationr.export.Exports
import com.xqus.locationr.lists.PlaceLists
import com.xqus.locationr.live.LiveSharing
import com.xqus.locationr.live.RelayMonitor
import com.xqus.locationr.live.Settings
import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Vault
import org.maplibre.android.MapLibre
import org.maplibre.android.offline.OfflineManager
import org.owntracks.android.services.Recorder

class LocationrApp : Application() {
  lateinit var vault: Vault
    private set

  lateinit var lock: AppLock
    private set

  lateinit var settings: Settings
    private set

  lateinit var monitor: RelayMonitor
    private set

  lateinit var live: LiveSharing
    private set

  lateinit var exports: Exports
    private set

  val lists by lazy { PlaceLists(this) }

  override fun onCreate() {
    super.onCreate()
    vault = Vault(this)
    lock = AppLock(this, vault)
    settings = Settings(this)
    monitor = RelayMonitor(this, settings)
    live = LiveSharing(this, monitor, vault)
    exports = Exports(this, vault, settings, lists)
    exports.init()
    Recorder.init(this) { location, startsNewTrack ->
      live.onPosition(location)
      vault.append(
          TrackPoint(
              timeMillis = location.time,
              latitude = location.latitude,
              longitude = location.longitude,
              accuracyMeters = location.accuracy,
              altitudeMeters = if (location.hasAltitude()) location.altitude.toFloat() else Float.NaN,
              startsNewTrack = startsNewTrack,
          ),
      )
    }
    live.init()
  }

  /** Deletes the history, the friends and their keys, and which place lists were chosen, and ends all sharing. */
  fun startOver() {
    live.endAll()
    settings.clearSharing()
    settings.lastBackup = 0
    exports.clear()
    monitor.clear()
    lists.clear()
    lock.startOver()
  }

  /** Not in [onCreate], so the recorder can run without loading the map library. */
  val mapReady: Unit by lazy {
    MapLibre.getInstance(this)
    // Map images kept on disk would show which places were looked at.
    OfflineManager.getInstance(this)
        .setMaximumAmbientCacheSize(
            0,
            object : OfflineManager.FileSourceCallback {
              override fun onSuccess() {}

              override fun onError(message: String) {}
            },
        )
  }
}
