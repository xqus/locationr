package org.owntracks.android.location

// Modified for Locationr, 2026: logging removed so positions never reach the system log; high
// accuracy uses the fused provider when the phone has one, also for a single location, which reports
// an error if there is none.

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresPermission
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import androidx.core.os.ExecutorCompat
import java.util.WeakHashMap

class AospLocationProviderClient(val context: Context) : LocationProviderClient() {
  enum class LocationSources {
    GPS,
    FUSED,
    NETWORK,
    PASSIVE,
  }

  private val locationManager =
      context.getSystemService(Context.LOCATION_SERVICE) as LocationManager?

  private val availableLocationProviders =
      (locationManager?.allProviders?.run {
        LocationSources.entries.filter { contains(it.name.lowercase()) }.toSet()
      } ?: emptySet())

  private val callbacks = WeakHashMap<LocationCallback, LocationListenerCompat>()

  private fun locationSourcesForPriority(priority: LocatorPriority): Set<LocationSources> =
      when (priority) {
        LocatorPriority.HighAccuracy ->
            if (LocationSources.FUSED in availableLocationProviders) setOf(LocationSources.FUSED)
            else setOf(LocationSources.GPS).intersect(availableLocationProviders)
        else ->
            setOf(LocationSources.FUSED, LocationSources.NETWORK, LocationSources.PASSIVE)
                .intersect(availableLocationProviders)
      }

  @RequiresPermission(
      anyOf =
          ["android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"],
  )
  override fun singleHighAccuracyLocation(clientCallBack: LocationCallback, looper: Looper) {
    val source = locationSourcesForPriority(LocatorPriority.HighAccuracy).firstOrNull()
    if (source == null) return clientCallBack.onLocationError()
    locationManager?.run {
      LocationManagerCompat.getCurrentLocation(
          this,
          source.name.lowercase(),
          android.os.CancellationSignal(),
          ExecutorCompat.create(Handler(looper)),
      ) { location: Location? ->
        if (location == null) clientCallBack.onLocationError()
        else clientCallBack.onLocationResult(LocationResult(location))
      }
    }
  }

  @RequiresPermission(
      anyOf =
          ["android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"],
  )
  override fun actuallyRequestLocationUpdates(
      locationRequest: LocationRequest,
      clientCallBack: LocationCallback,
      looper: Looper,
  ) {
    locationManager?.run {
      // Explicit overrides, not a SAM lambda: these three methods are only default on API 31+,
      // so a lambda here throws AbstractMethodError on older devices when the OS calls them.
      val listener =
          object : LocationListenerCompat {
            override fun onLocationChanged(location: Location) {
              clientCallBack.onLocationResult(LocationResult(location))
            }

            override fun onProviderEnabled(provider: String) {}

            override fun onProviderDisabled(provider: String) {}

            @Suppress("DEPRECATION")
            override fun onStatusChanged(provider: String, status: Int, extras: Bundle?) {}
          }
      callbacks[clientCallBack] = listener
      locationSourcesForPriority(locationRequest.priority)
          .forEach {
            LocationManagerCompat.requestLocationUpdates(
                this,
                it.name.lowercase(),
                LocationRequestCompat.Builder(locationRequest.interval.toMillis())
                    .setQuality(qualityForPriority(locationRequest.priority))
                    .setMinUpdateDistanceMeters(locationRequest.smallestDisplacement ?: 10f)
                    .build(),
                ExecutorCompat.create(Handler(looper)),
                listener,
            )
          }
    }
  }

  override fun removeLocationUpdates(clientCallBack: LocationCallback) {
    callbacks.getOrDefault(clientCallBack, null)?.apply {
      locationManager?.let { LocationManagerCompat.removeUpdates(it, this) }
      callbacks.remove(clientCallBack)
    }
  }

  override fun flushLocations() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      callbacks.values.zip(availableLocationProviders).forEach {
        try {
          locationManager?.requestFlush(it.second.name.lowercase(), it.first, 0)
        } catch (_: IllegalArgumentException) {
          // This listener is not registered with this provider, so there is nothing to flush.
        }
      }
    }
  }

  @Suppress("MissingPermission")
  override fun getLastLocation(): Location? = locationManager?.run {
    availableLocationProviders
        .map { getLastKnownLocation(it.name.lowercase()) }
        .maxByOrNull { it?.time ?: 0 }
  }
}

// Without an explicit quality, LocationManager requests BALANCED, which the fused provider can
// serve with GNSS. The priority must reach the provider for LowPower to mean network-only.
internal fun qualityForPriority(priority: LocatorPriority): Int =
    when (priority) {
      LocatorPriority.HighAccuracy -> LocationRequestCompat.QUALITY_HIGH_ACCURACY
      LocatorPriority.BalancedPowerAccuracy -> LocationRequestCompat.QUALITY_BALANCED_POWER_ACCURACY
      LocatorPriority.LowPower,
      LocatorPriority.NoPower -> LocationRequestCompat.QUALITY_LOW_POWER
    }
