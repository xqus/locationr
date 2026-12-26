package com.xqus.locationr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xqus.locationr.R
import com.xqus.locationr.live.Circle
import com.xqus.locationr.live.Incoming
import com.xqus.locationr.live.Invite
import com.xqus.locationr.live.Protocol
import com.xqus.locationr.live.VerifyCode
import com.xqus.locationr.vault.Friend
import kotlinx.coroutines.launch

/** "today 16:20", or with the date. */
@Composable
internal fun day(time: Long): String =
    if (Format.date(time) == Format.date(System.currentTimeMillis())) stringResource(R.string.today_at, Format.time(time))
    else "${Format.date(time)}, ${Format.time(time)}"

@Composable
internal fun Avatar(name: String, color: Color, size: Int = 40) =
    Box(Modifier.size(size.dp).clip(CircleShape).background(color), Alignment.Center) {
      Text(name.take(1).uppercase(), Modifier.clearAndSetSemantics {}, style = Kit.rowTitle)
    }

/** 12 groups of 5 digits, which are the same on both phones. */
@Composable
internal fun Fingerprint(digits: String) {
  val groups = digits.chunked(5)
  val description = stringResource(R.string.fingerprint_digits, groups.joinToString(", ") { it.toList().joinToString(" ") })
  Column(
      Modifier.fillMaxWidth()
          .clip(RoundedCornerShape(14.dp))
          .background(Kit.surfaceSunken)
          .padding(16.dp, 12.dp)
          .clearAndSetSemantics { contentDescription = description },
      Arrangement.spacedBy(8.dp),
  ) {
    for (line in groups.chunked(4)) {
      Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        for (group in line) Text(group, style = Kit.data.copy(fontSize = 16.sp, lineHeight = 22.sp))
      }
    }
  }
}

@Composable
private fun NameField(name: String, label: String, onChange: (String) -> Unit) =
    OutlinedTextField(
        name,
        { onChange(it.take(Protocol.MAX_NAME)) },
        Modifier.fillMaxWidth(),
        label = { Text(label, style = Kit.caption) },
        singleLine = true,
    )

/** After scanning: says what a request is, and sends it. */
@Composable
internal fun AskPage(friends: Friends, invite: Invite, onBack: () -> Unit, onDone: (Circle.Asked?) -> Unit) =
    SubPage(stringResource(R.string.add_friend), onBack) {
      val scope = rememberCoroutineScope()
      var name by remember { mutableStateOf(invite.name) }
      var myName by remember { mutableStateOf(friends.settings.name) }
      var isSending by remember { mutableStateOf(false) }
      ShareCard {
        if (invite.name.isBlank()) {
          NameField(name, stringResource(R.string.friends_name)) { name = it }
        } else {
          Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(name, Kit.voyageSoft, 48)
            Column {
              Text(name, style = Kit.rowTitle)
              Text(stringResource(R.string.from_the_code), style = Kit.caption)
            }
          }
        }
        // The friend must be able to tell who asks.
        if (friends.settings.name.isBlank()) {
          NameField(myName, stringResource(R.string.your_name)) { myName = it }
        }
        Text(stringResource(R.string.ask_note, name.ifBlank { stringResource(R.string.your_friend) }), style = Kit.body)
        Text(stringResource(R.string.uses_relay, invite.relay), style = Kit.caption)
        if (friends.settings.relay.isEmpty()) Text(stringResource(R.string.adopts_relay), style = Kit.body)
        PrimaryButton(
            stringResource(R.string.send_request),
            {
              isSending = true
              friends.settings.name = myName.trim()
              if (friends.settings.relay.isEmpty()) friends.settings.relay = invite.relay
              scope.launch { onDone(friends.ask(invite, name.trim())) }
            },
            Modifier.fillMaxWidth(),
            enabled = !isSending && name.isNotBlank() && myName.isNotBlank(),
        )
        QuietButton(stringResource(R.string.not_now), onBack, Modifier.fillMaxWidth())
      }
      Text(stringResource(R.string.friends_share_nothing), style = Kit.caption)
    }

