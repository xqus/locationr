package com.xqus.locationr.live

import com.xqus.locationr.vault.Friend
import com.xqus.locationr.vault.Friend.Stage
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

/** Two phones and their relays, with a made-up clock. */
class CircleTest {
  private var now = 20_000 * DAY

  /** Keeps each message until it ends, as the real one does. */
  private inner class TestRelay {
    val boxes = HashMap<String, Pair<ByteArray, Long>>()
    var isUp = true
    var requests = 0

    fun get(mailbox: ByteArray): Outbox.Answer? {
      requests++
      return if (isUp) Outbox.Answer(boxes[mailbox.toBase64Url()]?.takeIf { it.second > now }?.first) else null
    }
  }

  private val relays = HashMap<String, TestRelay>()

  /** What the vault does, with all of it encoded and decoded again. */
  private class TestBook : FriendBook {
    private val me = Protocol.newIdentity()
    private val friends = LinkedHashMap<String, ByteArray>()
    private val bonds = HashMap<String, ByteArray>()
    private val requests = LinkedHashMap<String, ByteArray>()
    private var code: ByteArray? = null
    /** The app dies when this many more writes have been made. */
    var writesLeft = Int.MAX_VALUE

    override val isOpen = true

    fun write() {
      if (writesLeft-- <= 0) throw Died()
    }

    override fun identity() = me

    override fun friends() = friends.values.map(Friend::decode)

    override fun bond(friendId: String) = bonds[friendId]?.let(Bond::decode)

    override fun save(friend: Friend, bond: Bond?) {
      write()
      friends[friend.id] = friend.encode()
      if (bond == null) bonds -= friend.id else bonds[friend.id] = bond.encode()
    }

    override fun remove(friendId: String) {
      write()
      friends -= friendId
      bonds -= friendId
    }

    override fun requests() = requests.values.map(Incoming::decode)

    override fun save(incoming: Incoming) {
      write()
      requests[incoming.friendId] = incoming.encode()
    }

    override fun removeRequest(friendId: String) {
      write()
      requests -= friendId
    }

    override var token: CodeToken?
      get() = code?.let(CodeToken::decode)
      set(value) {
        write()
        code = value?.encode()
      }
  }

  private class Died : Exception()

