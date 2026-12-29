package com.xqus.locationr.ui

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.xqus.locationr.R
import com.xqus.locationr.live.Circle
import com.xqus.locationr.live.Incoming
import com.xqus.locationr.live.Invite
import com.xqus.locationr.live.LivePosition
import com.xqus.locationr.live.Protocol
import com.xqus.locationr.live.Sent
import com.xqus.locationr.live.Settings
import com.xqus.locationr.live.Share
import com.xqus.locationr.live.VerifyCode
import com.xqus.locationr.live.toBase64Url
import com.xqus.locationr.vault.Friend
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.owntracks.android.services.Recorder

private sealed interface FriendsPage {
  data object Code : FriendsPage

  data object Scan : FriendsPage

  data object RelayStatus : FriendsPage

  data object RelayAddress : FriendsPage

  data class Ask(val invite: Invite) : FriendsPage

  data class One(val id: String, val isChanging: Boolean = false) : FriendsPage

  data class Request(val incoming: Incoming, val isGone: Boolean) : FriendsPage

  data class Remove(val friend: Friend) : FriendsPage

  data class Compare(val id: String, val hasScanned: VerifyCode.Result? = null) : FriendsPage

  data class ScanToCompare(val id: String) : FriendsPage
}

/** The friend to begin with instead of the list, and whether to change how long the user shares. */
internal data class FriendStart(val id: String, val isChanging: Boolean)

@Composable
internal fun FriendsSheet(
    friends: Friends,
    access: LocationAccess,
    start: FriendStart?,
    onShow: (LivePosition) -> Unit,
    onClose: () -> Unit,
) {
  val context = LocalContext.current
  val first = remember { start?.let { FriendsPage.One(it.id, it.isChanging) } }
  val pages = remember { mutableStateListOf<FriendsPage>().apply { if (first != null) add(first) } }
  // From the friend that was opened on the map, back is the map.
  val back: () -> Unit = {
    if (pages.isEmpty() || first != null && pages.singleOrNull() === first) onClose() else pages.removeAt(pages.lastIndex)
  }
  Sheet(back) {
    when (val page = pages.lastOrNull()) {
      null -> FriendList(friends, pages::add, onShow, back)
      FriendsPage.Code -> CodePage(
              friends,
              onScan = { pages += FriendsPage.Scan },
              onRequest = { incoming ->
                pages += FriendsPage.Request(incoming, friends.requests.none { it.friendId == incoming.friendId })
              },
              back,
          )
      FriendsPage.Scan ->
          ScanPage(friends, access, back) {
            pages.clear()
            pages += FriendsPage.Ask(it)
          }
      FriendsPage.RelayStatus -> RelayPage(friends, onChange = { pages += FriendsPage.RelayAddress }, back)
      FriendsPage.RelayAddress ->
          AddressPage(
              stringResource(R.string.relay_address),
              stringResource(R.string.relay_note),
              friends.settings.relay,
              canBeEmpty = false,
              onSave = {
                friends.settings.relay = it
                // Next, the user wants to know whether it works.
                pages.removeAt(pages.lastIndex)
                if (pages.lastOrNull() != FriendsPage.RelayStatus) pages += FriendsPage.RelayStatus
              },
              back,
          )
      is FriendsPage.Ask ->
          AskPage(friends, page.invite, back) { asked ->
            val id = page.invite.publicKey.toBase64Url()
            val request = friends.requests.firstOrNull { it.friendId == id }
            pages.clear()
            when (asked) {
              Circle.Asked.HasAsked -> request?.let { pages += FriendsPage.Request(it, isGone = false) }
              Circle.Asked.BadRelay -> Toast.makeText(context, R.string.relay_too_long, Toast.LENGTH_LONG).show()
              else -> pages += FriendsPage.One(id)
            }
          }
      is FriendsPage.Request ->
          RequestPage(
              friends,
              page.incoming,
              page.isGone,
              onCompare = { pages[pages.lastIndex] = FriendsPage.Compare(it) },
              onRemove = { pages += FriendsPage.Remove(it) },
              back,
          )
      is FriendsPage.Remove -> RemovePage(friends, page.friend, back) { pages.clear() }
      is FriendsPage.Compare ->
          WithFriend(friends, page.id, back) { friend ->
            FingerprintPage(
                friends,
                friend,
                page.hasScanned,
                onScan = { pages += FriendsPage.ScanToCompare(friend.id) },
                onRemove = { pages += FriendsPage.Remove(friend) },
                back,
            )
          }
      is FriendsPage.ScanToCompare ->
          WithFriend(friends, page.id, back) { friend ->
            CompareScanPage(friends, friend, access, back) {
              pages.removeAt(pages.lastIndex)
              pages[pages.lastIndex] = FriendsPage.Compare(friend.id, it)
            }
          }
      is FriendsPage.One ->
          WithFriend(friends, page.id, back) { friend ->
            if (friend.stage == Friend.Stage.Asked) {
              WaitingPage(friends, friend, back)
            } else {
              FriendPage(
                  friends,
                  friend,
                  access,
                  page.isChanging,
                  onShow,
                  onCompare = { pages += FriendsPage.Compare(friend.id) },
                  onRemove = { pages += FriendsPage.Remove(friend) },
                  back,
              )
            }
          }
    }
  }
}

