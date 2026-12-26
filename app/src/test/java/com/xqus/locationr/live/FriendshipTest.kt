package com.xqus.locationr.live

import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The vectors are those in the relay's PROTOCOL.md. */
class FriendshipTest {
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
  private val id = hex("a1a2a3a4a5a6a7a8")
  private val token = Base64.getUrlDecoder().decode("AAECAwQFBgcICQoLDA0ODw")
  private val asking =
      identity(
          "2709e9e788806c9bc5412b977c685401e2a71d654743b55c507acd1c2de6c937",
          "BMeclX9sJnbPQ8uMByYM8dUkJBJnjHVUHlyrBbEsfWzourH0Oh_LkKR9XajEEY2zCdfMSlkwkK_G3R9s_e-t99E",
      )
  private val approving =
      identity(
          "740ff17b0710c4076723efbdebc24df72fbbccc6d1c031c2f1a83e7da000ae62",
          "BAgYOYZQhS00WNw2T3E4tm2IQGrcJYFTrdmNceS5gg83Mar5brZY9GScWWtJsVM5sCAyAkyRe6230EB5ouqeuS4",
      )
  private val nextRatchet =
      identity(
          "58faa7c6786b2355b54b1cc14baf5f60e08fe2a40d57b65346002e16719c3b1e",
          "BK7hu7HxdWNj9CvhR-hLl9w0d_bCCuf6eEYWrcZpMVo6RxtMucrl0lWfChc4UzN44VnUIm-2etcpXeWK4B7hRTU",
      )
  private val request =
      Friendship.Request(alice.publicKey, id, 1_798_300_800_000, asking.publicKey, "https://relay.example.com", "Åse")

  @Test
  fun `the request is that of the test vector`() {
    assertEquals("wkwbDuHI7nracUswNXHXwLXuFQHywvgmfiZ51lduZSk", Friendship.requestMailbox(token, bob.publicKey).toBase64Url())
    val plain =
        hex(
          "02a1a2a3a4a5a6a7a8000001a2ae5c150003c79c957f6c2676cf43cb8c07260cf1d5242412678c75541e5cab05b12c7d" +
          "6ce8190468747470733a2f2f72656c61792e6578616d706c652e636f6dc3857365000000000000000000000000000000" +
          "000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000" +
          "0000000000000000000000000000000000000000000000"
        )
    val read = Friendship.Request.decode(alice.publicKey, plain)!!
    assertArrayEquals(plain, read.encode())
    val sealed =
        hex(
          "0c0d0e0f1011121314151617a44c67a9b1f18e8ed24e3ba31ed7143fad6f28a5acf9d7beadbcde6eabe125e4ebcb51e8" +
          "d8fa6e40d03da089153c061f2459d0bc33ccb933808f249530432b1032cb9e3793513529f719fca020dd0dd18ca511b3" +
          "53610dddfb96d0a8e7d9976875dc5275ac7d61b35b20dcf9bbc76eaff3ed4fb25eeab22c36750d4dacfd615076e7ce59" +
          "d405efad4aa67937129e0d66e7cdb5eed45b8a82f5dad781464a8b68c5c11b6af0e68e6b65ca1f6d23ffebf6a04446c1" +
          "5013b1ff24af09559abafc91fb7b66bf233a4f937d9a2c9555bb7454f1c74e6bd7c75a6f7b7124e0f1fc89d13a1e47dc" +
          "68929bec7b5d7fddd47e077a4e9a8b81"
        )
    assertArrayEquals(sealed, Friendship.sealRequest(alice, bob.publicKey, token, read, nonce(0), nonce(12)))
    val opened = Friendship.openRequest(bob, token, sealed)!!
    assertArrayEquals(alice.publicKey, opened.publicKey)
    assertArrayEquals(asking.publicKey, opened.askingKey)
    assertArrayEquals(id, opened.id)
    assertEquals("https://relay.example.com", opened.relay)
    assertEquals(read.name, opened.name)
  }

