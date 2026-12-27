package com.xqus.locationr.export

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import com.xqus.locationr.LocationrApp
import com.xqus.locationr.lists.PlaceLists
import com.xqus.locationr.live.Settings
import com.xqus.locationr.live.VaultLockedException
import com.xqus.locationr.track.Gpx
import com.xqus.locationr.vault.Backup
import com.xqus.locationr.vault.BackupContents
import com.xqus.locationr.vault.BackupException
import com.xqus.locationr.vault.Vault
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Period {
  Month,
  Year,
  Everything;

  /** The first moment in it. */
  fun start(today: LocalDate, zone: ZoneId): Long {
    val day =
        when (this) {
          Month -> today.withDayOfMonth(1)
          Year -> today.withDayOfYear(1)
          Everything -> return Long.MIN_VALUE
        }
    return day.atStartOfDay(zone).toInstant().toEpochMilli()
  }

  fun fileName(today: LocalDate): String =
      when (this) {
        Month -> "locationr-${today.toString().take(7)}.gpx"
        Year -> "locationr-${today.year}.gpx"
        Everything -> "locationr-everything-$today.gpx"
      }
}

/** Whether it is time to remind the user of a backup. A clock that was set back does not count as time passed. */
fun needsBackup(lastBackup: Long, now: Long): Boolean = now - lastBackup >= BACKUP_DAYS * 24 * 60 * 60_000L

const val BACKUP_DAYS = 14

/**
 * Makes files of the history for the user to share or save, and reads backups.
 *
 * It lives as long as the app and not as long as a page, because the app can lock while the user
 * looks for a place in another app. Only one file is kept, in the app's cache.
 */
