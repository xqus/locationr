package com.xqus.locationr.live

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The vectors are those in the relay's PROTOCOL.md. */
class ProtocolTest {
  private val alice =
      identity(
          "e72877d4dbbabf0a8842d90fd599644428d3d8dce5430688e5849f215b7ceaf2",
          "BL6hrdDrJEVBVPoVcZwkHZNxzQg0kx3AG7TLI_lQNDijXQoJ0uQ3u54wawHkiXR9APOHiTh67nbUArl02lWqz9o",
      )
  private val bob =
      identity(
          "4c5517f0f5d99be71844bfbde671161f2e2c36c108f90372f82cefe0777f5abd",
          "BKOKWfEMht3T5kdyZdS3cD_yTKk0nL-jRVOYGWFAGJAXRcy8El6OUmG_ifsE2vcCPapGfr9uw8XRkXTK9bYdjhk",
      )
  private val plain =
      "0100000c000001a2ae5c1500000001a2ae5c1cd0000001a2ae930380404e32786c22680a40154db8bac710cb" + "0".repeat(40)
  private val message =
      "000102030405060708090a0b271b6f6bc5359f2825ec3149d66b3970716bb8f75969400e6d3e1844c9a685b900a44653" +
          "fbbf40dc3cb7ce9a4db2f8788fa12ca00fb2dff732a679338ac8cce99e350c21d0d86e4b0a8d16d216e83358"

  @Test
  fun `names have nothing that can't be seen`() =
      assertEquals("Kari Nord", cleanName(" \u202eKari\u200b Nord\u2060\n"))

  @Test
  fun `both phones arrive at the keys of the test vector`() {
    val sending = Protocol.channels(alice, bob.publicKey).toFriend
    val receiving = Protocol.channels(bob, alice.publicKey).fromFriend
    for (channel in listOf(sending, receiving)) {
      assertArrayEquals(hex("5b3fa409c1b06f8040bee53c7c6bcd6bf481c987d59814537a007effd7febba0"), channel.key)
      assertEquals("W9g5VYe8wtgqHrgsgVDk8vjmw_ON1wep3-cgyqRVEys", channel.mailbox.toBase64Url())
    }
  }

  @Test
  fun `the message is that of the test vector`() {
    val position = LivePosition.decode(hex(plain))!!
    assertArrayEquals(hex(plain), position.encode())
    val sealed = Protocol.channels(alice, bob.publicKey).toFriend.seal(position, hex("000102030405060708090a0b"))
    assertArrayEquals(hex(message), sealed)
    assertEquals(position, Protocol.channels(bob, alice.publicKey).fromFriend.open(sealed))
  }

  @Test
  fun `the details are those of the test vector`() {
    val bytes = hex(
        "0100000c000001a2ae5c1500000001a2ae5c1cd0000001a2ae930380404e3278" +
            "6c22680a40154db8bac710cb4002003100d5066a020000000000000000000000",
    )
    val position = LivePosition.decode(bytes)!!
    assertEquals(
        PhoneDetails(63, PhoneDetails.Power.Charging, 4.8, 212, 642, PhoneDetails.Network.Mobile),
        position.details,
    )
    assertArrayEquals(bytes, position.encode())
  }

  @Test
  fun `an older version has no details, and strange ones are left out`() {
    val old = hex(plain)
    assertEquals(PhoneDetails(), LivePosition.decode(old)!!.details)
    val strange = old.clone().also { it.fill(-1, 44, 64) }
    val details = LivePosition.decode(strange)!!.details
    assertNull(details.batteryPercent)
    assertNull(details.power)
    assertNull(details.course)
    assertNull(details.network)
  }

  @Test
  fun `a slow phone sends no course`() {
    val slow = LivePosition.decode(hex(plain))!!.copy(details = PhoneDetails(speedKmh = 3.5, course = 90))
    val read = LivePosition.decode(slow.encode())!!.details
    assertEquals(3.5, read.speedKmh!!, 0.0)
    assertNull(read.course)
  }

