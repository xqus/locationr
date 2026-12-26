package com.xqus.locationr.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
import com.xqus.locationr.live.toBase64Url
import com.xqus.locationr.vault.Friend
import java.time.LocalDate
import java.time.ZoneId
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

@Composable
private fun FriendList(friends: Friends, onOpen: (FriendsPage) -> Unit, onBack: () -> Unit) =
    SubPage(stringResource(R.string.friends), onBack) {
      val shares by friends.live.shares.collectAsStateWithLifecycle()
      Text(stringResource(R.string.friends_intro), style = Kit.body)
      if (friends.all.isNotEmpty()) {
        KitCard {
          friends.all.forEachIndexed { i, friend ->
            if (i > 0) RowDivider()
            val until = shares.firstOrNull { it.friendId == friend.id && !it.isStopped }?.until
            val position = friends.positionOf(friend)
            val status =
                listOfNotNull(
                    until?.let { stringResource(R.string.sees_you_until, Format.time(it)) },
                    position?.let { stringResource(R.string.shares_with_you, age(it, friends.now)) },
                )
            PlaceRow(
                friend.name,
                R.drawable.ic_friends,
                Tone.Lake,
                status.joinToString(" · ").ifEmpty { stringResource(R.string.not_sharing) },
                isReached = status.isNotEmpty(),
                onClick = { onOpen(FriendsPage.One(friend.id)) },
            )
          }
        }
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
        PrimaryButton(stringResource(R.string.add_friend), { onOpen(FriendsPage.Code) }, Modifier.fillMaxWidth())
        Column {
          RowDivider()
          val stats = relayStats(friends)
          LinkRow(stringResource(R.string.relay), relayState(stats), relayColor(stats)) {
            onOpen(FriendsPage.RelayStatus)
          }
        }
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
      val shares by friends.live.shares.collectAsStateWithLifecycle()
      val isReachable by friends.live.isReachable.collectAsStateWithLifecycle()
      val share = shares.firstOrNull { it.friendId == friend.id && !it.isStopped }
      var confirmRemove by remember { mutableStateOf(false) }

      val position = friends.positionOf(friend)
      if (position == null) {
        Text(stringResource(R.string.friend_not_seen, friend.name), style = Kit.body)
      } else {
        Text(
            stringResource(R.string.friend_seen, friend.name, Format.time(position.endsAt), age(position, friends.now)),
            style = Kit.body,
        )
        PrimaryButton(stringResource(R.string.show_on_map), { onShow(position) }, Modifier.fillMaxWidth())
      }

      KitCard {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
          if (share != null) {
            Text(stringResource(R.string.sees_you_until, Format.time(share.until)), style = Kit.rowTitle)
            if (!isReachable) Text(stringResource(R.string.relay_unreachable), style = Kit.body, color = Kit.danger)
            PrimaryButton(stringResource(R.string.stop_sharing), { friends.live.stop(friend.id) }, Modifier.fillMaxWidth())
          } else {
            Text(stringResource(R.string.share_with, friend.name), style = Kit.rowTitle)
            Text(stringResource(R.string.share_note), style = Kit.caption)
            fun begin(until: Long) =
                access.use {
                  if (!Recorder.recording.value) Recorder.start(context)
                  scope.launch {
                    // At once with the last known position, and again when the phone has found itself.
                    friends.share(friend, until, null)
                    context.currentPosition()?.let { friends.live.onPosition(it) }
                  }
                }
            QuietButton(
                stringResource(R.string.share_hour),
                { begin(System.currentTimeMillis() + HOUR) },
                Modifier.fillMaxWidth(),
            )
            QuietButton(
                stringResource(R.string.share_hours),
                { begin(System.currentTimeMillis() + 4 * HOUR) },
                Modifier.fillMaxWidth(),
            )
            QuietButton(stringResource(R.string.share_midnight), { begin(midnight()) }, Modifier.fillMaxWidth())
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

private const val HOUR = 60 * 60 * 1000L

private fun midnight(): Long =
    LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
