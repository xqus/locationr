package com.xqus.locationr.vault

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import com.xqus.locationr.live.Bond
import com.xqus.locationr.live.CodeToken
import com.xqus.locationr.live.FriendBook
import com.xqus.locationr.live.Identity
import com.xqus.locationr.live.Incoming
import com.xqus.locationr.live.Protocol
import com.xqus.locationr.live.VaultLockedException
import java.util.UUID
import javax.crypto.SecretKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The encrypted history.
 *
 * Every position is sealed with a segment key. The recorder makes a new segment key whenever it
 * starts and once a day, keeps it only in memory, and stores a copy that only [OwnerKey] can open.
 * After an unlock those copies are re-sealed with a master key, so the slow secure hardware is
 * asked once per segment and not on every unlock.
 */
class Vault(private val context: Context) {
  private class Segment(val id: String, val key: SecretKey, val startedAt: Long)

  private val ownerKey = OwnerKey(context)
  private var db = Db(context)

  /** The segment the recorder is writing. */
  private var writing: Segment? = null

  /** Present only while unlocked. */
  private var masterKey: SecretKey? = null
  private val openSegments = HashMap<String, SecretKey>()

  private val _changes = MutableStateFlow(0L)

  /** Changes whenever a position was added or everything was deleted. */
  val changes: StateFlow<Long> = _changes

  val isReady: Boolean
    get() = ownerKey.publicKey != null

  /** The bytes on the phone, with what SQLite keeps beside its file. */
  val sizeOnDisk: Long
    get() = listOf("", "-wal", "-shm").sumOf { context.getDatabasePath(Db.NAME + it).length() }

  /** Works while locked. Before the first unlock there is no key, so nothing is stored. */
  @Synchronized
  fun append(point: TrackPoint) {
    val segment = segmentForWriting() ?: return
    db.writableDatabase.insertOrThrow(
        "points",
        null,
        ContentValues().apply {
          put("segment", segment.id)
          put("data", Envelope.seal(segment.key, point.encode(), segment.id))
        },
    )
    _changes.value++
  }

  /**
   * Call right after the user has proved who they are.
   *
   * @throws KeyLostException if Android destroyed the key
   */
  @Synchronized
  fun unlock() {
    ownerKey.createIfMissing()
    val stored = db.readableDatabase.meta(MASTER)
    val master =
        if (stored != null) {
          ownerKey.unwrap(stored)
        } else {
          val fresh = Envelope.newKey()
          val wrapped = Envelope.wrapForOwner(ownerKey.publicKey!!, fresh)
          // Prove the key can be read back before anything depends on it.
          ownerKey.unwrap(wrapped)
          db.writableDatabase.insertOrThrow(
              "meta",
              null,
              ContentValues().apply {
                put("name", MASTER)
                put("value", wrapped)
              },
          )
          fresh
        }
    adoptNewSegments(master)
    masterKey = master
  }

  @Synchronized
  fun lock() {
    masterKey = null
    openSegments.clear()
    // Or keys for reading friends' messages would live on beside the file after they were replaced.
    db.writableDatabase.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
  }

  /** Positions stored after row [afterId], with the id of the last row read. */
  @Synchronized
  fun read(afterId: Long): Pair<List<TrackPoint>, Long> {
    val master = masterKey ?: return emptyList<TrackPoint>() to afterId
    var lastId = afterId
    val points = ArrayList<TrackPoint>()
    db.readableDatabase
        .rawQuery("SELECT id, segment, data FROM points WHERE id > ? ORDER BY id", arrayOf("$afterId"))
        .use { cursor ->
          while (cursor.moveToNext()) {
            lastId = cursor.getLong(0)
            val segment = cursor.getString(1)
            val key = openSegments.getOrPut(segment) { segmentKey(segment, master) }
            points += TrackPoint.decode(Envelope.open(key, cursor.getBlob(2), segment))
          }
        }
    return points to lastId
  }