  @Test
  fun `a changed, foreign or cut message is refused`() {
    val channels = Protocol.channels(bob, alice.publicKey)
    val changed = hex(message).also { it[40] = (it[40] + 1).toByte() }
    assertNull(channels.fromFriend.open(changed))
    assertNull(channels.toFriend.open(hex(message)))
    assertNull(channels.fromFriend.open(hex(message).copyOf(91)))
    val stranger = Protocol.newIdentity()
    assertNull(Protocol.channels(stranger, alice.publicKey).fromFriend.open(hex(message)))
  }

  @Test
  fun `a new identity survives storage and can be shared with`() {
    repeat(20) {
      val me = Identity.decode(Protocol.newIdentity().encode())
      assertTrue(Protocol.isPublicKey(me.publicKey))
      assertArrayEquals(
          Protocol.channels(me, bob.publicKey).toFriend.key,
          Protocol.channels(bob, me.publicKey).fromFriend.key,
      )
    }
  }

  @Test
  fun `an invite survives the QR code`() {
    val read = Invite.parse(Invite(alice.publicKey, ByteArray(16) { 7 }, "https://relay.example.com/a", "Åse & Bø +1").toString())
    assertNotNull(read)
    assertArrayEquals(alice.publicKey, read!!.publicKey)
    assertEquals("https://relay.example.com/a", read.relay)
    assertEquals("Åse & Bø +1", read.name)
    assertArrayEquals(ByteArray(16) { 7 }, read.token)
  }

  @Test
  fun `the code of an older app is told apart`() {
    val old = "locationr://friend?v=1&k=${alice.publicKey.toBase64Url()}&r=https%3A%2F%2Frelay.example.com&n=Eve"
    assertTrue(Invite.isOld(old))
    assertNull(Invite.parse(old))
    assertFalse(Invite.isOld(Invite(alice.publicKey, ByteArray(16), "https://relay.example.com", "v=1").toString()))
  }

  @Test
  fun `fingerprint codes`() {
    val digits = "35873".repeat(12)
    assertEquals(VerifyCode.Result.Same, VerifyCode.compare(VerifyCode.of(digits), digits))
    assertEquals(VerifyCode.Result.Different, VerifyCode.compare(VerifyCode.of(digits), "35874".repeat(12)))
    assertNull(VerifyCode.compare(digits, digits))
    assertNull(VerifyCode.compare(VerifyCode.of("1"), digits))
  }

  @Test
  fun `a bad invite is refused`() {
    fun invite(key: ByteArray = alice.publicKey, token: ByteArray = ByteArray(16), relay: String = "https://relay.example.com") =
        Invite.parse(Invite(key, token, relay, "Eve").toString())
    assertNotNull(invite())
    assertNull(invite(relay = "http://relay.example.com"))
    assertNull(invite(relay = "https://"))
    assertNull(invite(relay = "https://relay.example.com/" + "a".repeat(80)))
    assertNull(invite(token = ByteArray(15)))
    assertNull(invite(key = alice.publicKey.copyOf().also { it[64] = (it[64] + 1).toByte() }))
    assertNull(invite(key = alice.publicKey.copyOf(64)))
    assertNull(Invite.parse("ÆIN"))
    assertNull(Invite.parse("locationr://friend?v=1&k=%%%"))
    assertFalse(Protocol.isPublicKey(ByteArray(65).also { it[0] = 4 }))
  }
}

internal fun identity(privateHex: String, publicBase64: String): Identity {
  val curve =
      AlgorithmParameters.getInstance("EC")
          .apply { init(ECGenParameterSpec("secp256r1")) }
          .getParameterSpec(ECParameterSpec::class.java)
  val key = KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(privateHex, 16), curve))
  return Identity(Base64.getUrlDecoder().decode(publicBase64), key.encoded)
}

internal fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