/** If the friendship has ended meanwhile, the list says so. */
@Composable
private fun WithFriend(friends: Friends, id: String, onGone: () -> Unit, content: @Composable (Friend) -> Unit) {
  val friend = friends.all.firstOrNull { it.id == id && !it.isNote }
  if (friend == null) LaunchedEffect(Unit) { onGone() } else content(friend)
}

/** A clock that moves the screen past the end of what is shared. */
@Composable
internal fun rememberNow(): Long {
  val now by
      produceState(System.currentTimeMillis()) {
        while (true) {
          delay(10_000)
          value = System.currentTimeMillis()
        }
      }
  return now
}

@Composable
internal fun until(share: Share): String =
    if (share.until == Share.OPEN_ENDED) stringResource(R.string.until_you_stop)
    else stringResource(R.string.until_time, clock(share.until))

/** "17:20", or "midnight". */
@Composable
internal fun clock(time: Long): String = if (time == midnight()) stringResource(R.string.midnight) else Format.time(time)

@Composable
private fun FriendList(
    friends: Friends,
    onOpen: (FriendsPage) -> Unit,
    onShow: (LivePosition) -> Unit,
    onBack: () -> Unit,
) =
    SubPage(stringResource(R.string.friends), onBack) {
      val now = rememberNow()
      val stored by friends.live.shares.collectAsStateWithLifecycle()
      val shares = stored.filter { !it.isStopped && it.until > now }.associateBy { it.friendId }
      val scope = rememberCoroutineScope()
      Text(stringResource(R.string.friends_intro), style = Kit.body)
      for (note in friends.all.filter { it.isNote }) {
        NoteCard(note) { scope.launch { friends.remove(note) } }
      }
      if (friends.requests.isNotEmpty()) {
        Text(stringResource(R.string.wants_to_be_your_friend), style = Kit.label, color = Kit.inkMuted)
        for (incoming in friends.requests) {
          RequestCard(friends, incoming) {
            // It is not among the requests any more if it was taken back.
            onOpen(FriendsPage.Request(incoming, isGone = friends.requests.none { it.friendId == incoming.friendId }))
          }
        }
      }
      val asked = friends.all.filter { it.stage == Friend.Stage.Asked }
      if (asked.isNotEmpty()) {
        Text(stringResource(R.string.waiting_for_answer), style = Kit.label, color = Kit.inkMuted)
        KitCard {
          asked.forEachIndexed { i, friend ->
            if (i > 0) RowDivider()
            AskedRow(
                friend,
                onOpen = { onOpen(FriendsPage.One(friend.id)) },
                onCancel = { scope.launch { friends.remove(friend) } },
            )
          }
        }
      }
      val all = friends.friends
      if (all.isNotEmpty()) {
        val count = all.count { shares[it.id]?.isLive == true }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Kit.lakeSoft).padding(16.dp, 8.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
          Text(
              if (count == 0) stringResource(if (shares.isEmpty()) R.string.sharing_with_none else R.string.sharing_not_live)
              else pluralStringResource(R.plurals.sharing_with, all.size, count, all.size),
              Modifier.weight(1f).heightIn(min = 32.dp).wrapContentHeight(),
              style = Kit.label,
          )
          if (shares.isNotEmpty()) {
            TextButton({ friends.live.stopAll() }) { Text(stringResource(R.string.stop_all), style = Kit.label) }
          }
        }
        KitCard {
          all.forEachIndexed { i, friend ->
            if (i > 0) RowDivider()
            val position = friends.positionOf(friend)
            FriendRow(
                friend,
                shares[friend.id],
                position?.let { stringResource(R.string.shares_with_you, age(it, friends.now)) }
                    ?: stringResource(R.string.not_sharing),
                onOpen = { onOpen(FriendsPage.One(friend.id)) },
                onShow = position?.let { { onShow(it) } },
                onStop = { friends.live.stop(friend.id) },
            )
          }
        }
        Text(stringResource(R.string.friends_note), style = Kit.caption)
        Text(stringResource(R.string.verified_note), style = Kit.caption)
      }
      if (friends.settings.relay.isEmpty()) {
        Text(stringResource(R.string.friends_no_relay), style = Kit.body)
        PrimaryButton(
            stringResource(R.string.enter_relay),
            { onOpen(FriendsPage.RelayAddress) },
            Modifier.fillMaxWidth(),
        )
        QuietButton(stringResource(R.string.scan_friend), { onOpen(FriendsPage.Scan) }, Modifier.fillMaxWidth())
      } else {
        QuietButton(stringResource(R.string.add_friend), { onOpen(FriendsPage.Code) }, Modifier.fillMaxWidth())
        Column {
          RowDivider()
          val stats = relayStats(friends)
          LinkRow(stringResource(R.string.relay), relayState(stats), relayColor(stats)) {
            onOpen(FriendsPage.RelayStatus)
          }
        }
      }
    }

