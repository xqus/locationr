package com.xqus.locationr

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xqus.locationr.ui.HomeScreen
import com.xqus.locationr.ui.LocationrTheme
import com.xqus.locationr.ui.LockScreen
import org.owntracks.android.services.Recorder

class MainActivity : ComponentActivity() {
  private val app
    get() = application as LocationrApp

  /** Ask by itself once each time the app is opened. After a cancel, the button asks again. */
  private var askOnResume = true

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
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
          HomeScreen(app.vault, onLock = app.lock::lock, onDeleteEverything = app::startOver)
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
}
