package com.xqus.locationr.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SECOND = 1_000L
private const val MINUTE = 60 * SECOND
private const val HOUR = 60 * MINUTE

/** Every request and every wakeup costs battery, so these count them. */
class OutboxTest {
  private var now = 1_000 * HOUR
  private val start = now
  private var isOnline = true
  private var isRelayUp = true
  private var isWatching = true
  private val puts = mutableListOf<Triple<Long, String, LivePosition>>()
  private val deletes = mutableListOf<String>()
  private var tries = 0
  private var wakeups = 0

  private val post =
      object : Outbox.Post {
        override fun isOnline() = isOnline

        override fun isWatching() = isWatching

        override fun details(measuredAt: Long) = PhoneDetails(
            batteryPercent = 82,
            speedKmh = 14.0,
            course = 45,
        )

        override fun put(
            relay: String,
            mailbox: ByteArray,
            message: ByteArray,
            seconds: Long,
            isPosition: Boolean,
        ): Boolean {
          tries++
          if (isRelayUp) puts += Triple(now, friend(mailbox), checkNotNull(channel(friend(mailbox)).open(message)))
          return isRelayUp
        }

        override fun delete(relay: String, mailbox: ByteArray): Boolean {
          tries++
          if (isRelayUp) deletes += friend(mailbox)
          return isRelayUp
        }

        override fun get(relay: String, mailbox: ByteArray) = error("Nothing is read in version 1")
      }
  private val outbox = Outbox(post) { now }

  /** The names here have one letter, and the mailbox is full of it. */
  private fun channel(friend: String) = Channel(ByteArray(32), ByteArray(32) { friend[0].code.toByte() })

  private fun friend(mailbox: ByteArray) = "${mailbox[0].toInt().toChar()}"

  private fun share(friend: String, until: Long = Share.OPEN_ENDED, isOnce: Boolean = false) =
      Share(friend, friend, "https://relay.example", channel(friend), until, isOnce)

  private fun fix(meters: Double, accuracy: Float = 5f) = Fix(60.0 + meters / 111_195, 5.0, accuracy, now)

  private fun offer(fix: Fix) {
    if (outbox.offer(fix, outbox.nextAt())) outbox.work()
  }

  /** Lets the time pass as on a phone: the alarms fire, and the recorder finds a position now and then. */
  private fun pass(millis: Long, fixEvery: Long = Long.MAX_VALUE, metersAt: (Long) -> Double = { 0.0 }) {
    val end = now + millis
    var nextFix = if (fixEvery == Long.MAX_VALUE) Long.MAX_VALUE else now + fixEvery
    while (true) {
      val alarm = outbox.nextAt() ?: Long.MAX_VALUE
      val next = minOf(alarm, nextFix)
      if (next > end) break
      now = maxOf(now, next)
      if (next == nextFix) {
        nextFix += fixEvery
        offer(fix(metersAt(now)))
      } else {
        wakeups++
        outbox.work()
      }
    }
    now = end
  }

  private fun begin(vararg shares: Share) {
    offer(fix(0.0))
    shares.forEach(outbox::start)
    outbox.work()
  }

  @Test
  fun `an hour lying still`() {
    begin(share("A"))
    pass(HOUR)
    assertEquals(listOf(0, 15, 30, 45, 60).map { it * MINUTE }, puts.map { it.first - start })
    assertEquals(4, wakeups)
    assertFalse(puts.first().third.isRepeat)
    assertTrue(puts.drop(1).all { it.third.isRepeat })
  }

  @Test
  fun `speed and course are left out of what is old or repeated`() {
    begin(share("A"))
    assertEquals(PhoneDetails(82, speedKmh = 14.0, course = 45), puts.single().third.details)
    pass(HOUR)
    assertTrue(puts.drop(1).all { it.third.details == PhoneDetails(82) })
    val old = fix(100.0)
    now += 3 * MINUTE
    offer(old)
    assertFalse(puts.last().third.isRepeat)
    assertEquals(PhoneDetails(82), puts.last().third.details)
  }

  @Test
  fun `the notification lists the first to end first, and those who end together as one`() {
    val shares = listOf(share("A"), share("B", until = 20), share("C", until = 10), share("D", until = 20))
    assertEquals(
        listOf(
            Notices.Ending(10, listOf("C")),
            Notices.Ending(20, listOf("B", "D")),
            Notices.Ending(Share.OPEN_ENDED, listOf("A")),
        ),
        Notices.endings(shares),
    )
  }

