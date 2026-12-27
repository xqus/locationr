package com.xqus.locationr.vault

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.BufferUnderflowException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** A place list that the user added, or one that came with the app and was turned off. */
data class SavedList(
    val id: String,
    val isOn: Boolean,
    /** The whole list, so that restoring it asks nobody for it. Null for one that came with the app. */
    val text: String?,
) {
  fun encode(): ByteArray {
    val bytes = ByteArrayOutputStream()
    val output = DataOutputStream(bytes)
    output.writeUTF(id)
    output.writeBoolean(isOn)
    output.writeBoolean(text != null)
    if (text != null) output.write(text.toByteArray())
    return bytes.toByteArray()
  }

  companion object {
    fun decode(bytes: ByteArray): SavedList {
      val input = DataInputStream(bytes.inputStream())
      return SavedList(input.readUTF(), input.readBoolean(), if (input.readBoolean()) String(input.readBytes()) else null)
    }
  }
}

/** What a backup holds. Friends are not in it: their keys may be used by one phone only. */
data class BackupContents(
    val points: List<TrackPoint>,
    val posts: List<Post>,
    val zones: List<Zone>,
    val lists: List<SavedList> = emptyList(),
) {
  /**
   * The history that [present] lacks. A zone that was changed since the backup stays as it is now.
   * The place lists are not part of the history, and PlaceLists restores them.
   */
  fun missingIn(present: BackupContents) =
      BackupContents(
          (points.toSet() - present.points.toSet()).sortedBy { it.timeMillis },
          (posts.toSet() - present.posts.toSet()).sortedBy { it.timeMillis },
          zones.distinctBy { it.id }.filter { zone -> present.zones.none { it.id == zone.id } },
      )
}

/** Why a file could not be read as a backup. */
class BackupException(val reason: Reason) : IOException(reason.name) {
  enum class Reason {
    NotABackup,
    /** Made by a newer version of the app. */
    TooNew,
    /** Or the very beginning of the file is damaged, which looks the same. */
    WrongPassword,
    Damaged,
  }
}

/**
 * The backup file: a header, then the contents in chunks that are each sealed with a key made from
 * the password.
 *
 * The header is [MAGIC], a version byte, the salt and the number of PBKDF2 rounds. Each chunk is its
 * length and what [Envelope.seal] made of it. Its number and whether it is the last are
 * authenticated, so chunks can't be moved, and a file that was cut short is noticed.
 *
 * Inside is a row of entries: a type byte, a length, and the same bytes that the vault seals.
 *
 * Version 2 added the place lists. Files of version 1 can still be read.
 */
object Backup {
  const val MIN_PASSWORD = 8
  private const val VERSION = 2
  private const val SALT_BYTES = 16
  private const val ROUNDS = 600_000
  private const val MOST_ROUNDS = 10_000_000
  private const val CHUNK_BYTES = 64 * 1024
  private const val MOST_SEALED_BYTES = CHUNK_BYTES + 64
  private const val MOST_ENTRY_BYTES = 4 * 1024 * 1024
  private const val POINT = 1
  private const val POST = 2
  private const val ZONE = 3
  private const val LIST = 4
  private const val END = 0
  private val MAGIC = "LOCATIONR-BACKUP".toByteArray()

  /** Slow on purpose. Does not close [output]. */
  fun write(contents: BackupContents, password: String, output: OutputStream) = write(contents, password, output, ROUNDS)

  internal fun write(contents: BackupContents, password: String, output: OutputStream, rounds: Int) {
    val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
    val header = DataOutputStream(output)
    header.write(MAGIC)
    header.writeByte(VERSION)
    header.write(salt)
    header.writeInt(rounds)
    val sealing = SealingStream(header, key(password, salt, rounds))
    val body = DataOutputStream(sealing)
    fun entry(type: Int, bytes: ByteArray) {
      body.writeByte(type)
      body.writeInt(bytes.size)
      body.write(bytes)
    }
    for (point in contents.points) entry(POINT, point.encode())
    for (post in contents.posts) entry(POST, post.encode())
    for (zone in contents.zones) {
      val id = zone.id.toByteArray()
      entry(ZONE, byteArrayOf(id.size.toByte()) + id + zone.encode())
    }
    for (list in contents.lists) entry(LIST, list.encode())
    body.writeByte(END)
    sealing.finish()
    output.flush()
  }

