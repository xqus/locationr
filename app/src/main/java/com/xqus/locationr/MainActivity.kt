package com.xqus.locationr

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xqus.locationr.export.Exports
import com.xqus.locationr.ui.HomeScreen
import com.xqus.locationr.ui.LocationrTheme
import com.xqus.locationr.ui.LockScreen
import org.owntracks.android.services.Recorder

class MainActivity : ComponentActivity() {
  private val app
    get() = application as LocationrApp

  // Here and not on the pages, which are gone if the app locks before the user has picked a place.
  private val savePlace =
      registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.data?.let(app.exports::saveTo)
      }

  private val backupPlace =
      registerForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) app.exports.pick(it) }

  /** Ask by itself once each time the app is opened. After a cancel, the button asks again. */
  private var askOnResume = true

  /** Asked for by the notification, and shown once the app is unlocked. */
  private var wantsFriends by mutableStateOf(false)

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    if (intent.action == OPEN_FRIENDS) wantsFriends = true
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // Not when the app is opened again from the list of recent apps.
    val isFromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
    if (savedInstanceState == null && !isFromHistory && intent.action == OPEN_FRIENDS) wantsFriends = true
    val bars = SystemBarStyle.light(0, 0)
    enableEdgeToEdge(bars, bars)
    // Keeps the map out of the list of recent apps.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      setRecentsScreenshotEnabled(false)
    } else {
      window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    setContent {
      LocationrTheme {
        val state by app.lock.state.collectAsStateWithLifecycle()
        if (state == LockState.Unlocked) {
          HomeScreen(
              app.vault,
              wantsFriends,
              onFriendsShown = { wantsFriends = false },
              onLock = app.lock::lock,
              onDeleteEverything = app::startOver,
          )
        } else {
          LockScreen(
              state,
              onUnlock = { app.lock.requestUnlock(this) },
              onStartOver = app::startOver,
          )
        }
      }
    }
  }

  /** False if the phone has no app for picking files. */
  fun askWhereToSave(name: String): Boolean = open {
    savePlace.launch(
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(Exports.type(name))
            .putExtra(Intent.EXTRA_TITLE, name),
    )
  }

  /** Any type, because other apps don't know the ending. */
  fun askForBackup(): Boolean = open { backupPlace.launch(arrayOf("*/*")) }

  private fun open(launch: () -> Unit): Boolean =
      try {
        launch()
        true
      } catch (_: ActivityNotFoundException) {
        false
      }

  override fun onStart() {
    super.onStart()
    app.lock.onAppVisible()
    try {
      Recorder.resume(this)
    } catch (_: IllegalStateException) {
      // Android can refuse while the app is still coming to the front. The next start tries again.
    }
  }

  override fun onResume() {
    super.onResume()
    if (askOnResume && app.lock.state.value == LockState.Locked) {
      askOnResume = false
      app.lock.requestUnlock(this)
    }
  }

  override fun onStop() {
    super.onStop()
    // On some phones the PIN page covers the app; that is not the user leaving.
    if (!app.lock.isAsking) askOnResume = true
    app.lock.onAppHidden()
  }

  companion object {
    const val OPEN_FRIENDS = "com.xqus.locationr.OPEN_FRIENDS"
  }
}