  @Test
  fun `both arrive at the messages of the test vector`() {
    val a = Friendship.ask(alice, bob.publicKey, asking, id)
    val b = Friendship.approve(bob, request, approving)
    assertArrayEquals(hex("a8da464d912a49581059f9a534ea2be0fd8698ce834ced5c0411bf138fb3e78e"), b.toFriend.headerKey)
    assertEquals("uPTM_ctZX7rua_-bqiCUctrfG0m7M99VK6bu5-C7UXY", a.fromFriend.mailbox.toBase64Url())
    assertArrayEquals(hex("b2bc705f87bc0847b31493f8aa9004df68c14c1f69d53cd687f34c63f9102d66"), a.fromFriend.endProof)
    assertArrayEquals(hex("809d2b960bc985077148b4ef29119789cf49dbc825159da41665840eccfc20b9"), a.toFriend.headerKey)
    assertEquals("blVEVL_5bVplP9ADsSo8Cs69lFLvvFg71IOz9W4nJ5o", b.fromFriend.mailbox.toBase64Url())
    assertArrayEquals(hex("436012e841864e7a10d06588c07256df7bff94e49a9c1fff4a356531c304cfff"), b.fromFriend.endProof)
    val (root, chain) = Friendship.begin(alice, bob.publicKey, asking, id, approving.publicKey)
    assertArrayEquals(hex("06f1a1982a5ac99eda0bf7e2eeb78817beb48acbf894d9f220a47348b520ea75"), root)
    assertArrayEquals(hex("b30cb4715f8faadbf7c3082ec847dd6e6e3cb91d8451b64ab12a28fe45400391"), chain)

    val accept = hex("020000000000000000000000000001a2ae5c1500000001a2b3827100000000000000000000000000000000000000000000000000000000000000000000000000")
    assertArrayEquals(accept, Content.decode(accept)!!.encode())
    val first = b.sending!!.seal(accept, nonce(0))
    assertArrayEquals(
        hex(
          "000102030405060708090a0b5e62e5c83be3973fadc90dd406726c94f326917bd8d211072eb5c85bc1a2f5e86accc44c" +
          "5b04f197d521f35e9d213271cb763ca9c7e5916aa46b80fdb4e35f02465d84bc1cf11e2ad6f6d88c0bbdfe54dc245856" +
          "6e3e532bd81f403cbe69992ee8f7509549bd59d5313467a10ee68262231cf3f6c22d70762f4fff79ab0a5fcb7113439a" +
          "af"
        ),
        first.message,
    )
    val read = a.reading.open(first.message, ::beginAlice) { nextRatchet } as Reading.Message
    assertArrayEquals(accept, read.body)

    val position =
        hex("0100000c000001a2ae5c1500000001a2ae5c1cd0000001a2ae930380404e32786c22680a40154db8bac710cb0000000000000000000000000000000000000000")
    val second = read.sending!!.seal(ByteArray(64), nonce(1)).next.seal(position, nonce(12))
    assertArrayEquals(
        hex(
          "0c0d0e0f10111213141516175c36c87a4107c3dcf760a06f4a3d27392ff50ab5af4cd34224780d4734ad6f1c0f1cd989" +
          "c454350e02f61df58d0991dc7a78c90a4b039f51aa1d78c0b26c6407a57d0b1dffbf6811ebf35b6f80079fa1f790d72b" +
          "47811380e2559041ac543fb8f15c7d686724842b50b37b96b456414c533ad0e7ff249a67eba5a94609d99c8261163f40" +
          "41"
        ),
        second.message,
    )
    val atBob = b.reading.open(second.message, ::never) as Reading.Message
    assertEquals(Content.At(LivePosition.decode(position)!!), Content.decode(atBob.body))
  }

