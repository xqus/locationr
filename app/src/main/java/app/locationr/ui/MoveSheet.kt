package app.locationr.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.locationr.LocationrApp
import app.locationr.R
import app.locationr.move.MoveOut
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Moves the history to the app that replaces this one. */
@Composable
fun MoveSheet(onClose: () -> Unit) {
  val app = LocalContext.current.applicationContext as LocationrApp
  val scope = rememberCoroutineScope()
  var isMoving by remember { mutableStateOf(false) }
  var result by remember { mutableStateOf<MoveOut.Result?>(null) }
  Sheet(onClose) {
    SubPage(stringResource(R.string.move_title), onClose) {
      when (val last = result) {
        is MoveOut.Result.Done -> {
          Text(
              if (last.positions == 0) stringResource(R.string.move_done_before)
              else pluralStringResource(R.plurals.move_done, last.positions, last.positions),
              style = Kit.rowTitle,
          )
          Text(stringResource(R.string.move_done_next), style = Kit.body)
          PrimaryButton(stringResource(R.string.close), onClose, Modifier.fillMaxWidth())
        }
        else -> {
          Text(stringResource(R.string.move_body), style = Kit.body)
          if (last == MoveOut.Result.NotReady) {
            Text(stringResource(R.string.move_not_ready), style = Kit.body, color = Kit.danger)
          }
          if (last == MoveOut.Result.Failed) {
            Text(stringResource(R.string.move_failed), style = Kit.body, color = Kit.danger)
          }
          PrimaryButton(
              stringResource(if (isMoving) R.string.moving else R.string.move_start),
              {
                isMoving = true
                scope.launch {
                  result = withContext(Dispatchers.IO) { MoveOut(app).run() }
                  isMoving = false
                }
              },
              Modifier.fillMaxWidth(),
              enabled = !isMoving,
          )
        }
      }
    }
  }
}