/** The user has asked this friend. It turns into the friend's page when the answer comes. */
@Composable
internal fun WaitingPage(friends: Friends, friend: Friend, onBack: () -> Unit) =
    SubPage(friend.name, onBack) {
      val scope = rememberCoroutineScope()
      LookOften(friends) { fetch(friend) }
      ShareCard {
        Badge(stringResource(R.string.waiting_for, friend.name), Tone.Lake, R.drawable.ic_clock)
        if (isUnsent(friends, friend)) {
          Text(stringResource(R.string.request_not_sent), style = Kit.body, color = Kit.danger)
        } else {
          Text(stringResource(R.string.request_sent, day(friend.since)), style = Kit.rowTitle)
        }
        Text(stringResource(R.string.waiting_note, friend.name), style = Kit.body)
        QuietButton(
            stringResource(R.string.cancel_request),
            {
              onBack()
              scope.launch { friends.remove(friend) }
            },
            Modifier.fillMaxWidth(),
        )
      }
      friends.fingerprint(friend.publicKey)?.let {
        ShareCard {
          Text(stringResource(R.string.fingerprint_for, friend.name), style = Kit.rowTitle)
          Fingerprint(it)
          Text(stringResource(R.string.fingerprint_waiting_note, friend.name), style = Kit.caption)
        }
      }
      Text(stringResource(R.string.friends_share_nothing), style = Kit.caption)
    }

/** The relay has not taken the request yet. */
@Composable
private fun isUnsent(friends: Friends, friend: Friend): Boolean {
  val state by friends.live.state.collectAsStateWithLifecycle()
  return state.errands.any { it.friendId == friend.id && it.message != null && it.doneAt == 0L && it.failures > 0 }
}

/** Someone with the same name is a friend already, so this is another phone. */
private fun sameName(friends: Friends, incoming: Incoming): Friend? =
    friends.friends.firstOrNull {
      it.id != incoming.friendId && it.name.trim().equals(incoming.request.name.trim(), ignoreCase = true)
    }

/** In the list of friends. With another phone of the same name, the user must open it first. */
@Composable
internal fun RequestCard(friends: Friends, incoming: Incoming, onOpen: () -> Unit) = ShareCard {
  val scope = rememberCoroutineScope()
  var isBusy by remember { mutableStateOf(false) }
  var hasFailed by remember { mutableStateOf(false) }
  val name = incoming.request.name.ifBlank { stringResource(R.string.someone) }
  Row(
      Modifier.fillMaxWidth().clickable(onClick = onOpen),
      Arrangement.spacedBy(12.dp),
      Alignment.CenterVertically,
  ) {
    Avatar(name, Kit.summitSoft)
    Column {
      Text(name, style = Kit.rowTitle)
      Text(stringResource(R.string.asked, day(incoming.receivedAt)), style = Kit.caption)
    }
  }
  if (sameName(friends, incoming) != null || incoming.request.name.isBlank()) {
    QuietButton(stringResource(R.string.see_request), onOpen, Modifier.fillMaxWidth())
  } else {
    if (hasFailed) Text(stringResource(R.string.approve_failed), style = Kit.body, color = Kit.danger)
    AnswerButtons(
        !isBusy,
        onDecline = {
          isBusy = true
          scope.launch { friends.decline(incoming) }
        },
        onApprove = {
          isBusy = true
          scope.launch {
            // If it was taken back, the page says so.
            when (friends.approve(incoming, name)) {
              Circle.Approved.Friends -> {}
              Circle.Approved.Cancelled -> onOpen()
              Circle.Approved.NotYet, null -> hasFailed = true
            }
            isBusy = false
          }
        },
    )
  }
  Text(stringResource(R.string.approve_note), style = Kit.caption)
}

@Composable
private fun AnswerButtons(isEnabled: Boolean, onDecline: () -> Unit, onApprove: () -> Unit) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
      QuietButton(stringResource(R.string.decline), { if (isEnabled) onDecline() }, Modifier.weight(1f))
      PrimaryButton(stringResource(R.string.approve), onApprove, Modifier.weight(1f), isEnabled)
    }

private enum class Answer {
  Open,
  Approved,
  Declined,
  Cancelled,
}