  @Test
  fun `the fingerprint and the token for an upgrade are those of the test vector`() {
    val digits = "35873 78483 37920 31040 35066 66158 88304 30443 75674 15812 92514 59917".replace(" ", "")
    assertEquals(digits, Friendship.fingerprint(alice.publicKey, bob.publicKey))
    assertEquals(digits, Friendship.fingerprint(bob.publicKey, alice.publicKey))
    assertEquals("Ds-EwLDYNo_0InbiUS1kew", Friendship.upgradeToken(alice, bob.publicKey).toBase64Url())
    assertArrayEquals(Friendship.upgradeToken(alice, bob.publicKey), Friendship.upgradeToken(bob, alice.publicKey))
  }

  @Test
  fun `a request that is not right is refused`() {
    val sealed = Friendship.sealRequest(alice, bob.publicKey, token, request)
    assertEquals(256, sealed.size)
    assertNotNull(Friendship.openRequest(bob, token, sealed))
    for (i in sealed.indices) {
      assertNull(Friendship.openRequest(bob, token, sealed.clone().also { it[i] = (it[i] + 1).toByte() }))
    }
    assertNull(Friendship.openRequest(bob, ByteArray(16), sealed))
    assertNull(Friendship.openRequest(alice, token, sealed))
    assertNull(Friendship.openRequest(bob, token, sealed.copyOf(255)))
    val insecure = Friendship.Request(alice.publicKey, id, 0, asking.publicKey, "http://relay.example.com", "A")
    assertNull(Friendship.openRequest(bob, token, Friendship.sealRequest(alice, bob.publicKey, token, insecure)))
    val own = Friendship.sealRequest(bob, bob.publicKey, token, request)
    assertNull(Friendship.openRequest(bob, token, own))
  }

  @Test
  fun `a long name is cut between two characters`() {
    val relay = "https://" + "r".repeat(92)
    val long = Friendship.Request(alice.publicKey, id, 0, asking.publicKey, relay, "ÅÅÅÅÅÅÅÅÅÅ")
    val read = Friendship.openRequest(bob, token, Friendship.sealRequest(alice, bob.publicKey, token, long))!!
    assertEquals(relay, read.relay)
    assertEquals("Å".repeat(7), read.name)
  }

  @Test
  fun `short keys are the same keys`() {
    repeat(50) {
      val key = Protocol.newIdentity().publicKey
      assertArrayEquals(key, Protocol.longKey(Protocol.shortKey(key)))
    }
    assertNull(Protocol.longKey(ByteArray(33)))
    assertNull(Protocol.longKey(byteArrayOf(2) + ByteArray(32) { -1 }))
    // About half of all numbers are not the x of any point.
    val known = (1..20).count { Protocol.longKey(byteArrayOf(2) + ByteArray(31) + it.toByte()) != null }
    assertTrue(known in 1..19)
  }

  /** One phone, which stores its state as bytes after each message, as the app does. */
  private class Phone(start: Friendship.Start, val begin: (ByteArray) -> Pair<ByteArray, ByteArray>) {
    var reading = start.reading.encode()
    var sending = start.sending?.encode()
    val toFriend = start.toFriend

    fun seal(body: ByteArray): ByteArray {
      val sealed = Sending.decode(sending!!).seal(body)
      sending = sealed.next.encode()
      return sealed.message
    }

    fun open(message: ByteArray): ByteArray? {
      val opened = Reading.decode(reading).open(message, begin) as Reading.Message? ?: return null
      reading = opened.next.encode()
      opened.sending?.let { sending = it.encode() }
      return opened.body
    }

    fun copy() = Phone(this)

    private constructor(from: Phone) : this(Friendship.Start(Reading.decode(from.reading), null, from.toFriend, from.toFriend), from.begin) {
      sending = from.sending
    }
  }

  private fun friends(): Pair<Phone, Phone> {
    val a = Protocol.newIdentity()
    val b = Protocol.newIdentity()
    val ask = Protocol.newIdentity()
    val id = Protocol.randomBytes(8)
    val request = Friendship.Request(a.publicKey, id, 0, ask.publicKey, "https://relay.example", "A")
    return Phone(Friendship.ask(a, b.publicKey, ask, id)) { Friendship.begin(a, b.publicKey, ask, id, it) } to
        Phone(Friendship.approve(b, request), ::never)
  }

