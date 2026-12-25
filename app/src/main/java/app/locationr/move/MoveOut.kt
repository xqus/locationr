package app.locationr.move

import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.net.toUri
import app.locationr.LocationrApp
import java.io.IOException
import org.owntracks.android.services.Recorder

/**
 * Hands the history to Locationr under its new app ID. Android sees that as another app, which can't
 * open this one's keys, so the history is opened here and sealed again there. It passes straight from
 * app to app, and only to one that is signed with the same key.
 */
class MoveOut(private val app: LocationrApp) {
  sealed interface Result {
    data class Done(val positions: Int, val posts: Int) : Result

    /** The new app has no key yet, because it was never unlocked. */
    data object NotReady : Result

    data object Failed : Result
  }

  /** Can be run again: the new app knows what it has, and only the rest is sent. */
  fun run(): Result {
    if (!isNewAppInstalled(app)) return Result.Failed
    return try {
      val state = call("state")
      if (!state.getBoolean("ready")) return Result.NotReady
      Recorder.stop(app)
      val positions = sendAll("points", state.getLong("points"), app.vault::pointsForMove)
      val posts = sendAll("posts", state.getLong("posts"), app.vault::postsForMove)
      call(
          "settings",
          Bundle().apply {
            putString("relay", app.settings.relay)
            putString("name", app.settings.name)
            putString("map_style", app.settings.mapStyle)
          },
      )
      Result.Done(positions, posts)
    } catch (_: Exception) {
      // The app locked itself, or the new app was closed or removed. What has arrived there stays.
      Result.Failed
    }
  }

  private fun sendAll(kind: String, from: Long, read: (Long, Int) -> List<Pair<Long, ByteArray>>): Int {
    var through = from
    var sent = 0
    while (true) {
      val rows = read(through, CHUNK)
      if (rows.isEmpty()) return sent
      through = rows.last().first
      val answer =
          call(
              kind,
              Bundle().apply {
                putLong("through", through)
                putInt("count", rows.size)
                rows.forEachIndexed { i, (_, data) -> putByteArray("$i", data) }
              },
          )
      if (answer.getLong(kind) != through) throw IOException("The new app did not store the $kind")
      sent += rows.size
    }
  }

  private fun call(method: String, extras: Bundle? = null): Bundle =
      app.contentResolver.call("content://$NEW_ID.move".toUri(), method, null, extras)
          ?: throw IOException("No answer to $method")

  companion object {
    private const val NEW_ID = "com.xqus.locationr"

    /** Keeps each call well under the 1 MB that Android allows. */
    private const val CHUNK = 2_000

    fun isNewAppInstalled(context: Context): Boolean =
        context.packageManager.checkSignatures(context.packageName, NEW_ID) == PackageManager.SIGNATURE_MATCH
  }
}