@Composable
private fun AskedRow(friend: Friend, onOpen: () -> Unit, onCancel: () -> Unit) =
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).heightIn(min = 72.dp).padding(16.dp, 8.dp, 8.dp, 8.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
      Avatar(friend.name)
      Column(Modifier.weight(1f)) {
        Text(friend.name, style = Kit.rowTitle)
        Text(stringResource(R.string.asked, day(friend.since)), style = Kit.caption)
      }
      TextButton(onCancel) { Text(stringResource(R.string.cancel), style = Kit.label) }
    }

/**
 * Turning the switch on opens the friend, because the user must say for how long.
 *
 * @param onShow shows the friend on the map, or null if they are not on it
 */
@Composable
private fun FriendRow(
    friend: Friend,
    share: Share?,
    theirs: String,
    onOpen: () -> Unit,
    onShow: (() -> Unit)?,
    onStop: () -> Unit,
) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Row(
          Modifier.weight(1f)
              .clickable(
                  onClickLabel = onShow?.let { stringResource(R.string.show_on_map) },
                  onClick = onShow ?: onOpen,
              )
              .heightIn(min = 72.dp)
              .padding(16.dp, 8.dp, 0.dp, 8.dp),
          Arrangement.spacedBy(12.dp),
          Alignment.CenterVertically,
      ) {
        Avatar(friend.name)
        Column(Modifier.weight(1f)) {
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(friend.name, Modifier.weight(1f, fill = false), style = Kit.rowTitle)
            if (friend.isVerified) Badge(stringResource(R.string.verified), Tone.Summit)
          }
          val mine =
              when {
                share == null -> stringResource(R.string.cannot_see_you)
                share.isLive -> stringResource(R.string.sees_you, until(share))
                share.sent == null -> stringResource(R.string.sending_once)
                else -> stringResource(R.string.got_position, Format.time(share.sent.at))
              }
          Text(mine, style = Kit.caption, color = if (share == null) Kit.inkMuted else Kit.ink)
          Text(theirs, style = Kit.caption)
          when {
            friend.stage == Friend.Stage.Old -> Text(stringResource(R.string.must_update), style = Kit.caption)
            !friend.isVerified -> Text(stringResource(R.string.not_verified), style = Kit.caption)
          }
        }
      }
      IconButton(onOpen, Modifier.size(48.dp)) {
        Icon(
            painterResource(R.drawable.ic_info),
            stringResource(R.string.open_friend, friend.name),
            Modifier.size(20.dp),
            Kit.inkMuted,
        )
      }
      val isLive = share?.isLive == true
      val label = stringResource(if (isLive) R.string.stop_sharing_with else R.string.share_with_friend, friend.name)
      Box(
          Modifier.toggleable(isLive, role = Role.Switch) { if (isLive) onStop() else onOpen() }
              .semantics { contentDescription = label }
              .padding(4.dp, 12.dp, 16.dp, 12.dp),
      ) {
        LakeSwitch(isLive)
      }
    }