  /**
   * Slow on purpose. Gives everything or nothing.
   *
   * @throws BackupException if it is not a whole backup made with this password
   */
  fun read(input: InputStream, password: String): BackupContents {
    val source = DataInputStream(input.buffered())
    val salt = ByteArray(SALT_BYTES)
    val version: Int
    val rounds =
        try {
          val magic = ByteArray(MAGIC.size).also(source::readFully)
          if (!magic.contentEquals(MAGIC)) throw BackupException(BackupException.Reason.NotABackup)
          version = source.readUnsignedByte()
          if (version !in 1..VERSION) throw BackupException(BackupException.Reason.TooNew)
          source.readFully(salt)
          source.readInt()
        } catch (_: EOFException) {
          throw BackupException(BackupException.Reason.NotABackup)
        }
    // The number is not to be trusted yet, and a huge one would never end.
    if (rounds !in 1..MOST_ROUNDS) throw damaged()
    val body = DataInputStream(OpeningStream(source, key(password, salt, rounds), version))
    val points = ArrayList<TrackPoint>()
    val posts = ArrayList<Post>()
    val zones = ArrayList<Zone>()
    val lists = ArrayList<SavedList>()
    try {
      while (true) {
        val type = body.readUnsignedByte()
        if (type == END) break
        val size = body.readInt()
        if (size !in 0..MOST_ENTRY_BYTES) throw damaged()
        val bytes = ByteArray(size).also(body::readFully)
        when (type) {
          POINT -> points += TrackPoint.decode(bytes)
          POST -> posts += Post.decode(bytes)
          ZONE -> {
            val start = 1 + bytes[0].toInt()
            zones += Zone.decode(String(bytes, 1, start - 1), bytes.copyOfRange(start, size))
          }
          LIST -> lists += SavedList.decode(bytes)
          else -> throw damaged()
        }
      }
      if (body.read() != -1) throw damaged()
    } catch (_: EOFException) {
      throw damaged()
    } catch (_: IllegalArgumentException) {
      throw damaged()
    } catch (_: IndexOutOfBoundsException) {
      throw damaged()
    } catch (_: BufferUnderflowException) {
      throw damaged()
    }
    return BackupContents(points, posts, zones, lists)
  }

  private fun damaged() = BackupException(BackupException.Reason.Damaged)

  private fun key(password: String, salt: ByteArray, rounds: Int): SecretKey {
    // Keyboards differ in how they write a letter such as å.
    val spec = PBEKeySpec(Normalizer.normalize(password, Normalizer.Form.NFC).toCharArray(), salt, rounds, 256)
    try {
      return Envelope.aesKey(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded)
    } finally {
      spec.clearPassword()
    }
  }

  private fun context(version: Int, index: Int, isLast: Boolean) = "backup $version $index ${if (isLast) "last" else "more"}"

  private class SealingStream(private val output: DataOutputStream, private val key: SecretKey) : OutputStream() {
    private val chunk = ByteArrayOutputStream(CHUNK_BYTES)
    private var index = 0

    override fun write(byte: Int) {
      if (chunk.size() == CHUNK_BYTES) seal(isLast = false)
      chunk.write(byte)
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
      var done = 0
      while (done < length) {
        if (chunk.size() == CHUNK_BYTES) seal(isLast = false)
        val part = minOf(length - done, CHUNK_BYTES - chunk.size())
        chunk.write(bytes, offset + done, part)
        done += part
      }
    }

    fun finish() = seal(isLast = true)

    private fun seal(isLast: Boolean) {
      val sealed = Envelope.seal(key, chunk.toByteArray(), context(VERSION, index++, isLast))
      output.writeBoolean(isLast)
      output.writeInt(sealed.size)
      output.write(sealed)
      chunk.reset()
    }
  }

  private class OpeningStream(
      private val input: DataInputStream,
      private val key: SecretKey,
      private val version: Int,
  ) : InputStream() {
    private var chunk = ByteArray(0)
    private var position = 0
    private var index = 0
    private var wasLast = false

    override fun read(): Int = if (hasMore()) chunk[position++].toInt() and 0xff else -1

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
      if (length == 0) return 0
      if (!hasMore()) return -1
      val part = minOf(length, chunk.size - position)
      chunk.copyInto(bytes, offset, position, position + part)
      position += part
      return part
    }

    private fun hasMore(): Boolean {
      while (position == chunk.size) {
        if (wasLast) return false
        wasLast = input.readBoolean()
        val size = input.readInt()
        if (size !in 0..MOST_SEALED_BYTES) throw damaged()
        val sealed = ByteArray(size).also(input::readFully)
        chunk =
            try {
              Envelope.open(key, sealed, context(version, index, wasLast))
            } catch (_: GeneralSecurityException) {
              throw if (index == 0) BackupException(BackupException.Reason.WrongPassword) else damaged()
            }
        index++
        position = 0
      }
      return true
    }
  }
}
