package com.xqus.locationr.ui

import android.text.format.Formatter
import androidx.activity.compose.LocalActivity
import androidx.annotation.PluralsRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xqus.locationr.LocationrApp
import com.xqus.locationr.MainActivity
import com.xqus.locationr.R
import com.xqus.locationr.export.Exports
import com.xqus.locationr.export.Exports.Making
import com.xqus.locationr.export.Exports.Restoring
import com.xqus.locationr.export.Exports.Saving
import com.xqus.locationr.export.Period
import com.xqus.locationr.vault.Backup
import com.xqus.locationr.vault.BackupException.Reason

@Composable
internal fun lastBackup(): String {
  val time = (LocalContext.current.applicationContext as LocationrApp).settings.lastBackup
  return if (time == 0L) stringResource(R.string.last_backup_never)
  else stringResource(R.string.last_backup, Format.date(time))
}

@Composable
fun ExportPage(onBackup: () -> Unit, onGpx: () -> Unit, onRestore: () -> Unit, onBack: () -> Unit) =
    SubPage(stringResource(R.string.export), onBack) {
      val app = LocalContext.current.applicationContext as LocationrApp
      // What an earlier visit left behind is not about this one.
      LaunchedEffect(Unit) { app.exports.reset() }
      Text(stringResource(R.string.export_intro), style = Kit.body, color = Kit.inkMuted)
      ExportCard(
          stringResource(R.string.backup),
          stringResource(R.string.backup_body),
          lastBackup(),
      ) {
        PrimaryButton(stringResource(R.string.make_backup), onBackup, Modifier.fillMaxWidth())
      }
      ExportCard(
          stringResource(R.string.gpx),
          stringResource(R.string.gpx_body),
          stringResource(R.string.gpx_not_locked),
      ) {
        QuietButton(stringResource(R.string.export_gpx), onGpx, Modifier.fillMaxWidth())
      }
      Column {
        HorizontalDivider(color = Kit.line)
        LinkRow(stringResource(R.string.restore_backup), stringResource(R.string.restore_backup_hint), onClick = onRestore)
      }
    }

@Composable
private fun ExportCard(title: String, body: String, note: String, button: @Composable () -> Unit) = KitCard {
  Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(title, style = Kit.rowTitle)
      Text(body, style = Kit.body, color = Kit.inkMuted)
    }
    button()
    Text(note, style = Kit.caption)
  }
}

@Composable
fun MakeBackupPage(onReady: () -> Unit, onBack: () -> Unit) =
    SubPage(stringResource(R.string.make_backup), onBack) {
      val exports = exports()
      val making by exports.making.collectAsStateWithLifecycle()
      var password by remember { mutableStateOf("") }
      var again by remember { mutableStateOf("") }
      var isShown by remember { mutableStateOf(false) }
      /** The user has pressed the button, so what is wrong is said from now on. */
      var isTried by remember { mutableStateOf(false) }
      val isShort = password.length < Backup.MIN_PASSWORD
      val isOther = password != again
      LaunchedEffect(making) { if (making is Making.Ready) onReady() }

      Text(stringResource(R.string.backup_holds), style = Kit.body, color = Kit.inkMuted)
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PasswordField(
            stringResource(R.string.password),
            password,
            { password = it },
            isShown,
            onShow = { isShown = it },
            note = stringResource(R.string.password_least, Backup.MIN_PASSWORD),
            isWrong = isTried && isShort,
        )
        PasswordField(
            stringResource(R.string.password_again),
            again,
            { again = it },
            isShown,
            note = if (isTried && !isShort && isOther) stringResource(R.string.passwords_differ) else null,
            isWrong = isTried && !isShort && isOther,
        )
      }
      NoteBox(Kit.summitSoft, Kit.summit) { Text(stringResource(R.string.password_warning), style = Kit.body) }
      Text(stringResource(R.string.backup_friends), style = Kit.body, color = Kit.inkMuted)
      MakeButton(making) {
        isTried = true
        if (!isShort && !isOther) exports.makeBackup(password)
      }
    }

