package com.xqus.locationr.lists

import android.content.Context
import com.xqus.locationr.BuildConfig
import com.xqus.locationr.geo.PlaceList
import com.xqus.locationr.vault.SavedList
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The lists the user has. A list that is off keeps its visits, but is not on the map. */
class MyList(val list: PlaceList, val isOn: Boolean)

/** What to take from a backup: the lists that are not on this phone. */
fun toRestore(saved: List<SavedList>, added: Set<String>): List<SavedList> =
    saved.distinctBy { it.id }.filter { it.id !in added && ListIndex.isId(it.id) }

/**
 * The place lists. There are none until the user adds one, which downloads it from the project's
 * website, which GitHub serves. The index of all lists is downloaded whole: searching and sorting
 * happen on the phone, so nobody learns what was searched for or from where.
 */
class PlaceLists(context: Context) {
  private val folder = File(context.filesDir, "lists")
  private val indexFile = File(folder, "index.json")
  private val prefs = context.getSharedPreferences("lists", Context.MODE_PRIVATE)
  private val turn = Mutex()
  private val mineFlow = MutableStateFlow<List<MyList>?>(null)
  private val indexFlow = MutableStateFlow<List<ListEntry>>(emptyList())

  /** Null until read. */
  val mine: StateFlow<List<MyList>?> = mineFlow.asStateFlow()
  val index: StateFlow<List<ListEntry>> = indexFlow.asStateFlow()

  suspend fun load() = locked { if (mineFlow.value == null) read() }

  suspend fun setOn(id: String, isOn: Boolean) = locked {
    prefs.edit().putStringSet(OFF, if (isOn) ids(OFF) - id else ids(OFF) + id).apply()
    mineFlow.value = mineFlow.value?.map { if (it.list.id == id) MyList(it.list, isOn) else it }
  }

  /** @throws IOException if the list could not be downloaded */
  suspend fun add(entry: ListEntry) = locked {
    val list = download(entry)
    prefs.edit().putStringSet(ADDED, ids(ADDED) + entry.id).putStringSet(OFF, ids(OFF) - entry.id).apply()
    mineFlow.value = mineFlow.value.orEmpty().filter { it.list.id != entry.id } + MyList(list, isOn = true)
  }

  suspend fun remove(id: String) = locked {
    prefs.edit().putStringSet(ADDED, ids(ADDED) - id).putStringSet(OFF, ids(OFF) - id).apply()
    file(id).delete()
    mineFlow.value = mineFlow.value?.filter { it.list.id != id }
  }

  /**
   * Downloads the index and the lists of the user that have changed, if that was not done today.
   *
   * @throws IOException if there is no connection
   */
  suspend fun refresh() = locked {
    val now = System.currentTimeMillis()
    if (indexFile.exists() && now - prefs.getLong(CHECKED, 0) in 0 until DAY) return@locked
    val text = String(fetch("index.json", MAX_INDEX_BYTES))
    val entries = ListIndex.parse(text)
    if (entries.isEmpty()) throw IOException("Not an index")
    write(indexFile, text.toByteArray())
    val used = mineFlow.value.orEmpty().associate { it.list.id to hash(file(it.list.id).readBytes()) }
    val changed = entries.filter { it.id in used && it.sha256 != used[it.id] }
    changed.forEach(::download)
    prefs.edit().putLong(CHECKED, now).apply()
    if (changed.isEmpty()) indexFlow.value = entries else read()
  }

  /** What a backup needs to bring the user's lists to another phone. */
  suspend fun saved(): List<SavedList> = locked {
    if (mineFlow.value == null) read()
    mineFlow.value.orEmpty().map { SavedList(it.list.id, it.isOn, file(it.list.id).readText()) }
  }