  @Synchronized
  fun addPost(post: Post) {
    val segment = checkNotNull(segmentForWriting()) { "The vault was never unlocked" }
    db.writableDatabase.insertOrThrow(
        "posts",
        null,
        ContentValues().apply {
          put("segment", segment.id)
          put("data", Envelope.seal(segment.key, post.encode(), segment.id))
        },
    )
    _changes.value++
  }

  @Synchronized
  fun posts(): List<Post> {
    val master = masterKey ?: return emptyList()
    return db.readableDatabase.rawQuery("SELECT segment, data FROM posts ORDER BY id", null).use { cursor ->
      buildList {
        while (cursor.moveToNext()) {
          val segment = cursor.getString(0)
          val key = openSegments.getOrPut(segment) { segmentKey(segment, master) }
          add(Post.decode(Envelope.open(key, cursor.getBlob(1), segment)))
        }
      }
    }
  }

  /** The friends and the keys for live sharing. */
  internal val book =
      object : FriendBook {
        override val isOpen
          get() = synchronized(this@Vault) { masterKey != null }

        /** Made when it is first needed. */
        override fun identity(): Identity =
            open { master ->
              readableDatabase.meta(IDENTITY)?.let { Identity.decode(Envelope.open(master, it, IDENTITY)) }
                  ?: Protocol.newIdentity().also { putMeta(IDENTITY, Envelope.seal(master, it.encode(), IDENTITY)) }
            }

        override fun friends() =
            open { master -> rows("friends", "friend", master).map(Friend::decode).sortedBy { it.name.lowercase() } }

        override fun bond(friendId: String) =
            open { master -> rows("bonds", "bond", master, friendId).firstOrNull()?.let(Bond::decode) }

        override fun save(friend: Friend, bond: Bond?): Unit = open { master ->
          writableDatabase.transaction {
            put("friends", "friend", friend.id, friend.encode(), master)
            if (bond == null) delete("bonds", "id = ?", arrayOf(friend.id))
            else put("bonds", "bond", friend.id, bond.encode(), master)
            Unit
          }
        }

        override fun remove(friendId: String): Unit = open {
          writableDatabase.transaction {
            delete("friends", "id = ?", arrayOf(friendId))
            delete("bonds", "id = ?", arrayOf(friendId))
            Unit
          }
        }

        override fun requests() =
            open { master -> rows("requests", "request", master).map(Incoming::decode).sortedBy { it.receivedAt } }

        override fun save(incoming: Incoming) = open { master ->
          writableDatabase.put("requests", "request", incoming.friendId, incoming.encode(), master)
        }

        override fun removeRequest(friendId: String) = open {
          writableDatabase.delete("requests", "id = ?", arrayOf(friendId))
          Unit
        }

        override var token: CodeToken?
          get() = open { master ->
            readableDatabase.meta(TOKEN)?.let { CodeToken.decode(Envelope.open(master, it, TOKEN)) }
          }
          set(value) = open { master ->
            if (value == null) writableDatabase.delete("meta", "name = ?", arrayOf(TOKEN))
            else putMeta(TOKEN, Envelope.seal(master, value.encode(), TOKEN))
            Unit
          }

        private fun <T> open(use: Db.(SecretKey) -> T): T =
            synchronized(this@Vault) { db.use(masterKey ?: throw VaultLockedException()) }

        private fun Db.rows(table: String, kind: String, master: SecretKey, id: String? = null): List<ByteArray> {
          val where = if (id == null) "" else " WHERE id = ?"
          return readableDatabase
              .rawQuery("SELECT id, data FROM $table$where", if (id == null) null else arrayOf(id))
              .use { cursor ->
                buildList {
                  while (cursor.moveToNext()) {
                    add(Envelope.open(master, cursor.getBlob(1), "$kind ${cursor.getString(0)}"))
                  }
                }
              }
        }