@Composable
fun MakeGpxPage(onReady: () -> Unit, onBack: () -> Unit) =
    SubPage(stringResource(R.string.export_gpx), onBack) {
      val exports = exports()
      val making by exports.making.collectAsStateWithLifecycle()
      var period by remember { mutableStateOf(Period.Year) }
      var hidePrivate by remember { mutableStateOf(true) }
      LaunchedEffect(making) { if (making is Making.Ready) onReady() }

      Segmented(
          listOf(
              Period.Month to stringResource(R.string.this_month),
              Period.Year to stringResource(R.string.this_year),
              Period.Everything to stringResource(R.string.everything),
          ),
          period,
      ) {
        period = it
      }
      KitCard {
        Row(
            Modifier.fillMaxWidth()
                .toggleable(hidePrivate, role = Role.Switch, onValueChange = { hidePrivate = it })
                .padding(16.dp, 12.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
          Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.leave_out_private), style = Kit.label)
            Text(stringResource(R.string.leave_out_private_hint), style = Kit.caption)
          }
          LakeSwitch(hidePrivate)
        }
      }
      NoteBox(Kit.summitSoft, Kit.summit) { Text(stringResource(R.string.gpx_warning), style = Kit.body) }
      MakeButton(making) { exports.makeGpx(period, hidePrivate) }
    }

@Composable
private fun MakeButton(making: Making, onMake: () -> Unit) {
  val isWorking = making == Making.Working
  val problem =
      when (making) {
        Making.Failed -> R.string.file_failed
        Making.Nothing -> R.string.gpx_nothing
        else -> null
      }
  if (problem != null) Problem(stringResource(problem))
  PrimaryButton(
      stringResource(if (isWorking) R.string.making_file else R.string.make_file),
      onMake,
      Modifier.fillMaxWidth(),
      enabled = !isWorking,
  )
}

@Composable
fun ReadyPage(onBack: () -> Unit) =
    SubPage(stringResource(R.string.file_ready), onBack) {
      val exports = exports()
      val context = LocalContext.current
      val activity = LocalActivity.current as MainActivity
      val making by exports.making.collectAsStateWithLifecycle()
      val saving by exports.saving.collectAsStateWithLifecycle()
      var hasNoFileApp by remember { mutableStateOf(false) }
      val ready = making as? Making.Ready ?: return@SubPage
      val size = Formatter.formatShortFileSize(context, ready.size)
      KitCard {
        Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
          Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Kit.trailSoft), Alignment.Center) {
            Icon(
                painterResource(if (ready.isBackup) R.drawable.ic_lock else R.drawable.ic_route),
                null,
                Modifier.size(20.dp),
                Kit.trail,
            )
          }
          Column {
            Text(ready.name, style = Kit.data)
            Text(stringResource(if (ready.isBackup) R.string.file_locked else R.string.file_open, size), style = Kit.caption)
          }
        }
      }
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PrimaryButton(
            stringResource(R.string.share),
            { activity.startActivity(exports.shareIntent(ready)) },
            Modifier.fillMaxWidth(),
        )
        QuietButton(
            stringResource(if (saving == Saving.Working) R.string.saving else R.string.save_to_phone),
            { hasNoFileApp = !activity.askWhereToSave(ready.name) },
            Modifier.fillMaxWidth(),
            enabled = saving != Saving.Working,
        )
      }
      when {
        hasNoFileApp -> Problem(stringResource(R.string.no_file_app))
        saving == Saving.Done -> Success { Text(stringResource(R.string.file_saved), style = Kit.label) }
        saving == Saving.Failed -> Problem(stringResource(R.string.file_not_saved))
      }
      Text(stringResource(R.string.share_file_note), style = Kit.body, color = Kit.inkMuted)
    }

