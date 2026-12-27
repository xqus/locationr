package com.xqus.locationr

import com.xqus.locationr.lists.toRestore
import com.xqus.locationr.vault.Backup
import com.xqus.locationr.vault.BackupContents
import com.xqus.locationr.vault.BackupException
import com.xqus.locationr.vault.BackupException.Reason
import com.xqus.locationr.vault.Post
import com.xqus.locationr.vault.SavedList
import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Zone
import java.io.ByteArrayOutputStream
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
  // More than two chunks.
  private val points =
      List(5_000) { TrackPoint(1_798_000_000_000 + it * 10_000L, 60.39 + it * 1e-5, 5.32, 7.5f, Float.NaN, it == 0) }
  private val contents =
      BackupContents(
          points,
          listOf(Post("ÆIN", 14, 1_798_000_000_000, 60.39, 5.32), Post("ABC", null, 1, Double.NaN, Double.NaN)),
          listOf(Zone("Hytta på fjellet", 60.5, 6.1, 250, true)),
          // The first is longer than a chunk.
          listOf(SavedList("no/bryggerier", false, "Ægir\n".repeat(20_000)), SavedList("no/peaks", false, null)),
      )

  // Few rounds, to be fast.
  private fun file(contents: BackupContents = this.contents, password: String = PASSWORD) =
      ByteArrayOutputStream().also { Backup.write(contents, password, it, rounds = 10) }.toByteArray()

  private fun reason(file: ByteArray, password: String = PASSWORD) =
      assertThrows(BackupException::class.java) { Backup.read(file.inputStream(), password) }.reason

  @Test
  fun `everything comes back`() {
    assertEquals(contents, Backup.read(file().inputStream(), PASSWORD))
    val nothing = BackupContents(emptyList(), emptyList(), emptyList())
    assertEquals(nothing, Backup.read(file(nothing).inputStream(), PASSWORD))
  }

  @Test
  fun `a backup from version 0_14_0 can be read`() {
    val old =
        BackupContents(
            points.take(1),
            contents.posts.take(1),
            listOf(Zone("Hytta", 60.5, 6.1, 250, true, "cabin")),
        )
    assertEquals(old, Backup.read(Base64.getDecoder().decode(VERSION_1).inputStream(), PASSWORD))
  }

  @Test
  fun `restored lists change nothing that was chosen here`() {
    val added = SavedList("no/bryggerier", true, "text")
    val off = SavedList("no/peaks", false, null)
    val unknown = SavedList("no/gone", false, null)
    val unsafe = SavedList("../secret", true, "text")
    val saved = listOf(added, added, off, unknown, unsafe)
    val shipped = setOf("no/peaks", "no/landmarks")
    assertEquals(listOf(added, off), toRestore(saved, shipped, emptySet(), hasChosen = false))
    assertEquals(listOf(added), toRestore(saved, shipped, emptySet(), hasChosen = true))
    assertEquals(emptyList<SavedList>(), toRestore(saved, shipped, setOf("no/bryggerier"), hasChosen = true))
    // It comes with the app now, and is on already.
    assertEquals(listOf(off), toRestore(saved, shipped + added.id, emptySet(), hasChosen = false))
  }

  @Test
  fun `the usual number of rounds can be read`() {
    val small = contents.copy(points = points.take(3))
    val file = ByteArrayOutputStream().also { Backup.write(small, PASSWORD, it) }.toByteArray()
    assertEquals(small, Backup.read(file.inputStream(), PASSWORD))
  }

  @Test
  fun `another password is refused`() {
    assertEquals(Reason.WrongPassword, reason(file(), "something else"))
  }

  @Test
  fun `a letter may be written in two ways`() {
    val file = file(password = "bl\u00e5b\u00e6r og fl\u00f8te")
    assertEquals(contents, Backup.read(file.inputStream(), "bla\u030ab\u00e6r og fl\u00f8te"))
  }

  @Test
  fun `what is not a whole backup is refused`() {
    val file = file()
    assertEquals(Reason.NotABackup, reason(ByteArray(0)))
    assertEquals(Reason.NotABackup, reason("<?xml version=\"1.0\"?><gpx></gpx>".toByteArray()))
    assertEquals(Reason.TooNew, reason(file.copyOf().also { it[16] = 3 }))
    for (size in listOf(37, 50, 70_000, file.size - 1)) assertEquals(Reason.Damaged, reason(file.copyOf(size)))
    val changed = file.copyOf().also { it[file.size - 5] = (it[file.size - 5] + 1).toByte() }
    assertEquals(Reason.Damaged, reason(changed))
  }

  @Test
  fun `chunks can't be left out or moved`() {
    val file = file()
    // Each full chunk: whether it is the last, the length, the nonce, the text and the tag.
    val chunk = 1 + 4 + 12 + 64 * 1024 + 16
    val start = 16 + 1 + 16 + 4
    val second = start + chunk
    val withoutSecond = file.copyOf(second) + file.copyOfRange(second + chunk, file.size)
    assertEquals(Reason.Damaged, reason(withoutSecond))
    // The first two alone, with the second said to be the last.
    val cut = file.copyOf(second + chunk).also { it[second] = 1 }
    assertEquals(Reason.Damaged, reason(cut))
  }

  @Test
  fun `nothing can be read without the password`() {
    val text = String(file(), Charsets.ISO_8859_1)
    assertFalse(text.contains("Hytta"))
    assertFalse(text.contains("ABC"))
  }

  @Test
  fun `only what is missing is added`() {
    val zone = contents.zones.single()
    val present =
        BackupContents(points.take(4_000), contents.posts.take(1), listOf(zone.copy(name = "Cabin", isPrivate = false)))
    val missing = contents.missingIn(present)
    assertEquals(points.drop(4_000), missing.points)
    assertEquals(contents.posts.drop(1), missing.posts)
    assertTrue(missing.zones.isEmpty())
    val twice = BackupContents(points + points, contents.posts, contents.zones + contents.zones)
    val nothing = BackupContents(emptyList(), emptyList(), emptyList())
    assertEquals(points, twice.missingIn(nothing).points)
    assertEquals(contents.zones, twice.missingIn(nothing).zones)
    assertEquals(nothing, contents.missingIn(contents))
  }

  private companion object {
    const val PASSWORD = "correct horse"

    /** Made by the app as it was in 0.14.0. */
    const val VERSION_1 =
        "TE9DQVRJT05SLUJBQ0tVUAHKFA1v8UcIqq28th2CsRFyAAAACgEAAACQNwAMKCZnikhTr0hkNNsXHsxQRwakkjodfd" +
            "7JlfIvkU1AobER0n/Q0CusG+xsF+qYLjX+NIM5g0n4tDIAvA46FZ8Eh5B2g0s0Ph/V9/QI5WHdWTpTT1Ti0FJYHvLy" +
            "FZuY/jv8GFguxOXjQZ8fIZStIo/hf+AB3iKmecoCpfUuN+sUpiWwshCr29wv2mRnrsZi"
  }
}