  private class Sent(val message: ByteArray, val body: ByteArray)

  @Test
  fun `lost, late, repeated, changed and old messages`() {
    val random = Random(4)
    var read = 0
    repeat(12) {
      val (a, b) = friends()
      // One place each way, as on the relay: a new message replaces the one before it.
      val box = HashMap<Phone, Sent>()
      val replaced = ArrayList<Pair<Phone, ByteArray>>()
      repeat(200) {
        val (from, to) = if (random.nextBoolean()) a to b else b to a
        if (random.nextInt(10) < 6) {
          if (from.sending != null) {
            val body = random.nextBytes(64)
            box.put(to, Sent(from.seal(body), body))?.let { replaced += to to it.message }
          }
        } else {
          val sent = box[to] ?: return@repeat
          repeat(2) { assertArrayEquals(sent.body, to.open(sent.message)) }
          read++
          val before = to.reading
          val at = random.nextInt(145)
          val changed = sent.message.clone().also { it[at] = (it[at].toInt() xor 1).toByte() }
          assertNull(to.open(changed))
          replaced.filter { it.first === to }.shuffled(random).take(3).forEach { assertNull(to.open(it.second)) }
          assertArrayEquals(before, to.reading)
        }
      }
    }
    assertTrue("$read", read > 500)
  }

  @Test
  fun `a phone that was away for long can go on`() {
    val (a, b) = friends()
    a.open(b.seal(ByteArray(64)))
    repeat(20_000) { b.seal(ByteArray(64)) }
    assertNotNull(a.open(b.seal(ByteArray(64) { 7 })))
  }

  @Test
  fun `what a phone holds does not open earlier messages`() {
    val (a, b) = friends()
    val first = b.seal(ByteArray(64) { 1 })
    assertNotNull(a.open(first))
    assertNotNull(a.open(b.seal(ByteArray(64) { 2 })))
    assertNull(a.copy().open(first))
  }

  @Test
  fun `a stolen copy goes blind once both have sent`() {
    val (a, b) = friends()
    a.open(b.seal(ByteArray(64)))
    val thief = a.copy()
    b.open(a.seal(ByteArray(64)))
    b.seal(ByteArray(64)).let { assertNotNull(thief.open(it)); assertNotNull(a.open(it)) }
    b.open(a.seal(ByteArray(64)))
    b.seal(ByteArray(64)).let { assertNull(thief.open(it)); assertNotNull(a.open(it)) }
  }

  @Test
  fun `the newest key can be forgotten`() {
    val (a, b) = friends()
    val message = b.seal(ByteArray(64))
    a.open(message)
    a.reading = Reading.decode(a.reading).forgetNewest().encode()
    assertNull(a.open(message))
    assertNotNull(a.open(b.seal(ByteArray(64))))
  }

  @Test
  fun `the end is known by its proof alone`() {
    val a = Friendship.ask(alice, bob.publicKey, asking, id)
    val b = Friendship.approve(bob, request, approving)
    val end = Friendship.end(b.toFriend.endProof)
    assertEquals(145, end.size)
    assertTrue(Reading.isEnd(end, a.fromFriend.endProof))
    assertEquals(Reading.End, a.reading.open(end, ::beginAlice))
    assertFalse(Reading.isEnd(end, a.toFriend.endProof))
    assertNull(b.reading.open(end, ::never))
  }

  @Test
  fun `another friend's message is refused`() {
    val (a, _) = friends()
    val (_, d) = friends()
    assertNull(a.open(d.seal(ByteArray(64))))
  }

  private fun beginAlice(theirs: ByteArray) = Friendship.begin(alice, bob.publicKey, asking, id, theirs)

  private fun never(theirs: ByteArray): Pair<ByteArray, ByteArray> = error("Began twice with ${theirs.size} bytes")

  private fun nonce(from: Int) = ByteArray(12) { (from + it).toByte() }
}