  private inner class Phone(val name: String) {
    val relay = "https://${name.lowercase()}.example"
    val server = relays.getOrPut(relay) { TestRelay() }
    val book = TestBook()
    var isOnline = true
    var isDiskFull = false
    var disk = Outbox.State()
    var outbox = newOutbox()
    var circle = newCircle()
    val id
      get() = book.identity().publicKey.toBase64Url()

    private val post =
        object : Outbox.Post {
          override fun isOnline() = isOnline

          override fun isWatching() = true

          override fun details(measuredAt: Long) = PhoneDetails(
              batteryPercent = 82,
              speedKmh = 14.0,
              course = 45,
          )

          override fun put(relay: String, mailbox: ByteArray, message: ByteArray, seconds: Long, isPosition: Boolean) =
              relays.getValue(relay).run {
                requests++
                assertTrue(message.size <= 256 && seconds in 1..DAY / 1000)
                if (isUp) boxes[mailbox.toBase64Url()] = message to now + seconds * 1000
                isUp
              }

          override fun delete(relay: String, mailbox: ByteArray) =
              relays.getValue(relay).run {
                requests++
                if (isUp) boxes -= mailbox.toBase64Url()
                isUp
              }

          override fun get(relay: String, mailbox: ByteArray) = relays.getValue(relay).get(mailbox)
        }

    private fun newOutbox() = 
        Outbox(
            LatePost(),
            {
              book.write()
              if (isDiskFull) throw IOException()
              disk = it
            },
        ) {
          now
        }

    /** [post] is made after [outbox]. */
    private inner class LatePost : Outbox.Post {
      override fun isOnline() = post.isOnline()

      override fun isWatching() = post.isWatching()

      override fun details(measuredAt: Long) = PhoneDetails(
          batteryPercent = 82,
          speedKmh = 14.0,
          course = 45,
      )

      override fun put(relay: String, mailbox: ByteArray, message: ByteArray, seconds: Long, isPosition: Boolean) =
          post.put(relay, mailbox, message, seconds, isPosition)

      override fun delete(relay: String, mailbox: ByteArray) = post.delete(relay, mailbox)

      override fun get(relay: String, mailbox: ByteArray) = post.get(relay, mailbox)
    }

    private fun newCircle() = Circle(book, outbox) { now }

    /** As when Android starts the app again and the user unlocks it. */
    fun restart() {
      book.writesLeft = Int.MAX_VALUE
      outbox = newOutbox().also { it.restore(disk) }
      circle = newCircle()
      open()
    }

    fun open() {
      circle.open(relay, name)
      outbox.work()
    }

    /** Where a request to this phone is, if the code has not changed. */
    fun requestBox() =
        book.token?.let { Friendship.requestMailbox(it.token, book.identity().publicKey).toBase64Url() }

    fun invite() = Invite(book.identity().publicKey, circle.code(relay).token, relay, name)

    fun ask(other: Phone): Circle.Asked =
        circle.ask(checkNotNull(Invite.parse(other.invite().toString())), other.name, relay, name).also { outbox.work() }

    /** What the app does while the map is on the screen. */
    fun look(): LivePosition? {
      for (look in circle.looks(relay)) {
        relays.getValue(look.relay).get(look.mailbox)?.message?.let { circle.onRequest(look, it) }
      }
      var seen: LivePosition? = null
      for (source in circle.sources()) {
        val server = relays.getValue(source.friend.relay)
        val message = source.mailbox?.let { server.get(it) ?: return null }?.message
        if (message != null) seen = circle.onMessage(source.friend.id, message)
        else {
          circle.onNothing(source.friend.id)
          if (source.isOldAllowed) {
            val old = Protocol.channels(book.identity(), source.friend.publicKey).fromFriend
            seen = server.get(old.mailbox)?.message?.let(old::open)
          }
        }
      }
      book.requests().filter { it.isApproved && !circle.isNotYet(it) }.forEach { approve(it) }
      outbox.work()
      return seen
    }

    fun approve(incoming: Incoming = book.requests().single()): Circle.Approved {
      val start = circle.prepare(incoming)
      val answer = checkNotNull(relays.getValue(incoming.request.relay).get(start.fromFriend.mailbox))
      return circle.approve(incoming, start, answer.message, incoming.request.name, relay).also { outbox.work() }
    }

    fun decline() {
      circle.decline(book.requests().single(), relay)
      outbox.work()
    }

    fun remove(other: Phone) {
      circle.remove(other.id)
      outbox.work()
    }

    fun friend(other: Phone) = book.friends().firstOrNull { it.id == other.id }

    fun share(other: Phone, until: Long = Share.OPEN_ENDED, channel: Channel? = null) {
      outbox.start(Share(other.id, other.name, relay, channel, until))
      outbox.work()
    }

    fun shareOld(other: Phone) =
        share(other, channel = Protocol.channels(book.identity(), other.book.identity().publicKey).toFriend)

    fun stop(other: Phone) {
      outbox.stop { it.friendId == other.id }
      outbox.work()
    }

    /** Walks on, and the recorder finds it. */
    fun move(): Boolean {
      val fix = Fix(60.0 + (now % DAY) / 1e8, 5.0, 5f, now)
      return outbox.offer(fix, outbox.nextAt()).also { if (it) outbox.work() }
    }
  }

  private val ann = Phone("Ann")
  private val bob = Phone("Bob")
  private val both = listOf(ann, bob)
  /** The one who asks when friends from version 1 move. */
  private val lower = both.minBy { if (Friendship.isLower(ann.book.identity().publicKey, bob.book.identity().publicKey) == (it === ann)) 0 else 1 }
  private val higher = both.first { it !== lower }

  private fun befriend(a: Phone = ann, b: Phone = bob) {
    assertEquals(Circle.Asked.Sent, a.ask(b))
    b.look()
    assertEquals(Circle.Approved.Friends, b.approve())
    a.look()
    b.look()
    assertFriends(a, b)
  }

  private fun assertFriends(a: Phone = ann, b: Phone = bob) {
    assertEquals(Stage.Friend, a.friend(b)?.stage)
    assertEquals(Stage.Friend, b.friend(a)?.stage)
  }

  private fun assertShares(from: Phone, to: Phone) {
    now += 2 * MINUTE
    from.move()
    val seen = to.look()
    assertNotNull("${from.name} to ${to.name}", seen)
    assertEquals(now, seen?.sentAt)
  }

