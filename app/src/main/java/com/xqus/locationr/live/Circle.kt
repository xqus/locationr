package com.xqus.locationr.live

import com.xqus.locationr.live.Friendship.isLower
import com.xqus.locationr.vault.Friend
import com.xqus.locationr.vault.Friend.Stage
import kotlin.math.max

/**
 * Who this phone is friends with, and how that begins and ends. PROTOCOL.md describes it.
 *
 * It makes no requests itself: it says where to look, is given what was there, and leaves what is
 * to be sent to the [Outbox]. It knows nothing of Android, and is tested with a made-up clock. Not
 * thread safe, and nothing may be sent while it works. It works only while the vault is open.
 */
internal class Circle(
    private val book: FriendBook,
    private val outbox: Outbox,
    private val isRelay: (String) -> Boolean = ::isSecureUrl,
    private val now: () -> Long,
) {
  /** A mailbox where a request can be. */
  class Look(val relay: String, val mailbox: ByteArray, val token: ByteArray, val from: ByteArray?)

  /** Where a friend's messages can be. */
  class Source(
      val friend: Friend,
      /** Null if the friend can only use version 1. */
      val mailbox: ByteArray?,
      /** The mailbox of version 1 may also be read. */
      val isOldAllowed: Boolean,
  )

  enum class Asked {
    Sent,
    /** Nothing was sent, because they are friends or the user has asked before. */
    Known,
    /** Nothing was sent, because the friend has asked. The user only has to approve. */
    HasAsked,
    /** The relay address does not fit in a request. */
    BadRelay,
  }

  enum class Approved {
    Friends,
    /** The friend has taken the request back. */
    Cancelled,
    /** Both have asked, and this phone's own request may still be answered. */
    NotYet,
  }

  /** When requests from friends of version 1 were last looked for. */
  private var lookedForOldAt = 0L

  // At each unlock.

  /** Finishes what was interrupted or happened while the app was locked, and forgets what is too old. */
  fun open(relay: String, name: String) {
    val time = now()
    for (id in outbox.state.ended) {
      book.friends().firstOrNull { it.id == id }?.let { onEnded(it) }
      outbox.save()
      outbox.forgetEnded(id)
    }
    // The app died while a friend was being removed.
    for (friend in book.friends()) {
      val bond = book.bond(friend.id) ?: continue
      if (outbox.isEnding(bond.reading.sendingMailbox)) book.remove(friend.id)
    }
    for (line in outbox.state.lines) {
      if (book.friends().any { it.id == line.friendId && it.stage == Stage.Friend }) continue
      if (book.bond(line.friendId)?.pending != null) continue
      outbox.end(line)
    }
    for (request in book.requests()) {
      val isTooOld = time - request.receivedAt >= APPROVE_MILLIS && !request.isApproved
      if (isTooOld || isAnswered(request)) book.removeRequest(request.friendId)
    }
    for (friend in book.friends()) {
      val bond = book.bond(friend.id)
      if (bond?.pending != null) settle(friend, bond)
      val isTooOld = bond != null && time - bond.requestedAt >= ANSWER_MILLIS
      when {
        friend.stage == Stage.Asked && isTooOld -> book.remove(friend.id)
        friend.stage == Stage.Friend && isTooOld && !bond.isAsker && !bond.isConfirmed && !bond.isUpgrade -> {
          outbox.close(friend.id)
          onEnded(friend)
        }
        friend.stage == Stage.Old && !isAsking(bond) -> askToMove(friend, relay, name)
      }
    }
    outbox.save()
  }

  /** False also if the app died before the request was stored to be sent. */
  private fun isAsking(bond: Bond?) =
      outbox.state.errands.any { it.message != null && it.mailbox.contentEquals(bond?.requestMailbox) }

  /** The new keys go outside the vault, and only then their start is deleted in it. */
  private fun settle(friend: Friend, bond: Bond, edit: (Line) -> Line = { it }) {
    val pending = bond.pending
    if (pending != null) {
      val line = outbox.line(friend.id)
      when {
        line == null || !line.sending.mailbox.contentEquals(pending.mailbox) -> outbox.open(lineOf(friend, bond, pending))
        // If it is the same chain, this was done before the app died, and the line may have gone on.
        !line.sending.isSameChain(pending) -> outbox.editLine(friend.id) { it.copy(sending = pending) }
      }
    }
    outbox.editLine(friend.id) { edit(it.copy(isConfirmed = bond.isConfirmed)) }
    // If it could not be written, the vault still has it for the next unlock.
    if (outbox.save() && pending != null) book.save(friend, bond.copy(pending = null))
  }

  private fun lineOf(friend: Friend, bond: Bond, sending: Sending): Line {
    val time = now()
    return Line(
        friend.id,
        bond.relay,
        sending,
        bond.endProof,
        Box(friend.relay, bond.reading.mailbox, bond.reading.endProof),
        bond.isConfirmed,
        acceptAt = time,
        repeatUntil =
            when {
              bond.isAsker -> 0
              // A friend may update to version 2, or open the app, much later.
              bond.isUpgrade -> Long.MAX_VALUE
              else -> bond.requestedAt + ANSWER_MILLIS
            },
        urgentUntil = time + HOUR,
        checkedAt = time,
    )
  }

  // Asking.

  /** The code to show now. A new one is made when the last was used, is a day old, or names another relay. */
  fun code(relay: String): CodeToken {
    book.token?.takeIf { it.isGood(now()) && it.relay == relay }?.let { return it }
    return CodeToken(Protocol.randomBytes(Friendship.TOKEN_BYTES), now(), relay).also { book.token = it }
  }

  fun ask(invite: Invite, name: String, relay: String, myName: String): Asked {
    val id = invite.publicKey.toBase64Url()
    if (book.friends().any { it.id == id && !it.isNote }) return Asked.Known
    if (book.requests().any { it.friendId == id }) return Asked.HasAsked
    if (relay.toByteArray().size > Friendship.MOST_RELAY_BYTES) return Asked.BadRelay
    val friend = Friend(name, invite.relay, invite.publicKey, Stage.Asked, now())
    ask(friend, invite.token, relay, myName, isUpgrade = false)
    return Asked.Sent
  }

  /** The one with the lower key asks, and the other approves without asking the user. */
  private fun askToMove(friend: Friend, relay: String, myName: String) {
    val me = book.identity()
    if (!isLower(me.publicKey, friend.publicKey) || !isRelay(relay)) return
    if (relay.toByteArray().size > Friendship.MOST_RELAY_BYTES) return
    val token = Friendship.upgradeToken(me, friend.publicKey)
    val bond = book.bond(friend.id)
    if (bond == null || !bond.isUpgrade) return ask(friend, token, relay, myName, isUpgrade = true)
    // What was to be sent is lost. The friend may have approved it, so new keys would not fit theirs.
    val request =
        Friendship.Request(me.publicKey, bond.id, bond.requestedAt, bond.reading.own.publicKey, bond.relay, myName)
    val mailbox = Friendship.requestMailbox(token, friend.publicKey)
    outbox.add(moving(friend, mailbox, Friendship.sealRequest(me, friend.publicKey, token, request)))
    outbox.save()
  }

  private fun moving(friend: Friend, mailbox: ByteArray, sealed: ByteArray) =
      Errand(friend.id, friend.relay, mailbox, sealed, Share.OPEN_ENDED, now() + HOUR, isRepeated = true, isRequest = true)

  private fun ask(friend: Friend, token: ByteArray, relay: String, myName: String, isUpgrade: Boolean) {
    val me = book.identity()
    val time = now()
    val asking = Protocol.newIdentity()
    val id = Protocol.randomBytes(Friendship.ID_BYTES)
    val start = Friendship.ask(me, friend.publicKey, asking, id)
    val request = Friendship.Request(me.publicKey, id, time, asking.publicKey, relay, myName)
    val sealed = Friendship.sealRequest(me, friend.publicKey, token, request)
    val mailbox = Friendship.requestMailbox(token, friend.publicKey)
    book.save(
        friend,
        Bond(id, true, time, relay, start.toFriend.endProof, mailbox, start.reading, isUpgrade = isUpgrade),
    )
    outbox.add(
        if (isUpgrade) {
          moving(friend, mailbox, sealed)
        } else {
          Errand(friend.id, friend.relay, mailbox, sealed, time + DAY, time + DAY, isRequest = true)
        },
    )
    outbox.save()
  }

  // Being asked.

  /** Where requests can be now. Those from friends of version 1 are looked for once an hour. */
  fun looks(relay: String): List<Look> {
    val isTime = now() - lookedForOldAt >= HOUR
    if (isTime) lookedForOldAt = now()
    return allLooks(relay).filter { isTime || it.from == null }
  }

  /** As [looks], for when it costs nothing to wait for them. */
  fun allLooks(relay: String): List<Look> {
    val me = book.identity()
    val looks = ArrayList<Look>()
    book.token?.takeIf { it.isGood(now()) }?.let {
      looks += Look(it.relay, Friendship.requestMailbox(it.token, me.publicKey), it.token, null)
    }
    if (!isRelay(relay)) return looks
    val waiting = book.requests().map { it.friendId }
    for (friend in book.friends()) {
      val isMoving = friend.stage == Stage.Old || isUnheard(friend, book.bond(friend.id))
      if (!isMoving || friend.id in waiting || isLower(me.publicKey, friend.publicKey)) continue
      val token = Friendship.upgradeToken(me, friend.publicKey)
      looks += Look(relay, Friendship.requestMailbox(token, me.publicKey), token, friend.publicKey)
    }
    return looks
  }

  /**
   * This phone has approved the move to version 2, but the friend has not read anything since. They may
   * have lost the keys of that request and made another.
   */
  private fun isUnheard(friend: Friend, bond: Bond?) =
      friend.stage == Stage.Friend && bond != null && bond.isUpgrade && !bond.isAsker && !bond.isConfirmed

  /** A message was found there. */
  fun onRequest(look: Look, message: ByteArray) {
    val me = book.identity()
    val time = now()
    val request = Friendship.openRequest(me, look.token, message, isRelay)
    if (request != null && look.from == null) {
      take(request)
    } else if (request != null && look.from.contentEquals(request.publicKey)) {
      val incoming = Incoming(request, time, isApproved = true)
      // The friend repeats it until the answer is read.
      if (!isAnswered(incoming)) book.save(incoming)
    }
    // Only now, so that it is not lost if the app dies.
    outbox.add(Errand("", look.relay, look.mailbox, null, time + DAY, time + HOUR))
    outbox.save()
  }

  private fun take(request: Friendship.Request) {
    val id = request.publicKey.toBase64Url()
    // Fetched twice, before the relay had deleted it.
    val isKnown = book.bond(id)?.id.contentEquals(request.id)
    val known = book.friends().firstOrNull { it.id == id }
    // Both had asked, and this one was not needed.
    val isLate = known?.stage == Stage.Friend && request.madeAt < known.since
    // Both want it, so nobody has to approve.
    if (!isKnown && !isLate) book.save(Incoming(request, now(), isApproved = known?.stage == Stage.Asked))
    // The code has been used now. This is last, or the request could be lost if the app dies.
    book.token = null
  }

  /**
   * When both have asked, the request from the lower key counts, so the other must wait. But the relay
   * lets go of a request after a day, and if there is no answer by then it was never read.
   */
  fun isNotYet(incoming: Incoming): Boolean {
    if (!incoming.isApproved || !isLower(book.identity().publicKey, incoming.request.publicKey)) return false
    val isAsked = book.friends().any { it.id == incoming.friendId && it.stage == Stage.Asked }
    return isAsked && now() - (book.bond(incoming.friendId)?.requestedAt ?: 0) < DAY
  }

  /** Makes the keys, so that the friend's mailbox can be looked in before [approve]. */
  fun prepare(incoming: Incoming): Friendship.Start = Friendship.approve(book.identity(), incoming.request)

  /**
   * If both have asked, the friend's messages must have been fetched just before.
   *
   * @param message what was in the mailbox from the friend, or null if it was empty
   */
  fun approve(incoming: Incoming, start: Friendship.Start, message: ByteArray?, name: String, relay: String): Approved {
    val time = now()
    val request = incoming.request
    if (isNotYet(incoming)) return Approved.NotYet
    if (message != null && Reading.isEnd(message, start.fromFriend.endProof)) {
      book.removeRequest(incoming.friendId)
      return Approved.Cancelled
    }
    // The app died right after it was approved. New keys now would not fit those the friend has.
    if (isAnswered(incoming)) {
      book.removeRequest(incoming.friendId)
      return Approved.Friends
    }
    val known = book.friends().firstOrNull { it.id == incoming.friendId && !it.isNote }
    val asked = book.bond(incoming.friendId)
    val isAgain = incoming.isApproved && known != null && isUnheard(known, asked)
    // The answer to this phone's own request was there first.
    if (incoming.isApproved && known?.stage == Stage.Friend && !isAgain) {
      book.removeRequest(incoming.friendId)
      return Approved.Friends
    }
    // The friend has ended the friendship before this one, and what was shared in it is not for this one.
    if (known?.stage == Stage.Friend && !isAgain) outbox.close(known.id)
    // If this phone has asked too, that request must not be found later.
    if (known != null && asked != null) withdraw(known, asked)
    val friend =
        Friend(known?.name ?: name, request.relay, request.publicKey, Stage.Friend, time, known?.verifiedAt ?: 0)
    val bond =
        Bond(
            request.id,
            isAsker = false,
            incoming.receivedAt,
            relay,
            start.toFriend.endProof,
            null,
            start.reading,
            pending = start.sending,
            isUpgrade = known?.stage == Stage.Old || isAgain,
        )
    book.save(friend, bond)
    settle(friend, bond)
    book.removeRequest(incoming.friendId)
    return Approved.Friends
  }

  private fun isAnswered(incoming: Incoming) = book.bond(incoming.friendId)?.id.contentEquals(incoming.request.id)

  /** The friend only gets to know that the request was not approved. */
  fun decline(incoming: Incoming, relay: String) {
    val time = now()
    val to = prepare(incoming).toFriend
    outbox.add(Errand("", relay, to.mailbox, Friendship.end(to.endProof), time + DAY, time + DAY))
    outbox.save()
    book.removeRequest(incoming.friendId)
  }

  private fun takeBack(bond: Bond) {
    val mailbox = bond.requestMailbox ?: return
    outbox.dropErrand(mailbox)
  }

  /** As [takeBack], for a request that may still be on the relay. */
  private fun withdraw(friend: Friend, bond: Bond) {
    takeBack(bond)
    val mailbox = bond.requestMailbox ?: return
    if (bond.reading.hasRead) return
    val time = now()
    outbox.add(Errand(friend.id, friend.relay, mailbox, null, time + DAY, time + HOUR))
  }

  // Being friends.

  fun sources(): List<Source> =
      book.friends().filterNot { it.isNote }.map { friend ->
        val bond = book.bond(friend.id)
        // From the first message of version 2, one of version 1 could be from a thief of the old keys.
        val isOldAllowed = friend.stage == Stage.Old || isUnheard(friend, bond)
        Source(friend, bond?.reading?.mailbox, isOldAllowed)
      }

  /** Takes in what was in the friend's mailbox of version 2, and gives the position in it. */
  fun onMessage(friendId: String, message: ByteArray): LivePosition? {
    val time = now()
    val friend = book.friends().firstOrNull { it.id == friendId } ?: return null
    val bond = book.bond(friendId) ?: return null
    val me = book.identity()
    val begin = { key: ByteArray -> Friendship.begin(me, friend.publicKey, bond.reading.own, bond.id, key) }
    val opened =
        when (val opened = bond.reading.open(message, begin)) {
          null -> return null
          is Reading.End -> {
            outbox.onEnded(friendId)
            outbox.save()
            onEnded(friend)
            outbox.forgetEnded(friendId)
            outbox.save()
            return null
          }
          is Reading.Message -> opened
        }
    val content = Content.decode(opened.body)
    val position = (content as? Content.At)?.position
    val isSameEnd = position == null || position.endsAt == bond.sharedUntil
    val sharedSince = if (isSameEnd) bond.sharedSince else position.sentAt
    if (opened.next !== bond.reading) {
      val isAnswer = bond.isAsker && !bond.reading.hasRead
      val next =
          bond.copy(
              reading = opened.next,
              pending = opened.sending ?: bond.pending,
              // The friend makes new keys only after reading something.
              isConfirmed = bond.isConfirmed || !bond.isAsker || !isAnswer && opened.sending != null,
              newestAt = max(bond.newestAt, position?.sentAt ?: 0),
              sharedUntil = position?.endsAt ?: bond.sharedUntil,
              sharedSince = sharedSince,
          )
      val after = if (isAnswer) friend.copy(stage = Stage.Friend, since = time) else friend
      if (isAnswer) takeBack(bond)
      book.save(after, next)
      // The friend asked too, which is not needed now.
      if (isAnswer) book.removeRequest(friendId)
      // Without an answer, the friend would get no fresh keys, or not know that this phone is there.
      val mustAnswer =
          when (content) {
            is Content.At -> opened.sending != null || outbox.line(friendId)?.sending?.isUnused == true
            is Content.Accept -> !next.isConfirmed
            null -> false
          }
      settle(after, next) {
        when {
          isAnswer -> it
          mustAnswer -> it.wantsAccept(time)
          // Until now it was repeated, to be heard at all.
          next.isConfirmed && !bond.isConfirmed -> it.copy(acceptAt = null)
          else -> it
        }
      }
    }
    return position?.takeIf { it.endsAt > time && it.sentAt >= bond.newestAt }?.copy(sharedSince = sharedSince)
  }

  /** The friend's mailbox is empty, so the newest message has ended and its key is not needed. */
  fun onNothing(friendId: String) {
    val bond = book.bond(friendId) ?: return
    val next = bond.reading.forgetNewest()
    if (next === bond.reading) return
    val friend = book.friends().firstOrNull { it.id == friendId } ?: return
    book.save(friend, bond.copy(reading = next))
  }

  fun verify(friendId: String, isVerified: Boolean) {
    val friend = book.friends().firstOrNull { it.id == friendId } ?: return
    book.save(friend.copy(verifiedAt = if (isVerified) now() else 0), book.bond(friendId))
  }

  // The end.

  private fun onEnded(friend: Friend) {
    val stage = if (friend.stage == Stage.Asked) Stage.NotApproved else Stage.Ended
    book.bond(friend.id)?.let { answerEnd(friend, it) }
    book.save(friend.copy(stage = stage, since = now(), verifiedAt = 0), null)
  }

  /** While nothing was sent to the friend yet there is no line, and so no answer from the outbox. */
  private fun answerEnd(friend: Friend, bond: Bond) {
    if (friend.stage != Stage.Asked) return
    takeBack(bond)
    val time = now()
    val end = Friendship.end(bond.endProof)
    outbox.add(Errand(friend.id, bond.relay, bond.reading.sendingMailbox, end, time + DAY, time + HOUR))
  }

  /** Ends the friendship on both phones, or takes the request back. Also clears a note. */
  fun remove(friendId: String) {
    val time = now()
    val friend = book.friends().firstOrNull { it.id == friendId } ?: return
    val bond = book.bond(friendId)
    val held = outbox.shares.filter { it.friendId == friendId }.maxOfOrNull { it.heldUntil } ?: 0
    if (friend.isNote) return book.remove(friendId)
    // The user has changed their mind, so what the friend asked is a question again.
    book.requests()
        .firstOrNull { it.friendId == friendId && it.isApproved && friend.stage == Stage.Asked }
        ?.let { book.save(Incoming(it.request, it.receivedAt, isApproved = false)) }
    outbox.close(friendId)
    // What is left was shared in version 1.
    outbox.stop { it.friendId == friendId }
    if (bond != null) {
      withdraw(friend, bond)
      // Also to a friend from version 1, who may have approved the new version by now.
      val theirs = Box(friend.relay, bond.reading.mailbox, bond.reading.endProof)
      outbox.end(friendId, bond.relay, bond.reading.sendingMailbox, bond.endProof, theirs, held)
    }
    // First the end and that the keys for sending are gone. If the app dies now, [open] does the rest.
    outbox.save()
    book.remove(friendId)
  }

  private companion object {
    const val HOUR = 60 * 60_000L
    /** How long a request can be approved, */
    const val APPROVE_MILLIS = 7 * DAY
    /** and how long each of the two waits to hear from the other. */
    const val ANSWER_MILLIS = Outbox.END_MILLIS
  }
}
