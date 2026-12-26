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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import com.xqus.locationr.live.Invite
import com.xqus.locationr.live.LivePosition
import com.xqus.locationr.live.Protocol
import com.xqus.locationr.live.Settings
import com.xqus.locationr.live.Sent
import com.xqus.locationr.live.Share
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

  data class New(val invite: Invite) : FriendsPage

  data class One(val id: String) : FriendsPage
}

@Composable
fun FriendsSheet(friends: Friends, access: LocationAccess, onShow: (LivePosition) -> Unit, onClose: () -> Unit) {
  val scope = rememberCoroutineScope()
  val pages = remember { mutableStateListOf<FriendsPage>() }
  val back: () -> Unit = { if (pages.isEmpty()) onClose() else pages.removeAt(pages.lastIndex) }
  Sheet(back) {
    when (val page = pages.lastOrNull()) {
      null -> FriendList(friends, pages::add, back)
      FriendsPage.Code -> CodePage(friends, onScan = { pages += FriendsPage.Scan }, back)
      FriendsPage.Scan ->
          ScanPage(friends, access, back) {
            pages.clear()
            pages += FriendsPage.New(it)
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
      is FriendsPage.New ->
          NewFriendPage(friends, page.invite, back) { friend ->
            scope.launch {
              if (friends.settings.relay.isEmpty()) friends.settings.relay = friend.relay
              friends.save(friend)
              pages.clear()
              pages += FriendsPage.One(friend.id)
            }
          }
      is FriendsPage.One ->
          friends.all
              .firstOrNull { it.id == page.id }
              ?.let { friend ->
                FriendPage(
                    friends,
                    friend,
                    access,
                    onShow,
                    onRemove = {
                      back()
                      scope.launch { friends.remove(friend) }
                    },
                    back,
                )
              }
    }
  }
}

/** A clock that moves the screen past the end of what is shared. */
@Composable
private fun rememberNow(): Long {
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
private fun until(share: Share): String =
    if (share.until == Share.OPEN_ENDED) stringResource(R.string.until_you_stop)
    else stringResource(R.string.until_time, clock(share.until))

/** "17:20", or "midnight". */
@Composable
private fun clock(time: Long): String = if (time == midnight()) stringResource(R.string.midnight) else Format.time(time)

@Composable
private fun FriendList(friends: Friends, onOpen: (FriendsPage) -> Unit, onBack: () -> Unit) =
    SubPage(stringResource(R.string.friends), onBack) {
      val now = rememberNow()
      val stored by friends.live.shares.collectAsStateWithLifecycle()
      val shares = stored.filter { !it.isStopped && it.until > now }.associateBy { it.friendId }
      Text(stringResource(R.string.friends_intro), style = Kit.body)
      if (friends.all.isNotEmpty()) {
        val count = friends.all.count { shares[it.id]?.isLive == true }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Kit.lakeSoft).padding(16.dp, 8.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
          Text(
              if (count == 0) stringResource(if (shares.isEmpty()) R.string.sharing_with_none else R.string.sharing_not_live)
              else pluralStringResource(R.plurals.sharing_with, friends.all.size, count, friends.all.size),
              Modifier.weight(1f).heightIn(min = 32.dp).wrapContentHeight(),
              style = Kit.label,
          )
          if (shares.isNotEmpty()) {
            TextButton({ friends.live.stopAll() }) { Text(stringResource(R.string.stop_all), style = Kit.label) }
          }
        }
        KitCard {
          friends.all.forEachIndexed { i, friend ->
            if (i > 0) RowDivider()
            FriendRow(
                friend,
                shares[friend.id],
                friends.positionOf(friend)?.let { stringResource(R.string.shares_with_you, age(it, friends.now)) }
                    ?: stringResource(R.string.not_sharing),
                onOpen = { onOpen(FriendsPage.One(friend.id)) },
                onStop = { friends.live.stop(friend.id) },
            )
          }
        }
        Text(stringResource(R.string.friends_note), style = Kit.caption)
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

/** Turning the switch on opens the friend, because the user must say for how long. */
@Composable
private fun FriendRow(friend: Friend, share: Share?, theirs: String, onOpen: () -> Unit, onStop: () -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Row(
          Modifier.weight(1f).clickable(onClick = onOpen).heightIn(min = 72.dp).padding(16.dp, 8.dp, 8.dp, 8.dp),
          Arrangement.spacedBy(12.dp),
          Alignment.CenterVertically,
      ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Kit.voyageSoft), Alignment.Center) {
          Text(friend.name.take(1).uppercase(), Modifier.clearAndSetSemantics {}, style = Kit.rowTitle)
        }
        Column(Modifier.weight(1f)) {
          Text(friend.name, style = Kit.rowTitle)
          val mine =
              when {
                share == null -> stringResource(R.string.cannot_see_you)
                share.isLive -> stringResource(R.string.sees_you, until(share))
                share.sent == null -> stringResource(R.string.sending_once)
                else -> stringResource(R.string.got_position, Format.time(share.sent.at))
              }
          Text(mine, style = Kit.caption, color = if (share == null) Kit.inkMuted else Kit.ink)
          Text(theirs, style = Kit.caption)
        }
      }
      val isLive = share?.isLive == true
      val label = stringResource(if (isLive) R.string.stop_sharing_with else R.string.share_with_friend, friend.name)
      Box(
          Modifier.toggleable(isLive, role = Role.Switch) { if (isLive) onStop() else onOpen() }
              .semantics { contentDescription = label }
              .padding(8.dp, 12.dp, 16.dp, 12.dp),
      ) {
        LakeSwitch(isLive)
      }
    }

/** The user's own code, for the friend to scan. */
@Composable
private fun CodePage(friends: Friends, onScan: () -> Unit, onBack: () -> Unit) =
    SubPage(stringResource(R.string.add_friend), onBack) {
      var name by remember { mutableStateOf(friends.settings.name) }
      val invite by produceState<Invite?>(null, name) { value = friends.invite(name.trim()) }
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
private fun QrCode(text: String, description: String) {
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
      val context = LocalContext.current
      val scope = rememberCoroutineScope()
      var hasCamera by remember { mutableStateOf(context.hasCameraPermission()) }
      var wasDenied by remember { mutableStateOf(false) }
      var hint by remember { mutableStateOf(R.string.scan_friend_hint) }
      var isDone by remember { mutableStateOf(false) }
      val ask =
          rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            hasCamera = it
            wasDenied = !it
          }
      LaunchedEffect(Unit) { if (!hasCamera) ask.launch(Manifest.permission.CAMERA) }
      if (hasCamera) {
        val shape = RoundedCornerShape(20.dp)
        CodeCamera(Modifier.fillMaxWidth().aspectRatio(1f).clip(shape).border(1.dp, Kit.line, shape)) { text ->
          scope.launch {
            val invite = Invite.parse(text, Settings::isAddress)
            val isOwn = invite != null && friends.invite("")?.publicKey.contentEquals(invite.publicKey)
            when {
              isDone -> {}
              invite == null -> hint = R.string.not_a_friend
              isOwn -> hint = R.string.own_code
              else -> {
                isDone = true
                onFound(invite)
              }
            }
          }
        }
        Text(stringResource(hint), style = Kit.body)
      } else {
        Text(stringResource(if (wasDenied) R.string.camera_denied else R.string.scan_friend_hint), style = Kit.body)
        PrimaryButton(
            stringResource(if (wasDenied) R.string.open_settings else R.string.allow_camera),
            { if (wasDenied) access.openAppSettings() else ask.launch(Manifest.permission.CAMERA) },
            Modifier.fillMaxWidth(),
        )
      }
    }

@Composable
private fun NewFriendPage(friends: Friends, invite: Invite, onBack: () -> Unit, onSave: (Friend) -> Unit) =
    SubPage(stringResource(R.string.add_friend), onBack) {
      val known = friends.all.firstOrNull { it.id == invite.publicKey.toBase64Url() }
      var name by remember { mutableStateOf(known?.name ?: invite.name) }
      OutlinedTextField(
          name,
          { name = it.take(Protocol.MAX_NAME) },
          Modifier.fillMaxWidth(),
          label = { Text(stringResource(R.string.name), style = Kit.caption) },
          singleLine = true,
      )
      Text(stringResource(R.string.uses_relay, invite.relay), style = Kit.caption)
      if (friends.settings.relay.isEmpty()) Text(stringResource(R.string.adopts_relay), style = Kit.body)
      PrimaryButton(
          stringResource(R.string.save_friend),
          { onSave(Friend(name.trim(), invite.relay, invite.publicKey)) },
          Modifier.fillMaxWidth(),
          enabled = name.isNotBlank(),
      )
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
    onShow: (LivePosition) -> Unit,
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
      var confirmRemove by remember { mutableStateOf(false) }
      var isChanging by remember { mutableStateOf(false) }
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

      TextButton({ confirmRemove = true }, Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.remove_friend), style = Kit.label, color = Kit.danger)
      }
      if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.remove_friend), style = Kit.title) },
            text = { Text(stringResource(R.string.remove_friend_body), style = Kit.body) },
            confirmButton = {
              TextButton(onRemove) {
                Text(stringResource(R.string.remove_friend), style = Kit.label, color = Kit.danger)
              }
            },
            dismissButton = {
              TextButton({ confirmRemove = false }) { Text(stringResource(R.string.cancel), style = Kit.label) }
            },
        )
      }
    }

@Composable
private fun ShareCard(content: @Composable ColumnScope.() -> Unit) = KitCard {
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

private fun midnight(): Long =
    LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
