package com.xqus.locationr

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.xqus.locationr.vault.Post
import com.xqus.locationr.vault.TrackPoint
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.cos
import kotlin.math.sin

/** Debug builds only: fills the vault with made-up days, to look at the screens. */
class DemoReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val vault = (context.applicationContext as LocationrApp).vault
    val zone = ZoneId.systemDefault()
    fun at(daysAgo: Long, hour: Int, minute: Int = 0) =
        LocalDate.now().minusDays(daysAgo).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
    fun add(time: Long, latitude: Double, longitude: Double) =
        vault.append(TrackPoint(time, latitude, longitude, 10f, Float.NaN, false))
    /** A straight way in [steps] steps, one a minute. */
    fun go(start: Long, from: Pair<Double, Double>, to: Pair<Double, Double>, steps: Int) {
      for (i in 0..steps) {
        val part = i.toDouble() / steps
        add(
            start + i * 60_000L,
            from.first + (to.first - from.first) * part,
            from.second + (to.second - from.second) * part,
        )
      }
    }
    val home = 60.3841 to 5.3327
    val work = 60.3926 to 5.3241
    // A trip to Lisboa, then home and work, and a hike.
    add(at(9, 6), 60.2934, 5.2181)
    add(at(9, 11), 38.7742, -9.1342)
    go(at(9, 12), 38.7742 to -9.1342, 38.7101 to -9.1370, 30)
    go(at(8, 9), 38.7101 to -9.1370, 38.6916 to -9.2160, 90)
    go(at(8, 14), 38.6916 to -9.2160, 38.7101 to -9.1370, 25)
    add(at(7, 10), 38.7742, -9.1342)
    add(at(7, 16), 60.2934, 5.2181)
    go(at(7, 17), 60.2934 to 5.2181, home, 25)
    for (day in 6L downTo 2L) {
      go(at(day, 8, 10), home, work, 18)
      go(at(day, 16, 5), work, home, 20)
    }
    go(at(1, 10), home, 60.37747 to 5.38713, 80)
    go(at(1, 12), 60.37747 to 5.38713, 60.41121 to 5.36135, 100)
    go(at(1, 14), 60.41121 to 5.36135, home, 70)
    go(at(0, 0, 5), home, 60.3850 to 5.3335, 2)
    // Two stays today, with positions that jump about, and a walk between them.
    val now = System.currentTimeMillis()
    fun stay(start: Long, minutes: Int, place: Pair<Double, Double>) {
      for (i in 0 until minutes / 3) {
        val away = 70.0 * ((i * 7) % 10) / 10
        add(start + i * 180_000L, place.first + away * sin(i * 2.4) / 111_195, place.second + away * cos(i * 2.4) / 55_000)
      }
    }
    val cafe = 60.3905 to 5.3250
    stay(now - 185 * 60_000L, 130, home)
    go(now - 55 * 60_000L, home, cafe, 15)
    stay(now - 39 * 60_000L, 39, cafe)
    vault.addPost(Post("ÆIN", 14, at(1, 13, 10), 60.3990, 5.3700))
  }
}