  private fun beOldFriends() {
    ann.book.save(Friend("Bob", bob.relay, bob.book.identity().publicKey, Stage.Old), null)
    bob.book.save(Friend("Ann", ann.relay, ann.book.identity().publicKey, Stage.Old), null)
  }

  @Test
  fun `asking and approving makes friends both ways, and shares nothing`() {
    assertEquals(Circle.Asked.Sent, ann.ask(bob))
    assertEquals(Stage.Asked, ann.friend(bob)?.stage)
    assertNull(bob.look())
    val request = bob.book.requests().single()
    assertEquals("Ann", request.request.name)
    assertNull(bob.friend(ann))
    bob.approve()
    ann.look()
    assertFriends()
    assertNull(bob.look())
    assertTrue(bob.outbox.line(ann.id)!!.isConfirmed)
    // Nothing goes on by itself after this.
    assertTrue(both.all { it.outbox.nextAt() == null && it.outbox.state.errands.isEmpty() })
    now += 2 * DAY
    val before = relays.values.sumOf { it.requests }
    both.forEach { it.open() }
    assertEquals(before, relays.values.sumOf { it.requests })
  }

  @Test
  fun `positions go both ways, also after restarts`() {
    befriend()
    ann.move()
    bob.move()
    ann.share(bob)
    bob.share(ann)
    repeat(20) {
      assertShares(ann, bob)
      if (it % 3 == 0) assertShares(bob, ann)
      if (it % 4 == 0) ann.restart()
      if (it % 7 == 0) bob.restart()
    }
  }

  @Test
  fun `the start of sharing is kept until its end is another`() {
    befriend()
    ann.move()
    val began = now
    ann.share(bob, now + 60 * MINUTE)
    assertEquals(began, bob.look()?.sharedSince)
    now += 20 * MINUTE
    ann.move()
    bob.restart()
    assertEquals(began, bob.look()?.sharedSince)
    ann.share(bob, now + 60 * MINUTE)
    assertEquals(now, bob.look()?.sharedSince)
  }

  @Test
  fun `a position alone is an answer`() {
    ann.ask(bob)
    bob.look()
    bob.approve()
    bob.move()
    bob.share(ann)
    assertNotNull(ann.look())
    assertFriends()
  }

  @Test
  fun `the same request is fetched once, and the code is new after it`() {
    val code = bob.invite().token
    ann.ask(bob)
    bob.look()
    assertTrue(bob.server.boxes.isEmpty())
    assertFalse(code.contentEquals(bob.invite().token))
    now += DAY
    val next = bob.invite().token
    now += DAY
    assertFalse(next.contentEquals(bob.invite().token))
  }

  @Test
  fun `a no is told once, and nothing is kept`() {
    ann.ask(bob)
    bob.look()
    bob.decline()
    assertTrue(bob.book.requests().isEmpty() && bob.book.friends().isEmpty() && bob.outbox.state.errands.isEmpty())
    ann.look()
    assertEquals(Stage.NotApproved, ann.friend(bob)?.stage)
    assertNull(ann.book.bond(bob.id))
    ann.remove(bob)
    assertNull(ann.friend(bob))
    // It can be tried again.
    befriend()
  }

  @Test
  fun `a request that was taken back can't be approved`() {
    ann.ask(bob)
    bob.look()
    ann.remove(bob)
    assertNull(ann.friend(bob))
    assertEquals(Circle.Approved.Cancelled, bob.approve())
    assertNull(bob.friend(ann))
  }

  @Test
  fun `a request taken back before it was fetched is gone`() {
    bob.server.isUp = false
    ann.ask(bob)
    bob.server.isUp = true
    ann.remove(bob)
    now += HOUR
    ann.outbox.work()
    bob.look()
    assertTrue(bob.book.requests().isEmpty())
  }

  @Test
  fun `both asking needs no approval`() {
    val annCode = ann.invite()
    ann.ask(bob)
    assertEquals(Circle.Asked.Sent, bob.circle.ask(annCode, "Ann", bob.relay, "Bob"))
    bob.outbox.work()
    repeat(3) { both.forEach { it.look() } }
    assertFriends()
    assertTrue(both.all { it.book.requests().isEmpty() })
    ann.move()
    ann.share(bob)
    assertShares(ann, bob)
  }

