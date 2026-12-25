package app.locationr.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.locationr.LockState
import app.locationr.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun LockScreen(state: LockState, onUnlock: () -> Unit, onStartOver: () -> Unit) {
  val context = LocalContext.current
  var confirmStartOver by remember { mutableStateOf(false) }
  Box(Modifier.fillMaxSize().background(Kit.surface)) {
    Contours(Modifier.fillMaxSize())
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        Arrangement.spacedBy(16.dp, Alignment.Bottom),
    ) {
      PrivacyBadge(stringResource(R.string.stored_here), R.drawable.ic_lock)
      Text(stringResource(R.string.app_name), style = Kit.displayXl)
      Column(
          Modifier.background(Kit.surface).fillMaxWidth(),
          Arrangement.spacedBy(20.dp),
      ) {
        when (state) {
          LockState.NeedsScreenLock -> {
            Text(stringResource(R.string.needs_screen_lock), style = Kit.bodyLg)
            PrimaryButton(
                stringResource(R.string.open_settings),
                { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) },
                Modifier.fillMaxWidth(),
            )
          }
          LockState.KeyLost -> {
            Text(stringResource(R.string.key_lost), style = Kit.bodyLg)
            PrimaryButton(
                stringResource(R.string.start_over),
                { confirmStartOver = true },
                Modifier.fillMaxWidth(),
            )
          }
          else -> {
            Text(
                stringResource(if (state == LockState.Failed) R.string.unlock_failed else R.string.locked),
                style = Kit.bodyLg,
            )
            PrimaryButton(
                stringResource(R.string.unlock),
                onUnlock,
                Modifier.fillMaxWidth(),
                enabled = state != LockState.Unlocking,
            )
          }
        }
      }
    }
  }
  if (confirmStartOver) {
    ConfirmDelete(onDismiss = { confirmStartOver = false }) {
      confirmStartOver = false
      onStartOver()
    }
  }
}

/** The kit's one decoration: contour lines around a summit in the upper right. */
@Composable
private fun Contours(modifier: Modifier) =
    Canvas(modifier) {
      val center = Offset(size.width * 0.72f, size.height * 0.24f)
      for (ring in 1..9) {
        val radius = ring * 34.dp.toPx()
        val path = Path()
        for (step in 0..120) {
          val angle = step / 120f * 2 * PI.toFloat()
          val wobble = 1 + 0.13f * sin(3 * angle + ring * 0.35f) + 0.07f * cos(5 * angle - ring * 0.5f)
          val x = center.x + radius * wobble * cos(angle)
          val y = center.y + radius * wobble * sin(angle) * 0.8f
          if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path, Kit.contour, style = Stroke(1.25.dp.toPx()))
      }
    }