@Composable
fun RestorePage(onBack: () -> Unit) =
    SubPage(stringResource(R.string.restore_backup), onBack) {
      val exports = exports()
      val context = LocalContext.current
      val activity = LocalActivity.current as MainActivity
      val picked by exports.picked.collectAsStateWithLifecycle()
      val restoring by exports.restoring.collectAsStateWithLifecycle()
      var password by remember(picked) { mutableStateOf("") }
      var isShown by remember { mutableStateOf(false) }
      var hasNoFileApp by remember { mutableStateOf(false) }
      val isWorking = restoring == Restoring.Working
      val choose = { hasNoFileApp = !activity.askForBackup() }

      val file = picked
      if (file == null) {
        Text(stringResource(R.string.restore_intro), style = Kit.body, color = Kit.inkMuted)
        PrimaryButton(stringResource(R.string.choose_file), choose, Modifier.fillMaxWidth())
        if (hasNoFileApp) Problem(stringResource(R.string.no_file_app))
        return@SubPage
      }
      KitCard {
        Row(Modifier.padding(16.dp, 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
          Column(Modifier.weight(1f)) {
            Text(file.name, style = Kit.data)
            if (file.size != null) Text(Formatter.formatShortFileSize(context, file.size), style = Kit.caption)
          }
          TextButton(choose, enabled = !isWorking) {
            Text(stringResource(R.string.change), style = Kit.label, color = Kit.trail)
          }
        }
      }
      PasswordField(
          stringResource(R.string.file_password),
          password,
          { password = it },
          isShown,
          onShow = { isShown = it },
      )
      PrimaryButton(
          stringResource(if (isWorking) R.string.restoring else R.string.restore),
          { exports.restore(file, password) },
          Modifier.fillMaxWidth(),
          enabled = !isWorking && password.isNotEmpty(),
      )
      when (val state = restoring) {
        Restoring.Idle,
        Restoring.Working -> {}
        Restoring.Failed -> Problem(stringResource(R.string.restore_failed))
        is Restoring.Refused -> Problem(stringResource(state.reason.text))
        is Restoring.Done ->
            Success {
              Text(
                  stringResource(
                      R.string.restored,
                      counted(R.plurals.positions, state.positions),
                      counted(R.plurals.posts, state.posts),
                      counted(R.plurals.zones_count, state.zones),
                  ),
                  style = Kit.label,
              )
              if (state.hasLists) Text(stringResource(R.string.restored_lists), style = Kit.caption)
              Text(
                  if (state.skipped == 0) stringResource(R.string.restored_none_skipped)
                  else stringResource(R.string.restored_skipped, Format.count(state.skipped)),
                  style = Kit.caption,
              )
            }
      }
    }

private val Reason.text
  get() =
      when (this) {
        Reason.NotABackup -> R.string.not_a_backup
        Reason.TooNew -> R.string.backup_too_new
        Reason.WrongPassword -> R.string.wrong_password
        Reason.Damaged -> R.string.backup_damaged
      }

@Composable private fun exports(): Exports = (LocalContext.current.applicationContext as LocationrApp).exports

@Composable
private fun counted(@PluralsRes text: Int, count: Int) = pluralStringResource(text, count, Format.count(count))

/** @param onShow shows a button to see what was typed */
@Composable
private fun PasswordField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    isShown: Boolean,
    onShow: ((Boolean) -> Unit)? = null,
    note: String? = null,
    isWrong: Boolean = false,
) =
    OutlinedTextField(
        value,
        onChange,
        Modifier.fillMaxWidth(),
        label = { Text(label, style = Kit.caption) },
        trailingIcon =
            onShow?.let {
              {
                TextButton({ it(!isShown) }) {
                  Text(stringResource(if (isShown) R.string.hide else R.string.show), style = Kit.label, color = Kit.trail)
                }
              }
            },
        supportingText =
            note?.let { { Text(it, style = Kit.caption, color = if (isWrong) Kit.danger else Kit.inkMuted) } },
        isError = isWrong,
        visualTransformation = if (isShown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        singleLine = true,
    )

@Composable
private fun NoteBox(soft: Color, line: Color, content: @Composable ColumnScope.() -> Unit) {
  val shape = RoundedCornerShape(12.dp)
  Column(
      Modifier.fillMaxWidth()
          .clip(shape)
          .background(soft)
          .border(1.dp, line, shape)
          .padding(16.dp, 12.dp),
      Arrangement.spacedBy(2.dp),
      content = content,
  )
}

/** Read aloud when it appears, because it answers a press further up. */
@Composable
private fun Success(content: @Composable ColumnScope.() -> Unit) =
    Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { NoteBox(Kit.trailSoft, Kit.trail, content) }

@Composable
private fun Problem(text: String) =
    Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = Kit.body, color = Kit.danger)