  @Test
  fun `scanning someone who has asked leads to their request`() {
    ann.ask(bob)
    bob.look()
    assertEquals(Circle.Asked.HasAsked, bob.ask(ann))
    assertEquals(Circle.Asked.Known, ann.ask(bob))
  }

  @Test
  fun `requests run out`() {
    ann.ask(bob)
    bob.look()
    now += 7 * DAY
    bob.open()
    assertTrue(bob.book.requests().isEmpty())
    ann.open()
    assertEquals(Stage.Asked, ann.friend(bob)?.stage)
    now += 23 * DAY
    ann.open()
    assertNull(ann.friend(bob))
  }

  @Test
  fun `an approval is repeated until the other opens the app`() {
    ann.ask(bob)
    bob.look()
    bob.approve()
    repeat(12) {
      now += DAY + HOUR
      bob.open()
    }
    now += HOUR
    ann.look()
    // Bob does not look while the answer is on the relay.
    repeat(5) {
      now += DAY + HOUR
      bob.open()
      now += HOUR
      ann.look()
    }
    bob.look()
    assertFriends()
    assertTrue(bob.outbox.line(ann.id)!!.isConfirmed)
    now += 30 * DAY
    both.forEach { it.open() }
    assertFriends()
  }

  @Test
  fun `someone who never answers is forgotten`() {
    ann.ask(bob)
    bob.look()
    bob.approve()
    repeat(31) {
      now += DAY
      bob.open()
    }
    assertEquals(Stage.Ended, bob.friend(ann)?.stage)
    assertNull(bob.outbox.line(ann.id))
  }

  @Test
  fun `removing ends it on both phones`() {
    befriend()
    ann.move()
    ann.share(bob)
    assertShares(ann, bob)
    ann.remove(bob)
    assertNull(ann.friend(bob))
    assertTrue(ann.outbox.shares.isEmpty() && ann.outbox.state.lines.isEmpty())
    now += HOUR
    assertNull(bob.look())
    assertEquals(Stage.Ended, bob.friend(ann)?.stage)
    assertNull(bob.book.bond(ann.id))
    // Ann finds Bob's answer the next day, and is done.
    now += DAY - MINUTE
    ann.open()
    assertTrue(ann.outbox.state.errands.isEmpty())
    assertTrue(bob.outbox.state.errands.isEmpty())
    befriend()
  }

  @Test
  fun `the end is told for up to 30 days`() {
    befriend()
    ann.remove(bob)
    repeat(20) {
      now += DAY + HOUR
      ann.open()
    }
    now += HOUR
    bob.look()
    assertEquals(Stage.Ended, bob.friend(ann)?.stage)
    ann.server.boxes.clear()
    now += DAY - MINUTE
    ann.open()
    assertTrue(ann.outbox.state.errands.isEmpty())
  }

  @Test
  fun `the end is given up after 30 days`() {
    befriend()
    ann.remove(bob)
    now += 30 * DAY
    ann.open()
    assertTrue(ann.outbox.state.errands.isEmpty())
  }

  @Test
  fun `a phone that shares while locked finds the end within an hour`() {
    befriend()
    bob.move()
    bob.share(ann)
    ann.remove(bob)
    var minutes = 0
    while (bob.outbox.shares.isNotEmpty()) {
      now += MINUTE
      minutes++
      bob.move()
      assertTrue(minutes <= 61)
    }
    assertEquals(setOf(ann.id), bob.outbox.state.ended)
    assertEquals(Stage.Friend, bob.friend(ann)?.stage)
    // The last thing there is the end, and not a position.
    val last = bob.server.boxes.values.single().first
    bob.restart()
    assertEquals(Stage.Ended, bob.friend(ann)?.stage)
    assertTrue(bob.outbox.state.ended.isEmpty())
    assertTrue(last.contentEquals(bob.server.boxes.values.single().first))
  }

  @Test
  fun `it is looked for at most once an hour`() {
    befriend()
    bob.move()
    bob.share(ann)
    val before = ann.server.requests
    repeat(180) {
      now += MINUTE
      bob.move()
    }
    assertTrue("${ann.server.requests - before}", ann.server.requests - before in 2..4)
  }

