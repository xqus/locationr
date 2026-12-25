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
import com.xqus.locationr.geo.Geo
import com.xqus.locationr.track.Insights
import com.xqus.locationr.vault.Post
import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Vault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import org.owntracks.android.services.Recorder

/** The opened history. It lives only as long as the app is unlocked. */
@Stable
class History {
  var points by mutableStateOf(emptyList<TrackPoint>())
    internal set

  var posts by mutableStateOf(emptyList<Post>())
    internal set

  /** True once the stored positions have been read. */
  var isRead by mutableStateOf(false)
    internal set

  var geo by mutableStateOf<Geo?>(null)
    internal set

  /** Null until worked out for the first time, then at most half a minute behind. */
  var insights by mutableStateOf<Insights?>(null)
    internal set
}

@Composable
fun rememberHistory(vault: Vault): History {
  val context = LocalContext.current.applicationContext
  val history = remember { History() }
  LaunchedEffect(vault) {
    var last = 0L
    vault.changes.collect {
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
          history.insights =
              withContext(Dispatchers.Default) {
                Insights.of(points, geo, now = System.currentTimeMillis().takeIf { Recorder.recording.value })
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
