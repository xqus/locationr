package com.xqus.locationr

import com.xqus.locationr.vault.Envelope
import com.xqus.locationr.vault.TrackPoint
import java.security.KeyPairGenerator
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class EnvelopeTest {
  private val point = TrackPoint(1_798_000_000_000, 60.39299, 5.32415, 7.5f, Float.NaN, true)

  @Test
  fun `point survives sealing`() {
    val key = Envelope.newKey()
    val blob = Envelope.seal(key, point.encode(), "segment")
    assertEquals(point, TrackPoint.decode(Envelope.open(key, blob, "segment")))
  }

  @Test
  fun `same point never looks the same twice`() {
    val key = Envelope.newKey()
    assertFalse(
        Envelope.seal(key, point.encode(), "s").contentEquals(Envelope.seal(key, point.encode(), "s")))
  }

  @Test
  fun `wrong key, wrong segment and tampering are refused`() {
    val key = Envelope.newKey()
    val blob = Envelope.seal(key, point.encode(), "a")
    assertThrows(AEADBadTagException::class.java) { Envelope.open(Envelope.newKey(), blob, "a") }
    assertThrows(AEADBadTagException::class.java) { Envelope.open(key, blob, "b") }
    blob[20] = (blob[20] + 1).toByte()
    assertThrows(AEADBadTagException::class.java) { Envelope.open(key, blob, "a") }
  }

  @Test
  fun `segment key opens only with the private key`() {
    val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    val key = Envelope.newKey()
    val wrapped = Envelope.wrapForOwner(pair.public, key)
    val opened =
        Cipher.getInstance(Envelope.RSA_TRANSFORMATION)
            .apply { init(Cipher.DECRYPT_MODE, pair.private, Envelope.oaep) }
            .doFinal(wrapped)
    assertArrayEquals(key.encoded, opened)
  }
}