  @Test
  fun `the last position is replaced also when the relay was down`() {
    befriend()
    ann.move()
    ann.share(bob)
    assertShares(ann, bob)
    ann.server.isUp = false
    ann.remove(bob)
    assertNotNull(ann.outbox.nextAt())
    ann.server.isUp = true
    now = ann.outbox.nextAt()!!
    ann.outbox.work()
    assertNull(ann.outbox.nextAt())
    bob.look()
    assertEquals(Stage.Ended, bob.friend(ann)?.stage)
  }

  @Test
  fun `a phone that only looks sends fresh keys, but at most once a day`() {
    befriend()
    ann.move()
    ann.share(bob)
    val before = bob.server.requests
    repeat(3 * 24) {
      now += HOUR - 2 * MINUTE
      assertShares(ann, bob)
      if (it % 6 == 0) ann.look()
    }
    // Ann's own requests are the looks for Bob's messages and, once an hour, for an end.
    val looks = 3 * 24 / 6 + 3 * 24
    assertTrue("${bob.server.requests - before}", bob.server.requests - before - looks in 2..4)
  }

  @Test
  fun `stopping before the friend has heard leaves an answer and no position`() {
    ann.ask(bob)
    bob.look()
    bob.approve()
    bob.move()
    bob.share(ann)
    bob.stop(ann)
    assertNull(ann.look())
    assertFriends()
  }

  @Test
  fun `stopping deletes the position of someone who has heard`() {
    befriend()
    bob.server.boxes.clear()
    bob.move()
    bob.share(ann)
    assertEquals(1, bob.server.boxes.size)
    bob.stop(ann)
    assertTrue(bob.server.boxes.isEmpty())
  }

  @Test
  fun `friends from version 1 move by themselves, also while sharing`() {
    beOldFriends()
    ann.move()
    bob.move()
    ann.shareOld(bob)
    bob.shareOld(ann)
    assertNotNull(ann.look())
    assertNotNull(bob.look())
    // Only one has updated, and nothing changes but one more message.
    lower.open()
    now += 2 * MINUTE
    both.forEach { it.move() }
    assertEquals(now, lower.look()?.sentAt)
    // Then the other. The user is not asked.
    now += HOUR
    higher.open()
    higher.look()
    assertTrue(higher.book.requests().isEmpty())
    assertEquals(Stage.Friend, higher.friend(lower)?.stage)
    // The lower one is not seen in version 2 yet, but in version 1.
    now += 2 * MINUTE
    lower.move()
    assertEquals(now, higher.look()?.sentAt)
    lower.look()
    assertFriends()
    repeat(3) {
      assertShares(ann, bob)
      assertShares(bob, ann)
    }
    assertTrue(both.all { it.outbox.shares.single().channel == null && it.outbox.state.errands.isEmpty() })
    // Now one of version 1 could be from a thief.
    assertTrue(both.none { it.circle.sources().single().isOldAllowed })
    assertTrue(both.all { it.server.boxes.size == 1 })
  }

  @Test
  fun `a move goes on after what was to be sent is lost`() {
    beOldFriends()
    lower.open()
    higher.look()
    assertEquals(Stage.Friend, higher.friend(lower)?.stage)
    lower.disk = Outbox.State()
    lower.restart()
    lower.look()
    higher.look()
    assertFriends()
    assertShares(lower.also { it.share(higher) }, higher)
  }

  @Test
  fun `a move goes on after the keys of the request are lost`() {
    beOldFriends()
    lower.open()
    higher.move()
    higher.shareOld(lower)
    higher.look()
    higher.circle.verify(lower.id, true)
    // As phones did up to version 0.19.0.
    lower.book.save(checkNotNull(lower.friend(higher)), null)
    lower.disk = Outbox.State()
    lower.restart()
    assertNull(lower.look())
    // The other phone finds the new request, and what it shares goes on.
    now += HOUR
    higher.look()
    assertEquals(now, lower.look()?.sentAt)
    higher.look()
    assertFriends()
    assertTrue(higher.friend(lower)!!.isVerified)
    assertShares(higher, lower)
    assertTrue(both.none { it.circle.sources().single().isOldAllowed })
  }