class Exports(
    private val context: Context,
    private val vault: Vault,
    private val settings: Settings,
    private val lists: PlaceLists,
) {
  sealed interface Making {
    data object Idle : Making

    data object Working : Making

    /** Nothing was recorded in the period, or all of it in private zones. */
    data object Nothing : Making

    data object Failed : Making

    data class Ready(val name: String, val size: Long) : Making {
      val isBackup
        get() = name.endsWith(BACKUP_ENDING)
    }
  }

  enum class Saving {
    No,
    Working,
    Done,
    Failed,
  }

  sealed interface Restoring {
    data object Idle : Restoring

    data object Working : Restoring

    data class Refused(val reason: BackupException.Reason) : Restoring

    /** The file could not be read, or the history not be written. */
    data object Failed : Restoring

    data class Done(
        val positions: Int,
        val posts: Int,
        val zones: Int,
        val skipped: Int,
        /** Whether any place list was added or turned off. */
        val hasLists: Boolean,
    ) : Restoring
  }

  class Picked(val uri: Uri, val name: String, val size: Long?)

  private val scope = MainScope()
  private val directory = File(context.cacheDir, DIRECTORY)

  private val _making = MutableStateFlow<Making>(Making.Idle)
  val making: StateFlow<Making> = _making

  private val _saving = MutableStateFlow(Saving.No)
  val saving: StateFlow<Saving> = _saving

  private val _picked = MutableStateFlow<Picked?>(null)
  /** The file to restore. */
  val picked: StateFlow<Picked?> = _picked

  private val _restoring = MutableStateFlow<Restoring>(Restoring.Idle)
  val restoring: StateFlow<Restoring> = _restoring

  /** Removes what is left from before. Another app may still be reading a file that is new. */
  fun init() {
    scope.launch(Dispatchers.IO) {
      val now = System.currentTimeMillis()
      directory.listFiles()?.forEach { if (now - it.lastModified() !in 0..KEEP_MILLIS) it.delete() }
    }
  }

  /** Back to the start, for a page that is opened again. The file stays for the app that reads it. */
  fun reset() {
    if (_making.value != Making.Working) _making.value = Making.Idle
    // A file that was picked but not restored stays, because the app may have locked in between.
    if (_restoring.value is Restoring.Done) {
      _restoring.value = Restoring.Idle
      _picked.value = null
    }
  }

  fun clear() {
    reset()
    _picked.value = null
    scope.launch(Dispatchers.IO) { directory.deleteRecursively() }
  }

  fun makeBackup(password: String) =
      make("locationr-backup-${LocalDate.now()}$BACKUP_ENDING") { file ->
        val contents = vault.contents().copy(lists = lists.saved())
        file.outputStream().buffered().use { Backup.write(contents, password, it) }
        true
      }

  fun makeGpx(period: Period, hidePrivate: Boolean) {
    val today = LocalDate.now()
    val zone = ZoneId.systemDefault()
    make(period.fileName(today)) { file ->
      val contents = vault.contents()
      val sorted = contents.points.sortedBy { it.timeMillis }
      val (points, posts) =
          Gpx.select(sorted, contents.posts, contents.zones, period.start(today, zone), hidePrivate)
      if (points.isEmpty() && posts.isEmpty()) return@make false
      file.bufferedWriter().use { Gpx.write(points, posts, zone, it) }
      true
    }
  }

  /** @param write gives false if there is nothing to write */
  private fun make(name: String, write: suspend (File) -> Boolean) {
    if (_making.value == Making.Working) return
    _making.value = Making.Working
    _saving.value = Saving.No
    scope.launch {
      _making.value =
          withContext(Dispatchers.IO) {
            val unfinished = File(directory, UNFINISHED)
            try {
              directory.deleteRecursively()
              directory.mkdirs()
              val file = File(directory, name)
              when {
                !write(unfinished) -> Making.Nothing
                !unfinished.renameTo(file) -> Making.Failed
                else -> Making.Ready(name, file.length())
              }
            } catch (e: Exception) {
              // Whatever it was, the user must know that there is no file.
              Log.w("Exports", "The file could not be made", e)
              Making.Failed
            } finally {
              unfinished.delete()
            }
          }
    }
  }

  /** Opens the phone's list of apps to share with. */
  fun shareIntent(ready: Making.Ready): Intent {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", File(directory, ready.name))
    val send =
        Intent(Intent.ACTION_SEND)
            .setType(type(ready.name))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (!ready.isBackup) return Intent.createChooser(send, null)
    // Android calls this once an app is picked, and not if the user goes back.
    val onPicked =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, SharedReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    return Intent.createChooser(send, null, onPicked.intentSender)
  }

  /** Copies the file to a place that the user picked. Works also if the app was closed meanwhile. */
  fun saveTo(uri: Uri) {
    _saving.value = Saving.Working
    scope.launch {
      _saving.value =
          withContext(Dispatchers.IO) {
            try {
              val file = directory.listFiles()?.singleOrNull() ?: throw IOException("The file is gone")
              val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("No output")
              output.use { to -> file.inputStream().use { it.copyTo(to) } }
              if (file.name.endsWith(BACKUP_ENDING)) onKept()
              Saving.Done
            } catch (e: Exception) {
              // The other app can fail in any way.
              Log.w("Exports", "The file could not be saved", e)
              Saving.Failed
            }
          }
    }
  }

  /** True also if there never was one. */
  fun needsBackup(): Boolean = needsBackup(settings.lastBackup, System.currentTimeMillis())

  /** A backup has left the app. */
  internal fun onKept() {
    settings.lastBackup = System.currentTimeMillis()
  }

  fun pick(uri: Uri) {
    _restoring.value = Restoring.Idle
    scope.launch {
      _picked.value =
          withContext(Dispatchers.IO) {
            var name: String? = null
            var size: Long? = null
            try {
              context.contentResolver.query(uri, null, null, null, null)?.use {
                if (!it.moveToFirst()) return@use
                val nameColumn = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeColumn = it.getColumnIndex(OpenableColumns.SIZE)
                if (nameColumn >= 0) name = it.getString(nameColumn)
                if (sizeColumn >= 0 && !it.isNull(sizeColumn)) size = it.getLong(sizeColumn)
              }
            } catch (e: RuntimeException) {
              // The file may still be readable.
              Log.w("Exports", "The file's name could not be read", e)
            }
            Picked(uri, name ?: uri.lastPathSegment.orEmpty(), size)
          }
    }
  }

  fun restore(file: Picked, password: String) {
    if (_restoring.value == Restoring.Working) return
    _restoring.value = Restoring.Working
    scope.launch {
      _restoring.value =
          withContext(Dispatchers.IO) {
            try {
              val input = context.contentResolver.openInputStream(file.uri) ?: throw IOException("No input")
              val backup = input.use { Backup.read(it, password) }
              val added = vault.restore(backup)
              val hasLists = lists.restore(backup.lists)
              // What is in the file twice was not on the phone because of that.
              val different = backup.missingIn(BackupContents(emptyList(), emptyList(), emptyList()))
              Restoring.Done(
                  added.points.size,
                  added.posts.size,
                  added.zones.size,
                  different.count - added.count,
                  hasLists,
              )
            } catch (e: BackupException) {
              Restoring.Refused(e.reason)
            } catch (_: VaultLockedException) {
              Restoring.Failed
            } catch (e: Exception) {
              Log.w("Exports", "The backup could not be restored", e)
              Restoring.Failed
            }
          }
    }
  }

  private val BackupContents.count
    get() = points.size + posts.size + zones.size

  companion object {
    const val DIRECTORY = "exports"
    const val BACKUP_ENDING = ".lbk"
    private const val UNFINISHED = "unfinished"
    private const val KEEP_MILLIS = 60 * 60_000L

    fun type(name: String) =
        if (name.endsWith(".gpx")) "application/gpx+xml" else "application/octet-stream"
  }
}

class SharedReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) =
      (context.applicationContext as LocationrApp).exports.onKept()
}