        private fun SQLiteDatabase.put(table: String, kind: String, id: String, data: ByteArray, master: SecretKey) {
          val values = ContentValues()
          values.put("id", id)
          values.put("data", Envelope.seal(master, data, "$kind $id"))
          replaceOrThrow(table, null, values)
        }

        private fun Db.putMeta(name: String, value: ByteArray) {
          val values = ContentValues()
          values.put("name", name)
          values.put("value", value)
          writableDatabase.replaceOrThrow("meta", null, values)
        }
      }

  @Synchronized
  fun zones(): List<Zone> {
    val master = masterKey ?: return emptyList()
    return db.readableDatabase
        .rawQuery("SELECT id, data FROM zones", null)
        .use { cursor ->
          buildList {
            while (cursor.moveToNext()) {
              val id = cursor.getString(0)
              add(Zone.decode(id, Envelope.open(master, cursor.getBlob(1), "zone $id")))
            }
          }
        }
        .sortedBy { it.name.lowercase() }
  }

  /** Adds a zone, or replaces the one with the same id. */
  @Synchronized
  fun saveZone(zone: Zone) {
    val master = checkNotNull(masterKey) { "The vault is locked" }
    db.writableDatabase.replaceOrThrow(
        "zones",
        null,
        ContentValues().apply {
          put("id", zone.id)
          put("data", Envelope.seal(master, zone.encode(), "zone " + zone.id))
        },
    )
  }

  @Synchronized
  fun removeZone(zone: Zone) {
    db.writableDatabase.delete("zones", "id = ?", arrayOf(zone.id))
  }

  /** Everything that goes into a backup. The app must be unlocked. */
  @Synchronized
  fun contents(): BackupContents {
    if (masterKey == null) throw VaultLockedException()
    return BackupContents(read(0).first, posts(), zones())
  }

  /**
   * Adds what is not here already, and changes nothing that is. If it is interrupted, it can be done
   * again. The app must be unlocked when it starts.
   *
   * @return what was added
   */
  fun restore(backup: BackupContents): BackupContents {
    val missing = backup.missingIn(contents())
    // First, so that nothing from a private zone is ever here without it.
    missing.zones.forEach(::saveZone)
    // A few at a time, so that the recorder and the lock never wait long.
    for (points in missing.points.chunked(RESTORE_ROWS)) insert("points", points.map { it.encode() })
    for (posts in missing.posts.chunked(RESTORE_ROWS)) insert("posts", posts.map { it.encode() })
    _changes.value++
    return missing
  }

  @Synchronized
  private fun insert(table: String, rows: List<ByteArray>) {
    // Not in the transaction, because the segment stays in use if that fails.
    val segment = segmentForWriting() ?: throw VaultLockedException()
    db.writableDatabase.transaction {
      for (row in rows) {
        val values = ContentValues()
        values.put("segment", segment.id)
        values.put("data", Envelope.seal(segment.key, row, segment.id))
        insertOrThrow(table, null, values)
      }
    }
  }

  /** Deletes the history and its keys. This cannot be undone. */
  @Synchronized
  fun destroy() {
    lock()
    writing = null
    db.close()
    context.deleteDatabase(Db.NAME)
    ownerKey.destroy()
    db = Db(context)
    _changes.value++
  }

  private fun segmentForWriting(): Segment? {
    val now = System.currentTimeMillis()
    writing?.let { if (now - it.startedAt in 0..SEGMENT_MILLIS) return it }
    val publicKey = ownerKey.publicKey ?: return null
    val segment = Segment(UUID.randomUUID().toString(), Envelope.newKey(), now)
    db.writableDatabase.insertOrThrow(
        "segments",
        null,
        ContentValues().apply {
          put("id", segment.id)
          put("owner_wrapped", Envelope.wrapForOwner(publicKey, segment.key))
          // While unlocked there is no need to wait for the next unlock.
          masterKey?.let { put("master_wrapped", Envelope.seal(it, segment.key.encoded, segment.id)) }
        },
    )
    writing = segment
    return segment
  }

