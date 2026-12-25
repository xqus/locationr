package com.xqus.locationr.move

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import com.xqus.locationr.LocationrApp

/**
 * Receives the history from version 0.5.1, which had the app ID app.locationr. Only an app signed
 * with the same key is let in. It can only add, and learns no more than how far an earlier move came.
 *
 * To be removed before the first public release, which nobody moves to from the old ID.
 */
class MoveIn : ContentProvider() {
  override fun onCreate() = true

  override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
    val app = requireNotNull(context).applicationContext as LocationrApp
    val signatures = app.packageManager.checkSignatures(Binder.getCallingUid(), Process.myUid())
    if (signatures != PackageManager.SIGNATURE_MATCH) throw SecurityException("Not signed with the same key")
    when (method) {
      "state" -> {}
      "points",
      "posts" -> {
        val rows = requireNotNull(extras)
        app.vault.receive(
            method,
            List(rows.getInt("count")) { requireNotNull(rows.getByteArray("$it")) },
            rows.getLong("through"),
        )
      }
      "settings" -> {
        // What was already set here stays.
        val settings = app.settings
        if (settings.relay.isEmpty()) settings.relay = extras?.getString("relay").orEmpty()
        if (settings.name.isEmpty()) settings.name = extras?.getString("name").orEmpty()
        if (settings.mapStyle.isEmpty()) settings.mapStyle = extras?.getString("map_style").orEmpty()
      }
      else -> throw IllegalArgumentException(method)
    }
    return Bundle().apply {
      putBoolean("ready", app.vault.isReady)
      putLong("points", app.vault.receivedThrough("points"))
      putLong("posts", app.vault.receivedThrough("posts"))
    }
  }

  override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?) = null

  override fun getType(uri: Uri): String? = null

  override fun insert(uri: Uri, values: ContentValues?): Uri? = null

  override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0

  override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}
