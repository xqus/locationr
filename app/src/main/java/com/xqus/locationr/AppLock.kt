package com.xqus.locationr

import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.xqus.locationr.vault.KeyLostException
import com.xqus.locationr.vault.Vault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LockState {
  Locked,
  /** The user has been recognized and the vault is being opened. */
  Unlocking,
  Unlocked,
  /** The phone has no PIN, pattern or password, so there is nothing to lock with. */
  NeedsScreenLock,
  /** The phone's screen lock was removed, and Android destroyed the key with it. */
  KeyLost,
  Failed,
}

/** Opens the vault after a fingerprint, face or the phone's PIN, and closes it again. */
class AppLock(private val context: Context, private val vault: Vault) {
  private val scope: CoroutineScope = MainScope()
  private val handler = Handler(Looper.getMainLooper())
  private val lockLater = Runnable { lock() }

  private val _state = MutableStateFlow(LockState.Locked)
  val state: StateFlow<LockState> = _state

  private var isVisible = false

  /** Cancels the prompt that is on screen. Null when there is none. */
  private var prompt: CancellationSignal? = null
  val isAsking: Boolean
    get() = prompt != null

  init {
    ContextCompat.registerReceiver(
        context,
        object : BroadcastReceiver() {
          override fun onReceive(context: Context, intent: Intent) = lock()
        },
        IntentFilter(Intent.ACTION_SCREEN_OFF),
        ContextCompat.RECEIVER_NOT_EXPORTED,
    )
  }

  fun onAppVisible() {
    isVisible = true
    handler.removeCallbacks(lockLater)
    if (_state.value == LockState.Unlocked && !hasScreenLock()) lock()
    if (_state.value == LockState.NeedsScreenLock && hasScreenLock()) _state.value = LockState.Locked
  }

  /** Leaves a moment to answer a permission question or look something up. */
  fun onAppHidden() {
    isVisible = false
    if (_state.value == LockState.Unlocked) handler.postDelayed(lockLater, GRACE_MILLIS)
  }

  fun lock() {
    handler.removeCallbacks(lockLater)
    if (_state.value != LockState.Unlocked) return
    _state.value = LockState.Locked
    vault.lock()
  }

  fun requestUnlock(activity: Activity) {
    if (_state.value != LockState.Locked && _state.value != LockState.Failed) return
    if (!hasScreenLock()) {
      _state.value = if (vault.isReady) LockState.KeyLost else LockState.NeedsScreenLock
      return
    }
    prompt?.cancel()
    val cancel = CancellationSignal()
    prompt = cancel
    BiometricPrompt.Builder(activity)
        .setTitle(context.getString(R.string.unlock_title))
        .setSubtitle(context.getString(R.string.unlock_subtitle))
        .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
        .build()
        .authenticate(
            cancel,
            ContextCompat.getMainExecutor(context),
            object : BiometricPrompt.AuthenticationCallback() {
              override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (prompt !== cancel) return
                prompt = null
                openVault()
              }

              override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (prompt === cancel) prompt = null
              }
            },
        )
  }

  /** Deletes the history and its keys, and leaves the app locked and empty. */
  fun startOver() {
    scope.launch {
      withContext(Dispatchers.IO) { vault.destroy() }
      _state.value = LockState.Locked
    }
  }

  private fun openVault() {
    _state.value = LockState.Unlocking
    scope.launch {
      _state.value =
          try {
            withContext(Dispatchers.IO) { vault.unlock() }
            LockState.Unlocked
          } catch (_: KeyLostException) {
            LockState.KeyLost
          } catch (_: Exception) {
            LockState.Failed
          }
      // The user may have left while the vault was opening.
      if (!isVisible) onAppHidden()
    }
  }

  private fun hasScreenLock() =
      context.getSystemService(KeyguardManager::class.java).isDeviceSecure

  private companion object {
    const val GRACE_MILLIS = 30_000L
  }
}