/** @param isGone the request was taken back before this opened */
@Composable
internal fun RequestPage(
    friends: Friends,
    incoming: Incoming,
    isGone: Boolean,
    onCompare: (String) -> Unit,
    onRemove: (Friend) -> Unit,
    onBack: () -> Unit,
) =
    SubPage(stringResource(R.string.friend_request), onBack) {
      val scope = rememberCoroutineScope()
      val same = remember { sameName(friends, incoming) }
      var answer by remember { mutableStateOf(if (isGone) Answer.Cancelled else Answer.Open) }
      var typed by remember { mutableStateOf(incoming.request.name) }
      var isBusy by remember { mutableStateOf(false) }
      var hasFailed by remember { mutableStateOf(false) }
      val name = typed.ifBlank { stringResource(R.string.someone) }
      ShareCard {
        when (answer) {
          Answer.Open -> {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
              Avatar(name, Kit.summitSoft, 48)
              Column {
                Text(stringResource(R.string.wants_to_be_friend, name), style = Kit.rowTitle)
                Text(stringResource(R.string.asked, day(incoming.receivedAt)), style = Kit.caption)
              }
            }
            if (incoming.request.name.isBlank()) {
              NameField(typed, stringResource(R.string.friends_name)) { typed = it }
            }
            if (same == null) {
              Text(stringResource(R.string.approve_body, name), style = Kit.body)
            } else {
              Text(
                  stringResource(R.string.same_name, same.name),
                  Modifier.fillMaxWidth()
                      .clip(RoundedCornerShape(14.dp))
                      .background(Kit.summitSoft)
                      .padding(16.dp, 12.dp),
                  style = Kit.body,
              )
            }
            friends.fingerprint(incoming.request.publicKey)?.let { Fingerprint(it) }
            if (same == null) Text(stringResource(R.string.fingerprint_request_note, name), style = Kit.caption)
            if (hasFailed) Text(stringResource(R.string.approve_failed), style = Kit.body, color = Kit.danger)
            AnswerButtons(
                !isBusy && typed.isNotBlank(),
                onDecline = {
                  isBusy = true
                  scope.launch {
                    friends.decline(incoming)
                    answer = Answer.Declined
                  }
                },
                onApprove = {
                  isBusy = true
                  hasFailed = false
                  scope.launch {
                    when (friends.approve(incoming, typed.trim())) {
                      Circle.Approved.Friends -> answer = Answer.Approved
                      Circle.Approved.Cancelled -> answer = Answer.Cancelled
                      Circle.Approved.NotYet, null -> hasFailed = true
                    }
                    isBusy = false
                  }
                },
            )
          }
          Answer.Approved -> {
            Badge(stringResource(R.string.friends), Tone.Summit, R.drawable.ic_check)
            if (same == null) {
              Text(stringResource(R.string.you_are_friends, name), style = Kit.rowTitle)
              Text(stringResource(R.string.you_are_friends_body, name), style = Kit.body)
            } else {
              Text(stringResource(R.string.added_as_new, name), style = Kit.rowTitle)
              Text(stringResource(R.string.added_as_new_body, name), style = Kit.body)
              PrimaryButton(
                  stringResource(R.string.compare_fingerprints),
                  { onCompare(incoming.friendId) },
                  Modifier.fillMaxWidth(),
              )
              QuietButton(
                  stringResource(R.string.remove_old, same.name),
                  { onRemove(same) },
                  Modifier.fillMaxWidth(),
              )
            }
            QuietButton(stringResource(R.string.done), onBack, Modifier.fillMaxWidth())
          }
          Answer.Declined -> {
            Text(stringResource(R.string.request_declined), style = Kit.rowTitle)
            Text(stringResource(R.string.request_declined_body, name), style = Kit.body)
            QuietButton(stringResource(R.string.done), onBack, Modifier.fillMaxWidth())
          }
          Answer.Cancelled -> {
            Text(stringResource(R.string.request_cancelled), style = Kit.rowTitle)
            Text(stringResource(R.string.request_cancelled_body, name), style = Kit.body)
            QuietButton(stringResource(R.string.done), onBack, Modifier.fillMaxWidth())
          }
        }
      }
    }

/** A no, or an end. It does not say who ended it. */
@Composable
internal fun NoteCard(friend: Friend, onDone: () -> Unit) {
  val hasEnded = friend.stage == Friend.Stage.Ended
  val shape = RoundedCornerShape(20.dp)
  Column(
      Modifier.fillMaxWidth().clip(shape).background(Kit.surfaceSunken).border(1.dp, Kit.line, shape).padding(16.dp, 12.dp),
      Arrangement.spacedBy(4.dp),
  ) {
    Text(
        stringResource(if (hasEnded) R.string.no_longer_friends else R.string.not_approved, friend.name),
        style = Kit.label,
    )
    Text(
        stringResource(if (hasEnded) R.string.no_longer_friends_body else R.string.not_approved_body),
        style = Kit.caption,
    )
    TextButton(onDone, Modifier.align(Alignment.End).heightIn(min = 48.dp)) {
      Text(stringResource(R.string.ok), style = Kit.label)
    }
  }
}

/** Asks before it ends a friendship, and says that it has. */
@Composable
internal fun RemovePage(friends: Friends, friend: Friend, onBack: () -> Unit, onDone: () -> Unit) =
    SubPage(friend.name, onBack) {
      val scope = rememberCoroutineScope()
      var isDone by remember { mutableStateOf(false) }
      // The other phone hears of it only if it has the new encryption.
      val isOld = remember { friend.stage == Friend.Stage.Old }
      ShareCard(if (isDone) Kit.line else Kit.danger) {
        if (isDone) {
          Text(stringResource(R.string.no_longer_friends, friend.name), style = Kit.rowTitle)
          Text(stringResource(R.string.removed_body, friend.name), style = Kit.body)
          QuietButton(stringResource(R.string.done), onDone, Modifier.fillMaxWidth())
        } else {
          Text(stringResource(R.string.remove_question, friend.name), style = Kit.rowTitle)
          Text(stringResource(if (isOld) R.string.remove_old_body else R.string.remove_body, friend.name), style = Kit.body)
          Text(stringResource(R.string.remove_undo), style = Kit.caption)
          Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            QuietButton(stringResource(R.string.keep_friend), onBack, Modifier.weight(1f))
            DangerButton(
                stringResource(R.string.remove_friend),
                {
                  scope.launch {
                    friends.remove(friend)
                    isDone = true
                  }
                },
                Modifier.weight(1f),
            )
          }
        }
      }
    }