  @Test
  fun `friends who are stuck between the versions can remove each other and start anew`() {
    for (first in both) {
      val second = both.single { it != first }
      beOldFriends()
      lower.open()
      higher.shareOld(lower)
      lower.shareOld(higher)
      higher.look()
      lower.book.save(checkNotNull(lower.friend(higher)), null)
      lower.disk = Outbox.State()
      lower.restart()
      first.remove(second)
      second.look()
      second.friend(first)?.let { second.remove(first) }
      first.look()
      befriend(second, first)
      assertFriends()
      assertShares(first.also { it.share(second) }, second)
      assertShares(second.also { it.share(first) }, first)
      both.forEach { phone -> phone.remove(both.single { it != phone }) }
    }
  }

  @Test
  fun `the request to move is repeated until the friend updates`() {
    beOldFriends()
    repeat(60) {
      now += DAY + MINUTE
      lower.open()
      lower.look()
    }
    assertEquals(Stage.Old, lower.friend(higher)?.stage)
    now += HOUR
    higher.look()
    lower.look()
    higher.look()
    assertFriends()
  }

  @Test
  fun `removing a friend from version 1 leaves only the end on the relays`() {
    beOldFriends()
    lower.open()
    lower.move()
    lower.shareOld(higher)
    lower.remove(higher)
    // The request and the position are gone.
    assertTrue(higher.server.boxes.isEmpty() && lower.server.boxes.size == 1)
    assertTrue(lower.outbox.shares.isEmpty())
  }

  @Test
  fun `removing a friend from version 1 who has just moved ends it on both phones`() {
    beOldFriends()
    lower.open()
    higher.look()
    lower.remove(higher)
    higher.look()
    assertEquals(Stage.Ended, higher.friend(lower)?.stage)
  }

  @Test
  fun `verified stays with the friend, and not with a new friendship after the end`() {
    befriend()
    ann.circle.verify(bob.id, true)
    assertEquals(now, ann.friend(bob)?.verifiedAt)
    bob.remove(ann)
    ann.look()
    assertFalse(ann.friend(bob)!!.isVerified)
    befriend()
    assertFalse(ann.friend(bob)!!.isVerified)
  }

  @Test
  fun `asking again before the friend knew it had ended starts anew`() {
    befriend()
    bob.move()
    bob.share(ann)
    ann.book.remove(bob.id)
    ann.outbox.close(bob.id)
    ann.ask(bob)
    bob.look()
    bob.approve()
    assertTrue(bob.outbox.shares.isEmpty())
    ann.look()
    bob.look()
    assertFriends()
  }

  @Test
  fun `a request left over from both asking is not asked about again`() {
    higher.invite()
    lower.ask(higher)
    higher.ask(lower)
    higher.look()
    // The answer is there, and the other request has not been deleted yet.
    lower.look()
    lower.look()
    assertTrue(lower.book.requests().isEmpty())
    assertFriends()
    assertTrue(both.all { phone -> phone.server.boxes.keys.none { it == phone.requestBox() } })
    assertShares(lower.also { it.share(higher) }, higher)
  }

  @Test
  fun `when both asked and one request was lost, the other counts after a day`() {
    lower.ask(higher)
    // It was never read, for the code had run out.
    higher.server.boxes.clear()
    now += HOUR
    higher.ask(lower)
    lower.look()
    assertEquals(Stage.Asked, lower.friend(higher)?.stage)
    now += DAY
    lower.look()
    higher.look()
    assertFriends()
    assertShares(lower.also { it.share(higher) }, higher)
  }

  @Test
  fun `taking back the own request leaves that of the friend to answer`() {
    lower.ask(higher)
    higher.server.boxes.clear()
    higher.ask(lower)
    lower.look()
    lower.remove(higher)
    assertFalse(lower.book.requests().single().isApproved)
  }

  @Test
  fun `friends from version 1 have no time limit`() {
    beOldFriends()
    lower.open()
    repeat(40) {
      now += DAY
      lower.move()
    }
    higher.open()
    higher.look()
    now += 40 * DAY
    higher.open()
    assertEquals(Stage.Friend, higher.friend(lower)?.stage)
    higher.move()
    lower.look()
    assertFriends()
  }

  @Test
  fun `a friend's relay that is gone costs little`() {
    befriend()
    ann.share(bob)
    now += 2 * HOUR
    bob.server.isUp = false
    assertTrue(requestsWhileMoving(ann, bob, HOUR) <= 1)
    ann.remove(bob)
    now += DAY + HOUR
    assertTrue(requestsWhileMoving(ann, bob, DAY) <= 2)
    // The friend can still hear about it on the relay that works.
    assertTrue(ann.server.boxes.values.any { it.second > now })
  }