  @Test
  fun `an hour walking, with a position every five seconds`() {
    begin(share("A"))
    // 5 km/h, so 50 m takes 36 seconds, and once a minute is the limit.
    pass(HOUR, fixEvery = 5 * SECOND) { (it - start) / 1000.0 * 5 / 3.6 }
    assertTrue("${puts.size}", puts.size in 55..61)
    assertTrue(puts.zipWithNext { a, b -> b.first - a.first }.all { it >= MINUTE })
  }

  @Test
  fun `an hour driving, with a position every ten seconds`() {
    begin(share("A"))
    // 80 km/h, so 250 m takes 11 seconds.
    pass(HOUR, fixEvery = 10 * SECOND) { (it - start) / 1000.0 * 80 / 3.6 }
    assertEquals(180.0, puts.size.toDouble(), 2.0)
  }

  @Test
  fun `someone who runs in move mode is followed closely`() {
    begin(share("A"))
    // 12 km/h, so 50 m takes 15 seconds.
    for (second in 10..600 step 10) {
      now = start + second * SECOND
      offer(fix(second * 12 / 3.6).copy(isClose = true))
    }
    assertEquals(31, puts.size)
  }

  @Test
  fun `a late alarm does not hold back a phone that moves`() {
    begin(share("A"))
    // As in LiveSharing, the alarm is set once and is not asked for again.
    val plannedAt = outbox.nextAt()
    repeat(10) { i ->
      now += MINUTE
      if (outbox.offer(fix(80.0 * (i + 1)), minOf(plannedAt!!, now - 30 * SECOND))) outbox.work()
    }
    assertEquals(11, puts.size)
  }

  @Test
  fun `friends who started at different times are soon sent to together`() {
    begin(share("A"))
    for (friend in listOf("B", "C", "D", "E")) {
      pass(3 * MINUTE)
      outbox.start(share(friend))
      outbox.work()
    }
    pass(HOUR)
    wakeups = 0
    pass(HOUR)
    assertEquals(4, wakeups)
  }

  @Test
  fun `says nothing while the phone could not notice that it moves`() {
    begin(share("A"))
    isWatching = false
    pass(HOUR)
    assertEquals(1, puts.size)
    assertTrue("$wakeups", wakeups <= 4)
    isWatching = true
    pass(15 * MINUTE)
    assertEquals(2, puts.size)
  }

  @Test
  fun `slow movement adds up, and small movement is not news`() {
    begin(share("A"))
    pass(14 * MINUTE, fixEvery = 5 * SECOND) { if (it / 5_000 % 2 == 0L) 20.0 else 0.0 }
    assertEquals(1, puts.size)
    // 10 m a minute.
    val from = now
    pass(10 * MINUTE, fixEvery = 30 * SECOND) { (it - from) / 6000.0 }
    assertEquals(2 + 1, puts.size)
  }

  @Test
  fun `a poor position must be further away`() {
    begin(share("A"))
    now += 2 * MINUTE
    offer(fix(90.0, accuracy = 100f))
    assertEquals(1, puts.size)
    offer(fix(110.0, accuracy = 100f))
    assertEquals(2, puts.size)
  }

  @Test
  fun `an hour with the relay down`() {
    isRelayUp = false
    begin(share("A"))
    // Walking must not make it try more often.
    pass(HOUR, fixEvery = 5 * SECOND) { (it - start) / 1000.0 }
    // At 0, 1, 3, 7, 15, 30, 45 and 60 minutes.
    assertEquals(8, tries)
    isRelayUp = true
    pass(15 * MINUTE)
    assertEquals(1, puts.size)
  }

  @Test
  fun `an hour without coverage`() {
    begin(share("A"))
    isOnline = false
    pass(HOUR, fixEvery = 5 * SECOND) { (it - start) / 1000.0 }
    assertEquals(1, tries)
    assertTrue("$wakeups", wakeups <= 4)
    isOnline = true
    outbox.onOnline()
    outbox.work()
    assertEquals(2, puts.size)
    assertFalse(outbox.isOffline)
  }

