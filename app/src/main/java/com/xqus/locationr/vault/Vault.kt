package com.xqus.locationr.vault

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.xqus.locationr.live.Identity
import com.xqus.locationr.live.Protocol
import java.nio.ByteBuffer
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

  /** The key pair for live sharing, made when it is first needed. Only while unlocked. */
  @Synchronized
  fun identity(): Identity? {
    val master = masterKey ?: return null
    db.readableDatabase.meta(IDENTITY)?.let { return Identity.decode(Envelope.open(master, it, IDENTITY)) }
    val fresh = Protocol.newIdentity()
    db.writableDatabase.insertOrThrow(
        "meta",
        null,
        ContentValues().apply {
          put("name", IDENTITY)
          put("value", Envelope.seal(master, fresh.encode(), IDENTITY))
        },
    )
    return fresh
  }

  @Synchronized
  fun friends(): List<Friend> {
    val master = masterKey ?: return emptyList()
    return db.readableDatabase
        .rawQuery("SELECT id, data FROM friends", null)
        .use { cursor ->
          buildList {
            while (cursor.moveToNext()) {
              add(Friend.decode(Envelope.open(master, cursor.getBlob(1), "friend " + cursor.getString(0))))
            }
          }
        }
        .sortedBy { it.name.lowercase() }
  }

  /** Adds a friend, or replaces one with the same key. */
  @Synchronized
  fun saveFriend(friend: Friend) {
    val master = checkNotNull(masterKey) { "The vault is locked" }
    db.writableDatabase.replaceOrThrow(
        "friends",
        null,
        ContentValues().apply {
          put("id", friend.id)
          put("data", Envelope.seal(master, friend.encode(), "friend " + friend.id))
        },
    )
  }

  @Synchronized
  fun removeFriend(friend: Friend) {
    db.writableDatabase.delete("friends", "id = ?", arrayOf(friend.id))
  }

  /** The last row of the old app's [table] that [receive] has stored. */
  @Synchronized
  fun receivedThrough(table: String): Long =
      db.readableDatabase.meta("moved_$table")?.let { ByteBuffer.wrap(it).long } ?: 0

  /**
   * Adds encoded positions or posts from the old app, all of them or none. Works while locked.
   *
   * @param through the row of the last one in the old app
   */
  @Synchronized
  fun receive(table: String, rows: List<ByteArray>, through: Long) {
    require(table == "points" || table == "posts")
    // Refuse what could not be read back later.
    rows.forEach { if (table == "points") TrackPoint.decode(it) else Post.decode(it) }
    // Before the transaction, so that undoing it can't take the key of the recorder's segment along.
    val segment = checkNotNull(segmentForWriting()) { "The vault was never unlocked" }
    val database = db.writableDatabase
    database.beginTransaction()
    try {
      for (row in rows) {
        database.insertOrThrow(
            table,
            null,
            ContentValues().apply {
              put("segment", segment.id)
              put("data", Envelope.seal(segment.key, row, segment.id))
            },
        )
      }
      database.replaceOrThrow(
          "meta",
          null,
          ContentValues().apply {
            put("name", "moved_$table")
            put("value", ByteBuffer.allocate(Long.SIZE_BYTES).putLong(through).array())
          },
      )
      database.setTransactionSuccessful()
    } finally {
      database.endTransaction()
    }
    _changes.value++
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

  private class Db(context: Context) : SQLiteOpenHelper(context, NAME, null, 3) {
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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
      if (oldVersion < 2) createPosts(db)
      if (oldVersion < 3) createFriends(db)
    }

    private fun createPosts(db: SQLiteDatabase) =
        db.execSQL(
            "CREATE TABLE posts (id INTEGER PRIMARY KEY AUTOINCREMENT, segment TEXT NOT NULL REFERENCES segments(id), data BLOB NOT NULL)",
        )

    private fun createFriends(db: SQLiteDatabase) =
        db.execSQL("CREATE TABLE friends (id TEXT PRIMARY KEY, data BLOB NOT NULL)")

    companion object {
      const val NAME = "history.db"
    }
  }

  private companion object {
    const val MASTER = "master_key"
    const val IDENTITY = "sharing_identity"
    const val SEGMENT_MILLIS = 24 * 60 * 60 * 1000L
  }
}