/** The user's own code, for the friend to scan. */
@Composable
private fun CodePage(friends: Friends, onScan: () -> Unit, onRequest: (Incoming) -> Unit, onBack: () -> Unit) =
    SubPage(stringResource(R.string.add_friend), onBack) {
      var name by remember { mutableStateOf(friends.settings.name) }
      // The code is another one once it was used.
      val invite by produceState<Invite?>(null, name, friends.requests.size) { value = friends.invite(name.trim()) }
      LookOften(friends) { lookForRequests() }
      for (incoming in friends.requests) {
        RequestCard(friends, incoming) { onRequest(incoming) }
      }
      Text(stringResource(R.string.your_code_note), style = Kit.body)
      OutlinedTextField(
          name,
          {
            name = it.take(Protocol.MAX_NAME)
            friends.settings.name = name.trim()
          },
          Modifier.fillMaxWidth(),
          label = { Text(stringResource(R.string.your_name), style = Kit.caption) },
          singleLine = true,
      )
      invite?.let { QrCode(it.toString(), stringResource(R.string.your_code)) }
      PrimaryButton(stringResource(R.string.scan_friend), onScan, Modifier.fillMaxWidth())
    }

@Composable
internal fun QrCode(text: String, description: String) {
  val code: BitMatrix =
      remember(text) {
        val hints =
            mapOf(EncodeHintType.MARGIN to 3, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M)
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
      }
  val shape = RoundedCornerShape(20.dp)
  Canvas(
      Modifier.fillMaxWidth()
          .aspectRatio(1f)
          .clip(shape)
          .background(Color.White)
          .border(1.dp, Kit.line, shape)
          .semantics { contentDescription = description },
  ) {
    // Whole pixels, so that no light lines show between the squares.
    val cell = (size.width / code.width).toInt().toFloat()
    val margin = (size.width - cell * code.width) / 2
    for (y in 0 until code.height) {
      for (x in 0 until code.width) {
        if (code[x, y]) drawRect(Color.Black, Offset(margin + x * cell, margin + y * cell), Size(cell, cell))
      }
    }
  }
}

@Composable
private fun ScanPage(friends: Friends, access: LocationAccess, onBack: () -> Unit, onFound: (Invite) -> Unit) =
    SubPage(stringResource(R.string.scan_friend), onBack) {
      val scope = rememberCoroutineScope()
      var hint by remember { mutableStateOf(R.string.scan_friend_hint) }
      var isDone by remember { mutableStateOf(false) }
      WithCamera(access, stringResource(hint)) {
        val shape = RoundedCornerShape(20.dp)
        CodeCamera(Modifier.fillMaxWidth().aspectRatio(1f).clip(shape).border(1.dp, Kit.line, shape)) { text ->
          scope.launch {
            val invite = Invite.parse(text, Settings::isAddress)
            when {
              isDone -> {}
              Invite.isOld(text) -> hint = R.string.old_code
              invite == null -> hint = R.string.not_a_friend
              friends.isMe(invite.publicKey) -> hint = R.string.own_code
              friends.friends.any { it.id == invite.publicKey.toBase64Url() } -> hint = R.string.already_friends
              else -> {
                isDone = true
                onFound(invite)
              }
            }
          }
        }
      }
    }

/** Shows [camera] once it is allowed, and the [hint] under it. */
@Composable
internal fun ColumnScope.WithCamera(access: LocationAccess, hint: String, camera: @Composable () -> Unit) {
  val context = LocalContext.current
  var hasCamera by remember { mutableStateOf(context.hasCameraPermission()) }
  var wasDenied by remember { mutableStateOf(false) }
  val ask =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasCamera = it
        wasDenied = !it
      }
  LaunchedEffect(Unit) { if (!hasCamera) ask.launch(Manifest.permission.CAMERA) }
  if (hasCamera) camera()
  Text(if (!hasCamera && wasDenied) stringResource(R.string.camera_denied) else hint, style = Kit.body)
  if (!hasCamera) {
    PrimaryButton(
        stringResource(if (wasDenied) R.string.open_settings else R.string.allow_camera),
        { if (wasDenied) access.openAppSettings() else ask.launch(Manifest.permission.CAMERA) },
        Modifier.fillMaxWidth(),
    )
  }
}