  @Test
  fun `one friend stops while another goes on`() {
    begin(share("A"), share("B", until = now + 4 * HOUR))
    now += MINUTE
    outbox.stop { it.friendId == "A" }
    outbox.work()
    assertEquals(listOf("A"), deletes)
    assertEquals(listOf("B"), outbox.shares.map { it.friendId })
    pass(HOUR)
    assertEquals(4, puts.count { it.second == "B" && it.first > start })
    assertEquals(1, puts.count { it.second == "A" })
  }

  @Test
  fun `one friend starting does not send to the others`() {
    begin(share("A"))
    now += 5 * MINUTE
    outbox.start(share("B"))
    outbox.work()
    assertEquals(listOf("A", "B"), puts.map { it.second })
  }

  @Test
  fun `one update is one request and leaves no wakeup`() {
    begin(share("A", until = now + HOUR, isOnce = true))
    assertNull(outbox.nextAt())
    val position = puts.single().third
    assertTrue(position.isOnce)
    assertEquals(start + HOUR, position.endsAt)
    pass(2 * HOUR, fixEvery = 5 * SECOND) { (it - start) / 1000.0 }
    assertEquals(1, tries)
    assertEquals(0, wakeups)
  }

  @Test
  fun `one update is tried again, but not for ever`() {
    isRelayUp = false
    begin(share("A", until = now + HOUR, isOnce = true))
    pass(3 * HOUR)
    assertTrue("$tries", tries <= 8)
    assertTrue(outbox.shares.isEmpty())
  }

  @Test
  fun `one update waits for the position`() {
    outbox.start(share("A", until = now + HOUR, isOnce = true))
    outbox.work()
    assertNull(outbox.nextAt())
    offer(fix(0.0))
    assertEquals(1, puts.size)
  }

  @Test
  fun `sharing without an end is renewed, and each message ends within a day`() {
    begin(share("A"))
    pass(30 * HOUR)
    assertEquals(121, puts.size)
    assertTrue(puts.all { it.third.isOpenEnded && it.third.endsAt - it.first == 24 * HOUR })
    assertNull(outbox.overAt())
  }

  @Test
  fun `ends by itself at the chosen time`() {
    begin(share("A", until = now + HOUR))
    assertEquals(start + HOUR, outbox.overAt())
    pass(2 * HOUR)
    outbox.work()
    assertTrue(outbox.shares.isEmpty())
    assertTrue(puts.all { it.first < start + HOUR && it.third.endsAt == start + HOUR })
    assertNull(outbox.nextAt())
  }

  @Test
  fun `a stop that the relay did not hear is repeated until its message is gone`() {
    begin(share("A", until = now + HOUR))
    isRelayUp = false
    outbox.stop { true }
    outbox.work()
    pass(2 * HOUR)
    assertEquals(1, puts.size)
    assertTrue("$tries", tries <= 9)
    assertTrue(outbox.shares.isEmpty())
  }

  @Test
  fun `a stop before anything was sent needs no request`() {
    outbox.start(share("A"))
    outbox.stop { true }
    outbox.work()
    assertEquals(0, tries)
    assertTrue(outbox.shares.isEmpty())
  }

  @Test
  fun `after a restart while still, the last position is repeated`() {
    begin(share("A"))
    val restarted = Outbox(post) { now }
    restarted.restore(outbox.state)
    restarted.work()
    assertEquals(1, puts.size)
    assertEquals(start + 15 * MINUTE, restarted.nextAt())
    now += 15 * MINUTE
    restarted.work()
    assertEquals(2, puts.size)
    assertTrue(puts.last().third.isRepeat)
  }

  @Test
  fun `a new end is told at once, also after a restart while still`() {
    begin(share("A", until = now + HOUR))
    now += 40 * MINUTE
    val restarted = Outbox(post) { now }
    restarted.restore(outbox.state)
    restarted.extend("A", now + 4 * HOUR)
    restarted.work()
    assertEquals(now + 4 * HOUR, puts.last().third.endsAt)
    assertTrue(puts.last().third.isRepeat)
    assertEquals(now + 15 * MINUTE, restarted.nextAt())
  }

  @Test
  fun `a new end is told at once`() {
    begin(share("A", until = now + HOUR))
    now += 10 * SECOND
    outbox.extend("A", now + 4 * HOUR)
    outbox.work()
    assertEquals(now + 4 * HOUR, puts.last().third.endsAt)
  }
}
