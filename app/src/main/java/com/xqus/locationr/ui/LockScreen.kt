package com.xqus.locationr.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.xqus.locationr.LockState
import com.xqus.locationr.R

@Composable
fun LockScreen(state: LockState, onUnlock: () -> Unit, onStartOver: () -> Unit) {
  val context = LocalContext.current
  var confirmStartOver by remember { mutableStateOf(false) }
  Column(Modifier.fillMaxSize().background(Kit.surface)) {
    Hero(Modifier.background(Kit.sky).statusBarsPadding())
    Column(
        Modifier.weight(1f)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        Arrangement.spacedBy(16.dp),
    ) {
      PrivacyBadge(stringResource(R.string.stored_here), R.drawable.ic_lock)
      Text(stringResource(R.string.app_name), style = Kit.displayXl)
      Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp)) {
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
