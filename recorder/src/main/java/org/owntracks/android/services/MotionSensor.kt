package org.owntracks.android.services

// Derived from OwnTracks' SignificantMotionSensor. Modified for Locationr, 2026: it only tells that
// the phone began to move, once for each time it is asked.

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener

/** Notices walking and driving while the phone sleeps, at hardly any cost. Some phones have none. */
internal class MotionSensor(context: Context, private val onMotion: () -> Unit) {
  private val manager = context.getSystemService(SensorManager::class.java)
  private val sensor: Sensor? = manager.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)

  private val listener =
      object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent?) = onMotion()
      }

  /** Calls [onMotion] on the main thread at the next movement. False if this phone can't. */
  fun waitForMotion(): Boolean {
    if (sensor == null) return false
    // Asking twice fails.
    manager.cancelTriggerSensor(listener, sensor)
    return manager.requestTriggerSensor(listener, sensor)
  }

  fun cancel() {
    if (sensor != null) manager.cancelTriggerSensor(listener, sensor)
  }
}