  private fun adoptNewSegments(master: SecretKey) {
    val pending = ArrayList<Pair<String, ByteArray>>()
    db.readableDatabase
        .rawQuery("SELECT id, owner_wrapped FROM segments WHERE master_wrapped IS NULL", null)
        .use { while (it.moveToNext()) pending += it.getString(0) to it.getBlob(1) }
    for ((id, wrapped) in pending) {
      val key = ownerKey.unwrap(wrapped)
      db.writableDatabase.update(
          "segments",
          ContentValues().apply { put("master_wrapped", Envelope.seal(master, key.encoded, id)) },
          "id = ?",
          arrayOf(id),
      )
    }
  }

  private fun segmentKey(id: String, master: SecretKey): SecretKey =
      db.readableDatabase
          .rawQuery("SELECT master_wrapped FROM segments WHERE id = ?", arrayOf(id))
          .use {
            check(it.moveToFirst() && !it.isNull(0)) { "Segment is missing its key" }
            Envelope.aesKey(Envelope.open(master, it.getBlob(0), id))
          }

  private fun SQLiteDatabase.meta(name: String): ByteArray? =
      rawQuery("SELECT value FROM meta WHERE name = ?", arrayOf(name)).use {
        if (it.moveToFirst()) it.getBlob(0) else null
      }

  /**
   * It waits for the disk with each write, which Android does not do by itself with write-ahead
   * logging. If the last writes were lost with the power, the keys for sending would be ahead of it.
   */
  private class Db(context: Context) :
      SQLiteOpenHelper(context, NAME, 5, SQLiteDatabase.OpenParams.Builder().setSynchronousMode("FULL").build()) {
    init {
      setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
      db.execSQL("CREATE TABLE meta (name TEXT PRIMARY KEY, value BLOB NOT NULL)")
      db.execSQL(
          "CREATE TABLE segments (id TEXT PRIMARY KEY, owner_wrapped BLOB NOT NULL, master_wrapped BLOB)",
      )
      db.execSQL(
          "CREATE TABLE points (id INTEGER PRIMARY KEY AUTOINCREMENT, segment TEXT NOT NULL REFERENCES segments(id), data BLOB NOT NULL)",
      )
      createPosts(db)
      createFriends(db)
      createZones(db)
      createBonds(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
      if (oldVersion < 2) createPosts(db)
      if (oldVersion < 3) createFriends(db)
      if (oldVersion < 4) createZones(db)
      if (oldVersion < 5) createBonds(db)
    }

    private fun createPosts(db: SQLiteDatabase) =
        db.execSQL(
            "CREATE TABLE posts (id INTEGER PRIMARY KEY AUTOINCREMENT, segment TEXT NOT NULL REFERENCES segments(id), data BLOB NOT NULL)",
        )

    private fun createFriends(db: SQLiteDatabase) =
        db.execSQL("CREATE TABLE friends (id TEXT PRIMARY KEY, data BLOB NOT NULL)")

    private fun createZones(db: SQLiteDatabase) =
        db.execSQL("CREATE TABLE zones (id TEXT PRIMARY KEY, data BLOB NOT NULL)")

    private fun createBonds(db: SQLiteDatabase) {
      db.execSQL("CREATE TABLE bonds (id TEXT PRIMARY KEY, data BLOB NOT NULL)")
      db.execSQL("CREATE TABLE requests (id TEXT PRIMARY KEY, data BLOB NOT NULL)")
    }

    companion object {
      const val NAME = "history.db"
    }
  }

  private companion object {
    const val MASTER = "master_key"
    const val IDENTITY = "sharing_identity"
    const val TOKEN = "code_token"
    const val RESTORE_ROWS = 1_000
    const val SEGMENT_MILLIS = 24 * 60 * 60 * 1000L
  }
}