@Composable
private fun SentCard(friend: Friend, sent: Sent, onTakeBack: () -> Unit, onDone: (() -> Unit)? = null) =
    ShareCard {
      Badge(stringResource(R.string.sent), Tone.Summit, R.drawable.ic_check)
      Text(
          stringResource(R.string.friend_got_position, friend.name, Format.time(sent.fix.measuredAt)),
          style = Kit.rowTitle,
      )
      Text(stringResource(R.string.once_shown, friend.name), style = Kit.caption)
      if (onDone != null) QuietButton(stringResource(R.string.done), onDone, Modifier.fillMaxWidth())
      TextButton(onTakeBack, Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.take_back), style = Kit.label, color = Kit.danger)
      }
    }

@Composable
private fun FriendPage(
    friends: Friends,
    friend: Friend,
    access: LocationAccess,
    startsChanging: Boolean,
    onShow: (LivePosition) -> Unit,
    onCompare: () -> Unit,
    onRemove: () -> Unit,
    onBack: () -> Unit,
) =
    SubPage(friend.name, onBack) {
      val context = LocalContext.current
      val scope = rememberCoroutineScope()
      val now = rememberNow()
      val shares by friends.live.shares.collectAsStateWithLifecycle()
      val isReachable by friends.live.isReachable.collectAsStateWithLifecycle()
      val share = shares.firstOrNull { it.friendId == friend.id && !it.isStopped && it.until > now }
      val state by friends.live.state.collectAsStateWithLifecycle()
      /** Android has lost the keys for sending. */
      val isBroken = friend.stage == Friend.Stage.Friend && state.lines.none { it.friendId == friend.id }
      var isChanging by remember { mutableStateOf(startsChanging) }
      /** Right after sending there is only a receipt. Later the user can also share again. */
      val openedAt = rememberSaveable { System.currentTimeMillis() }
      var seenReceipt by rememberSaveable { mutableLongStateOf(0) }

      /** At once with the last known position, and again when the phone has found itself. */
      fun findPosition() = scope.launch { context.currentPosition()?.let { friends.live.onPosition(it) } }

      ShareCard {
        val position = friends.positionOf(friend)
        if (position == null) {
          Text(stringResource(R.string.friend_not_seen, friend.name), style = Kit.body)
        } else {
          val seen =
              when {
                position.isOnce -> stringResource(R.string.friend_sent_once, friend.name)
                position.isOpenEnded -> stringResource(R.string.friend_shares, friend.name)
                else -> stringResource(R.string.friend_shares_until, friend.name, clock(position.endsAt))
              }
          Text(seen, style = Kit.rowTitle)
          Text(stringResource(R.string.friend_seen, age(position, friends.now)), style = Kit.caption)
          QuietButton(stringResource(R.string.show_on_map), { onShow(position) }, Modifier.fillMaxWidth())
        }
      }

      when {
        isBroken -> ShareCard { Text(stringResource(R.string.keys_lost, friend.name), style = Kit.body) }
        share != null && share.isLive && !isChanging ->
            ShareCard {
              Badge(stringResource(R.string.sharing_encrypted), Tone.Lake, R.drawable.ic_lock)
              Text(stringResource(R.string.friend_sees_you, friend.name, until(share)), style = Kit.rowTitle)
              if (!isReachable) Text(stringResource(R.string.relay_unreachable), style = Kit.body, color = Kit.danger)
              PrimaryButton(
                  stringResource(R.string.stop_sharing_with, friend.name),
                  { friends.live.stop(friend.id) },
                  Modifier.fillMaxWidth(),
              )
              QuietButton(stringResource(R.string.change_time), { isChanging = true }, Modifier.fillMaxWidth())
              Text(stringResource(R.string.sharing_note), style = Kit.caption)
            }
        share != null && share.isOnce && share.sent == null ->
            ShareCard {
              Text(stringResource(R.string.sending_once), style = Kit.rowTitle)
              if (!isReachable) Text(stringResource(R.string.relay_unreachable), style = Kit.body, color = Kit.danger)
              QuietButton(stringResource(R.string.cancel), { friends.live.stop(friend.id) }, Modifier.fillMaxWidth())
            }
        share?.sent != null && share.isOnce && share.sent.at > max(openedAt, seenReceipt) ->
            SentCard(friend, share.sent, onTakeBack = { friends.live.stop(friend.id) }) {
              seenReceipt = share.sent.at
            }
        else -> {
          var length by remember { mutableStateOf(ShareLength.Hour) }
          if (share?.sent != null && share.isOnce) {
            SentCard(friend, share.sent, onTakeBack = { friends.live.stop(friend.id) })
          }
          ShareCard {
            Text(stringResource(R.string.share_with, friend.name), style = Kit.rowTitle)
            Text(stringResource(R.string.for_how_long), style = Kit.label)
            ShareLengths(length) { length = it }
            if (isChanging && share != null) {
              PrimaryButton(
                  stringResource(R.string.save),
                  {
                    friends.live.extend(friend.id, length.end())
                    isChanging = false
                  },
                  Modifier.fillMaxWidth(),
              )
              QuietButton(stringResource(R.string.cancel), { isChanging = false }, Modifier.fillMaxWidth())
            } else {
              PrimaryButton(
                  stringResource(R.string.start_sharing),
                  {
                    access.use {
                      if (!Recorder.recording.value) Recorder.start(context)
                      scope.launch {
                        friends.share(friend, length.end())
                        isChanging = false
                        findPosition()
                      }
                    }
                  },
                  Modifier.fillMaxWidth(),
              )
              Text(stringResource(R.string.share_note), style = Kit.caption)
              RowDivider()
              QuietButton(
                  stringResource(R.string.share_once),
                  {
                    access.use {
                      scope.launch {
                        // One position only, so it must be a fresh one.
                        val position = context.currentPosition()
                        if (position == null) {
                          Toast.makeText(context, R.string.no_position, Toast.LENGTH_LONG).show()
                        } else {
                          friends.live.onPosition(position)
                          friends.shareOnce(friend)
                        }
                      }
                    }
                  },
                  Modifier.fillMaxWidth(),
              )
              Text(stringResource(R.string.share_once_note, friend.name), style = Kit.caption)
            }
          }
        }
      }

      if (friend.stage == Friend.Stage.Old) {
        Text(stringResource(R.string.must_update_body, friend.name), style = Kit.caption)
      } else {
        LinkRow(
            stringResource(R.string.fingerprint),
            stringResource(if (friend.isVerified) R.string.verified else R.string.not_compared),
            onClick = onCompare,
        )
      }
      TextButton(onRemove, Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.remove_friend), style = Kit.label, color = Kit.danger)
      }
    }