  @Test
  fun `a request to move does not hammer a relay that is gone`() {
    beOldFriends()
    higher.server.isUp = false
    lower.open()
    now += 2 * DAY
    assertTrue(requestsWhileMoving(lower, higher, DAY) <= 4)
  }

  private fun requestsWhileMoving(phone: Phone, to: Phone, millis: Long): Int {
    val before = to.server.requests
    repeat((millis / MINUTE).toInt()) {
      now += MINUTE
      phone.move()
    }
    return to.server.requests - before
  }

  @Test
  fun `starting over takes back what was asked`() {
    beOldFriends()
    lower.open()
    assertFalse(higher.server.boxes.isEmpty())
    lower.outbox.endAll()
    lower.outbox.work()
    assertTrue(higher.server.boxes.isEmpty() && lower.outbox.state.errands.isEmpty())
  }

  @Test
  fun `the asker's clock does not matter`() {
    val invite = bob.invite()
    now -= 40 * DAY
    ann.circle.ask(invite, "Bob", ann.relay, "Ann")
    ann.outbox.work()
    val sent = bob.server.boxes.toMap()
    now += 40 * DAY
    sent.forEach { (box, message) -> bob.server.boxes[box] = message.first to now + DAY }
    bob.look()
    bob.open()
    bob.approve()
    bob.open()
    assertEquals(Stage.Friend, bob.friend(ann)?.stage)
  }

  @Test
  fun `nothing is sent with keys that could not be stored`() {
    befriend()
    ann.share(bob)
    ann.move()
    val before = ann.server.boxes.toMap()
    ann.isDiskFull = true
    now += 2 * MINUTE
    ann.move()
    assertEquals(before, ann.server.boxes.toMap())
    ann.isDiskFull = false
    ann.restart()
    assertShares(ann, bob)
  }

  /** Whatever was written last, the phones find each other again and no key is used twice. */
  @Test
  fun `the app can die at any write`() {
    var steps = 0
    for (writes in 0..80) {
      val a = Phone("A$writes")
      val b = Phone("B$writes")
      val died = both(a, b, writes)
      if (died) steps++
      a.restart()
      b.restart()
      if (a.friend(b)?.stage != Stage.Friend || b.friend(a)?.stage != Stage.Friend) {
        repeat(3) {
          now += HOUR
          a.look()
          b.look()
          if (b.book.requests().isNotEmpty()) b.approve()
        }
      }
      if (a.friend(b) == null) continue
      if (writes == 1) {
        // The request was never sent. The user sees that nobody answers, and can take it back.
        assertEquals(Stage.Asked, a.friend(b)?.stage)
        a.remove(b)
        befriend(a, b)
      }
      assertEquals("$writes", Stage.Friend, a.friend(b)?.stage)
      assertEquals("$writes", Stage.Friend, b.friend(a)?.stage)
      a.move()
      b.move()
      a.share(b)
      b.share(a)
      repeat(3) {
        assertShares(a, b)
        assertShares(b, a)
      }
    }
    assertNotEquals(0, steps)
  }

  private fun both(a: Phone, b: Phone, writes: Int): Boolean {
    a.book.writesLeft = writes
    b.book.writesLeft = writes
    return try {
      a.ask(b)
      b.look()
      b.approve()
      repeat(3) {
        now += DAY
        a.look()
        b.look()
        a.move()
        b.move()
        a.share(b)
        b.share(a)
      }
      false
    } catch (_: Died) {
      true
    }
  }

  @Test
  fun `the app can die while a friend is removed`() {
    for (writes in 0..6) {
      val a = Phone("A$writes")
      val b = Phone("B$writes")
      befriend(a, b)
      a.book.writesLeft = writes
      val isGone =
          try {
            a.remove(b)
            true
          } catch (_: Died) {
            // From here on, the next unlock finishes it.
            a.disk.errands.isNotEmpty()
          }
      a.restart()
      now += HOUR
      b.look()
      if (isGone) assertEquals("$writes", Stage.Ended, b.friend(a)?.stage) else assertFriends(a, b)
      assertEquals(isGone, a.friend(b) == null)
    }
  }
}
