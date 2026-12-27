package com.xqus.locationr.live

import android.content.Context
import com.xqus.locationr.BuildConfig

/** Addresses and the name in the QR code. Nothing here says where the user was. */
class Settings(context: Context) {
  private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

  /** The relay that this phone sends to. Empty until the user has one. */
  var relay: String
    get() = prefs.getString("relay", null).orEmpty()
    set(value) = prefs.edit().putString("relay", value).apply()

  /** What the QR code suggests that a friend calls the user. */
  var name: String
    get() = prefs.getString("name", null).orEmpty()
    set(value) = prefs.edit().putString("name", value).apply()

  /** Another map style than the usual one, or empty. */
  var mapStyle: String
    get() = prefs.getString("map_style", null).orEmpty()
    set(value) = prefs.edit().putString("map_style", value).apply()

  /** Whether zones made from a stay have been moved to where version 0.10.0 puts the stay. */
  var hasMovedZones: Boolean
    get() = prefs.getBoolean("has_moved_zones", false)
    set(value) = prefs.edit().putBoolean("has_moved_zones", value).apply()

  /** When a backup was last shared or saved, or 0. */
  var lastBackup: Long
    get() = prefs.getLong("last_backup", 0)
    set(value) = prefs.edit().putLong("last_backup", value).apply()

  fun clearSharing() = prefs.edit().remove("relay").remove("name").apply()

  companion object {
    /** Only https, except in debug builds, which are tried against a relay on the same desk. */
    fun isAddress(text: String): Boolean =
        if (BuildConfig.DEBUG) isUrl(text, "https", "http") else isSecureUrl(text)
  }
}
