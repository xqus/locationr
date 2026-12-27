package com.xqus.locationr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xqus.locationr.R
import org.owntracks.android.services.MonitoringMode
import org.owntracks.android.services.Recorder

private enum class Mode(val icon: Int, val title: Int, val hint: Int, val monitoring: MonitoringMode?) {
  Move(R.drawable.ic_mode_move, R.string.mode_move, R.string.mode_move_hint, MonitoringMode.Move),
  Everyday(R.drawable.ic_mode_everyday, R.string.mode_everyday, R.string.mode_everyday_hint, MonitoringMode.Everyday),
  Significant(
      R.drawable.ic_mode_significant,
      R.string.mode_significant,
      R.string.mode_significant_hint,
      MonitoringMode.Significant,
  ),
  Manual(R.drawable.ic_mode_manual, R.string.mode_manual, R.string.mode_manual_hint, MonitoringMode.Manual),
  Paused(R.drawable.ic_mode_paused, R.string.mode_paused, R.string.mode_paused_hint, null),
}

/** A small button whose icon is the recording mode. A tap offers the others. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModeButton(access: LocationAccess) {
  val context = LocalContext.current
  val recording by Recorder.recording.collectAsStateWithLifecycle()
  val monitoring by Recorder.mode.collectAsStateWithLifecycle()
  val current = Mode.entries.first { it.monitoring == monitoring.takeIf { recording } }
  var isOpen by remember { mutableStateOf(false) }

  RoundButton(current.icon, stringResource(R.string.mode_button, stringResource(current.title))) {
    isOpen = true
  }
  if (!isOpen) return

  ModalBottomSheet(
      onDismissRequest = { isOpen = false },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      containerColor = Kit.surfaceRaised,
  ) {
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp).navigationBarsPadding().selectableGroup(),
    ) {
      Text(stringResource(R.string.mode_title), Modifier.padding(20.dp, 0.dp, 20.dp, 8.dp), style = Kit.title)
      if (current == Mode.Manual) {
        val onRecord = {
          isOpen = false
          access.use { Recorder.recordOnce() }
        }
        PrimaryButton(stringResource(R.string.record_now), onRecord, Modifier.fillMaxWidth().padding(20.dp, 0.dp, 20.dp, 8.dp))
      }
      for (mode in Mode.entries) {
        val isSelected = mode == current
        Row(
            Modifier.fillMaxWidth()
                .selectable(isSelected, role = Role.RadioButton) {
                  isOpen = false
                  when {
                    isSelected -> {}
                    mode.monitoring == null -> Recorder.stop(context)
                    else ->
                        access.use {
                          Recorder.setMode(context, mode.monitoring)
                          if (!Recorder.recording.value) Recorder.start(context)
                        }
                  }
                }
                .heightIn(min = 72.dp)
                .padding(20.dp, 10.dp),
            Arrangement.spacedBy(16.dp),
            Alignment.CenterVertically,
        ) {
          Box(
              Modifier.size(44.dp)
                  .clip(CircleShape)
                  .background(if (isSelected) Kit.trail else Kit.surfaceSunken),
              Alignment.Center,
          ) {
            Icon(painterResource(mode.icon), null, Modifier.size(22.dp), if (isSelected) Kit.onTrail else Kit.ink)
          }
          Column(Modifier.weight(1f)) {
            Text(stringResource(mode.title), style = Kit.rowTitle)
            Text(stringResource(mode.hint), style = Kit.caption)
          }
          if (isSelected) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(24.dp), Kit.trail)
        }
      }
    }
  }
}
