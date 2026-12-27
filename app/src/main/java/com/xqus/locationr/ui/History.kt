package com.xqus.locationr.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import com.xqus.locationr.LocationrApp
import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Pois
import com.xqus.locationr.lists.MyList
import com.xqus.locationr.track.Insights
import com.xqus.locationr.track.Stays
import com.xqus.locationr.track.Visits
import com.xqus.locationr.vault.Post
import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Vault
import com.xqus.locationr.vault.Zone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import org.owntracks.android.services.Recorder

/** The opened history. It lives only as long as the app is unlocked. */
@Stable
class History(private val vault: Vault) {
  var points by mutableStateOf(emptyList<TrackPoint>())
    internal set

  var posts by mutableStateOf(emptyList<Post>())
    internal set

  /** Null until read, so that nobody takes "not read yet" for "nothing is private". */
  var zones by mutableStateOf<List<Zone>?>(null)
    private set

  /** True once the stored positions have been read. */
  var isRead by mutableStateOf(false)
    internal set

  var geo by mutableStateOf<Geo?>(null)
    internal set

  /** Null until worked out for the first time, then at most half a minute behind. */
  var insights by mutableStateOf<Insights?>(null)
    internal set

  /** The place lists the user has. Null until read. */
  var lists by mutableStateOf<List<MyList>?>(null)
    internal set

  /** The visits to all the places of [lists], also of those that are off. Null until worked out for the first time. */
  var visits by mutableStateOf<Visits?>(null)
    internal set

  /**
   * Calls [use] with the stored positions and again when there are new ones. New positions wait until [use] is done.
   * If they stopped it instead, a slow phone in Hike mode would never finish.
   */
  internal suspend fun eachPoints(use: suspend (List<TrackPoint>) -> Unit) =
      snapshotFlow { if (isRead) points else null }.conflate().collect { if (it != null) use(it) }

  internal suspend fun loadZones() {
    zones = withContext(Dispatchers.IO) { vault.zones() }
  }

  suspend fun saveZone(zone: Zone) {
    withContext(Dispatchers.IO) { vault.saveZone(zone) }
    loadZones()
  }

  suspend fun removeZone(zone: Zone) {
    withContext(Dispatchers.IO) { vault.removeZone(zone) }
    loadZones()
  }
}

@Composable
fun rememberHistory(vault: Vault): History {
  val context = LocalContext.current.applicationContext
  val settings = (context as LocationrApp).settings
  val history = remember { History(vault) }
  LaunchedEffect(vault) {
    var last = 0L
    vault.changes.collect {
      // Before the positions, or what is private would not be known yet. A backup can bring zones.
      history.loadZones()
      val (added, id) = withContext(Dispatchers.IO) { vault.read(last) }
      last = id
      if (added.isNotEmpty()) {
        // Stored in the order they came, which is not the order of time if the clock was changed.
        history.points =
            withContext(Dispatchers.Default) { (history.points + added).sortedBy { it.timeMillis } }
      }
      history.posts = withContext(Dispatchers.IO) { vault.posts() }
      history.isRead = true
    }
  }
  LaunchedEffect(vault) {
    val geo = withContext(Dispatchers.IO) { PlaceData.get(context) }
    history.geo = geo
    snapshotFlow { if (history.isRead) history.points else null }
        .conflate()
        .collect { points ->
          if (points == null) return@collect
          val insights =
              withContext(Dispatchers.Default) {
                Insights.of(points, geo, now = System.currentTimeMillis().takeIf { Recorder.recording.value })
              }
          // Before the new guesses are shown, or the old zones would lie beside them.
          if (!settings.hasMovedZones) {
            val zones = history.zones.orEmpty()
            withContext(Dispatchers.Default) { Stays.moveZones(zones, points, insights) }
                .forEach { history.saveZone(it) }
            settings.hasMovedZones = true
          }
          history.insights = insights
          delay(30_000)
        }
  }
  val lists = context.lists
  LaunchedEffect(vault) {
    lists.load()
    lists.mine.collect { history.lists = it }
  }
  // Turning a list on or off changes nothing here, since the visits of all lists are counted.
  val counted = history.lists?.map { it.list }
  LaunchedEffect(vault, counted) {
    if (counted == null) return@LaunchedEffect
    val pois = withContext(Dispatchers.Default) { Pois(counted) }
    history.eachPoints { points ->
      history.visits =
          withContext(Dispatchers.Default) {
            Visits.of(points, pois, now = System.currentTimeMillis().takeIf { Recorder.recording.value })
          }
      delay(30_000)
    }
  }
  return history
}

/** Public map data, the same for everyone, so it may stay in memory while the app is locked. */
private object PlaceData {
  private var geo: Geo? = null

  @Synchronized
  fun get(context: Context): Geo = geo ?: Geo.read(context.assets::open).also { geo = it }
}