  /**
   * Adds the lists that are not here, without a download, and leaves those that are here as they are.
   *
   * @return whether any was added
   */
  suspend fun restore(saved: List<SavedList>): Boolean = locked {
    val new = toRestore(saved, ids(ADDED)).filter { PlaceList.parse(it.id, it.text) != null }
    if (new.isEmpty()) return@locked false
    new.forEach { write(file(it.id), it.text.toByteArray()) }
    prefs
        .edit()
        .putStringSet(ADDED, ids(ADDED) + new.map { it.id })
        .putStringSet(OFF, ids(OFF) + new.filter { !it.isOn }.map { it.id })
        .apply()
    read()
    true
  }

  /** Back to how the app came. */
  fun clear() {
    prefs.edit().clear().apply()
    folder.deleteRecursively()
    mineFlow.value = null
    indexFlow.value = emptyList()
  }

  private suspend fun <T> locked(work: () -> T): T = withContext(Dispatchers.IO) { turn.withLock { work() } }

  private fun ids(key: String): Set<String> = prefs.getStringSet(key, null).orEmpty().toSet()

  private fun read() {
    if (prefs.getInt(VERSION, 0) != BuildConfig.VERSION_CODE) {
      // Someone who has just updated the app looks for the new lists, also if they looked earlier today.
      prefs.edit().putInt(VERSION, BuildConfig.VERSION_CODE).remove(CHECKED).apply()
    }
    val off = ids(OFF)
    mineFlow.value =
        ids(ADDED).mapNotNull { id ->
          runCatching { PlaceList.parse(id, file(id).readText()) }.getOrNull()?.let { MyList(it, id !in off) }
        }
    indexFlow.value = if (indexFile.exists()) ListIndex.parse(indexFile.readText()) else emptyList()
  }

  private fun file(id: String): File {
    require(ListIndex.isId(id))
    return File(folder, "$id.csv")
  }

  private fun download(entry: ListEntry): PlaceList {
    val bytes = fetch("${entry.id}.csv", MAX_LIST_BYTES)
    // The website may be updated between the two downloads.
    if (hash(bytes) != entry.sha256) throw IOException("Not the list that the index describes")
    val list = PlaceList.parse(entry.id, String(bytes)) ?: throw IOException("Not a list")
    write(file(entry.id), bytes)
    return list
  }

  private fun write(file: File, bytes: ByteArray) {
    file.parentFile!!.mkdirs()
    val new = File(file.path + ".new")
    new.writeBytes(bytes)
    if (!new.renameTo(file)) throw IOException("Could not save the list")
  }

  private fun fetch(path: String, most: Int): ByteArray {
    val connection = URL(ADDRESS + path).openConnection() as HttpURLConnection
    try {
      connection.connectTimeout = TIMEOUT_MILLIS
      connection.readTimeout = TIMEOUT_MILLIS
      connection.instanceFollowRedirects = false
      connection.useCaches = false
      // Android would tell the model of the phone.
      connection.setRequestProperty("User-Agent", "Locationr")
      if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
      val result = ByteArrayOutputStream()
      connection.inputStream.use { input ->
        val buffer = ByteArray(16_384)
        while (true) {
          val read = input.read(buffer)
          if (read < 0) break
          result.write(buffer, 0, read)
          if (result.size() > most) throw IOException("Too large")
        }
      }
      return result.toByteArray()
    } finally {
      connection.disconnect()
    }
  }

  private fun hash(bytes: ByteArray) =
      MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

  companion object {
    /** Made by tools/build_lists.py and published by .github/workflows/pages.yml. */
    private const val ADDRESS = "https://xqus.github.io/locationr/lists/"
    const val HOW_TO = "https://github.com/xqus/locationr/tree/main/lists#readme"

    fun sourceOf(id: String) = "https://github.com/xqus/locationr/blob/main/lists/$id.csv"

    private const val OFF = "off"
    private const val ADDED = "added"
    private const val CHECKED = "checked"
    private const val VERSION = "version"
    private const val DAY = 24 * 60 * 60_000L
    private const val TIMEOUT_MILLIS = 15_000
    private const val MAX_INDEX_BYTES = 8_000_000
    private const val MAX_LIST_BYTES = 2_000_000
  }
}
