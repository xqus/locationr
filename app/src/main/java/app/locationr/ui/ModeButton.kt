package app.locationr.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.locationr.R
import org.owntracks.android.services.MonitoringMode
import org.owntracks.android.services.Recorder

private enum class Mode(val icon: Int, val title: Int, val hint: Int, val monitoring: MonitoringMode?) {
  Everyday(R.drawable.ic_mode_everyday, R.string.mode_everyday, R.string.mode_everyday_hint, MonitoringMode.Significant),
  Hike(R.drawable.ic_mode_hike, R.string.mode_hike, R.string.mode_hike_hint, MonitoringMode.Move),
  Paused(R.drawable.ic_mode_paused, R.string.mode_paused, R.string.mode_paused_hint, null),
}

/** A small button that names the recording mode. A tap offers the others. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModeButton(access: LocationAccess) {
  val context = LocalContext.current
  val recording by Recorder.recording.collectAsStateWithLifecycle()
  val monitoring by Recorder.mode.collectAsStateWithLifecycle()
  val current = Mode.entries.first { it.monitoring == monitoring.takeIf { recording } }
  var isOpen by remember { mutableStateOf(false) }

  val description = stringResource(R.string.mode_button, stringResource(current.title))
  Surface(
      { isOpen = true },
      Modifier.clearAndSetSemantics {
        contentDescription = description
        role = Role.Button
        onClick {
          isOpen = true
          true
        }
      },
      shape = CircleShape,
      color = Kit.surfaceRaised,
      border = BorderStroke(1.dp, Kit.line),
      shadowElevation = 4.dp,
  ) {
    Row(
        Modifier.heightIn(min = 48.dp).padding(start = 12.dp, end = 16.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
      Icon(painterResource(current.icon), null, Modifier.size(24.dp), Kit.ink)
      Text(stringResource(current.title), style = Kit.label)
    }
  }
  if (!isOpen) return

  ModalBottomSheet(
      onDismissRequest = { isOpen = false },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      containerColor = Kit.surfaceRaised,
  ) {
    Column(Modifier.padding(bottom = 16.dp).navigationBarsPadding().selectableGroup()) {
      Text(stringResource(R.string.mode_title), Modifier.padding(20.dp, 0.dp, 20.dp, 8.dp), style = Kit.title)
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
