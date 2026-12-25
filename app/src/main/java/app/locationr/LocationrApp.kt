package app.locationr

import android.app.Application
import app.locationr.vault.TrackPoint
import app.locationr.vault.Vault
import org.maplibre.android.MapLibre
import org.maplibre.android.offline.OfflineManager
import org.owntracks.android.services.Recorder

class LocationrApp : Application() {
  lateinit var vault: Vault
    private set

  lateinit var lock: AppLock
    private set

  override fun onCreate() {
    super.onCreate()
    vault = Vault(this)
    lock = AppLock(this, vault)
    Recorder.init(this) { location, startsNewTrack ->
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
