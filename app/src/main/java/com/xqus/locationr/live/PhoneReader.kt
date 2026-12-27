package com.xqus.locationr.live

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.location.altitude.AltitudeConverter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import java.io.IOException
import kotlin.math.roundToInt

/** Reads the details once, for a message that is about to be sent. Nothing here listens or repeats. */
internal class PhoneReader(private val context: Context) {
  /** Where the speed, course and height of a fix come from. */
  @Volatile private var newest: Location? = null

  // It keeps what it has read of its map of heights.
  private val heights by lazy {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) AltitudeConverter() else null
  }

  fun onLocation(location: Location) {
    newest = location
  }

  /** Not on the main thread, because the height may be read from a file. */
  fun read(measuredAt: Long): PhoneDetails {
    val location = newest?.takeIf { it.time == measuredAt }
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    return PhoneDetails(
        batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else null,
        power =
            when (battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
              BatteryManager.BATTERY_STATUS_CHARGING -> PhoneDetails.Power.Charging
              BatteryManager.BATTERY_STATUS_FULL -> PhoneDetails.Power.Full
              BatteryManager.BATTERY_STATUS_DISCHARGING,
              BatteryManager.BATTERY_STATUS_NOT_CHARGING -> PhoneDetails.Power.NotCharging
              else -> null
            },
        speedKmh = location?.takeIf { it.hasSpeed() }?.let { it.speed * 3.6 },
        course = location?.takeIf { it.hasBearing() }?.bearing?.roundToInt()?.mod(360),
        height = location?.let(::aboveSea),
        network = network(),
    )
  }

  /** Android's plain altitude is measured from an ellipsoid, about 40 m off in Norway. */
  private fun aboveSea(location: Location): Int? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
    val copy = Location(location)
    if (!copy.hasMslAltitude()) {
      if (!copy.hasAltitude()) return null
      try {
        heights?.addMslAltitudeToLocation(context, copy)
      } catch (_: IOException) {
        return null
      } catch (_: IllegalArgumentException) {
        return null
      }
    }
    val isSure = copy.hasMslAltitudeAccuracy() && copy.mslAltitudeAccuracyMeters <= LEAST_SURE_METERS
    return if (copy.hasMslAltitude() && isSure) copy.mslAltitudeMeters.roundToInt() else null
  }

  private fun network(): PhoneDetails.Network? {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val now = manager.getNetworkCapabilities(manager.activeNetwork) ?: return null
    return when {
      now.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> PhoneDetails.Network.Wifi
      now.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> PhoneDetails.Network.Mobile
      else -> null
    }
  }

  private companion object {
    const val LEAST_SURE_METERS = 50f
  }
}