/** Both phones show the same digits if nobody is between them. */
@Composable
internal fun FingerprintPage(
    friends: Friends,
    friend: Friend,
    hasScanned: VerifyCode.Result?,
    onScan: () -> Unit,
    onRemove: () -> Unit,
    onBack: () -> Unit,
) =
    SubPage(friend.name, onBack) {
      val scope = rememberCoroutineScope()
      val digits = friends.fingerprint(friend.publicKey) ?: return@SubPage
      var isDifferent by remember(hasScanned) { mutableStateOf(hasScanned == VerifyCode.Result.Different) }
      var showsCode by remember { mutableStateOf(false) }
      ShareCard(if (isDifferent) Kit.danger else Kit.line) {
        when {
          isDifferent -> {
            Text(stringResource(R.string.fingerprints_differ), style = Kit.rowTitle, color = Kit.danger)
            Text(stringResource(R.string.fingerprints_differ_body, friend.name), style = Kit.body)
            DangerButton(stringResource(R.string.remove_name, friend.name), onRemove, Modifier.fillMaxWidth())
            QuietButton(stringResource(R.string.compare_again), { isDifferent = false }, Modifier.fillMaxWidth())
          }
          friend.isVerified -> {
            Badge(stringResource(R.string.verified), Tone.Summit, R.drawable.ic_check)
            Text(stringResource(R.string.you_have_verified, friend.name), style = Kit.rowTitle)
            Fingerprint(digits)
            Text(stringResource(R.string.verified_body, day(friend.verifiedAt), friend.name), style = Kit.caption)
            QuietButton(
                stringResource(R.string.unverify),
                { scope.launch { friends.verify(friend, false) } },
                Modifier.fillMaxWidth(),
            )
          }
          else -> {
            Text(stringResource(R.string.fingerprint_for, friend.name), style = Kit.rowTitle)
            Fingerprint(digits)
            Text(stringResource(R.string.fingerprint_body, friend.name), style = Kit.body)
            PrimaryButton(
                stringResource(R.string.they_match),
                { scope.launch { friends.verify(friend, true) } },
                Modifier.fillMaxWidth(),
            )
            QuietButton(stringResource(R.string.scan_to_compare, friend.name), onScan, Modifier.fillMaxWidth())
            TextButton(
                { isDifferent = true },
                Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp),
            ) {
              Text(stringResource(R.string.they_differ), style = Kit.label, color = Kit.danger)
            }
          }
        }
      }
      if (!isDifferent) {
        if (showsCode) {
          QrCode(VerifyCode.of(digits), stringResource(R.string.fingerprint_code))
          Text(stringResource(R.string.fingerprint_code_note, friend.name), style = Kit.caption)
        } else {
          QuietButton(stringResource(R.string.show_fingerprint_code), { showsCode = true }, Modifier.fillMaxWidth())
        }
      }
    }

/** Reads the code on the friend's fingerprint page. */
@Composable
internal fun CompareScanPage(
    friends: Friends,
    friend: Friend,
    access: LocationAccess,
    onBack: () -> Unit,
    onFound: (VerifyCode.Result) -> Unit,
) =
    SubPage(stringResource(R.string.compare_fingerprints), onBack) {
      val scope = rememberCoroutineScope()
      val digits = friends.fingerprint(friend.publicKey) ?: return@SubPage
      var isDone by remember { mutableStateOf(false) }
      var isOther by remember { mutableStateOf(false) }
      WithCamera(access, stringResource(if (isOther) R.string.not_a_fingerprint else R.string.compare_hint, friend.name)) {
        val shape = RoundedCornerShape(20.dp)
        CodeCamera(Modifier.fillMaxWidth().aspectRatio(1f).clip(shape).border(1.dp, Kit.line, shape)) { text ->
          val result = VerifyCode.compare(text, digits)
          if (result == null) {
            isOther = true
          } else if (!isDone) {
            isDone = true
            scope.launch {
              if (result == VerifyCode.Result.Same) friends.verify(friend, true)
              onFound(result)
            }
          }
        }
      }
    }