@Composable
internal fun ShareCard(line: Color = Kit.line, content: @Composable ColumnScope.() -> Unit) = KitCard(line = line) {
  Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(12.dp), content = content)
}

private enum class ShareLength(@param:StringRes val label: Int) {
  Hour(R.string.share_hour),
  Hours(R.string.share_hours),
  Midnight(R.string.share_midnight),
  Open(R.string.share_open);

  fun end(): Long =
      when (this) {
        Hour -> System.currentTimeMillis() + HOUR
        Hours -> System.currentTimeMillis() + 4 * HOUR
        Midnight -> midnight()
        Open -> Share.OPEN_ENDED
      }
}

@Composable
private fun ShareLengths(selected: ShareLength, onSelect: (ShareLength) -> Unit) =
    Column(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) {
      for (pair in ShareLength.entries.chunked(2)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
          for (length in pair) {
            val isSelected = length == selected
            Box(
                Modifier.weight(1f)
                    .clip(CircleShape)
                    .background(if (isSelected) Kit.ink else Kit.surfaceRaised)
                    .border(1.dp, if (isSelected) Kit.ink else Kit.lineStrong, CircleShape)
                    .selectable(isSelected, role = Role.RadioButton) { onSelect(length) }
                    .heightIn(min = 48.dp)
                    .padding(8.dp),
                Alignment.Center,
            ) {
              Text(
                  stringResource(length.label),
                  style = Kit.label,
                  color = if (isSelected) Kit.surface else Kit.ink,
              )
            }
          }
        }
      }
    }

private const val HOUR = 60 * 60 * 1000L

internal fun midnight(): Long =
    LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
