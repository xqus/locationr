package com.xqus.locationr.live

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

/**
 * What is needed to send while the app is locked. So it is not in the vault, but encrypted with a
 * Keystore key that needs no unlock. It holds keys to write to friends, not to read anything, and
 * only while sharing. The last position that was sent is there too, to repeat it after a restart.
 */
class ShareStore(context: Context) {
  private val prefs = context.getSharedPreferences("live", Context.MODE_PRIVATE)

  fun read(): List<Share> {
    val stored = prefs.getString(SHARES, null) ?: return emptyList()
    val plain =
        try {
          val blob = Base64.decode(stored, Base64.NO_WRAP)
          cipher { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob, 0, IV)) }.doFinal(blob, IV, blob.size - IV)
        } catch (_: GeneralSecurityException) {
          // Without its key it is of no use, and the user can share again.
          prefs.edit().clear().apply()
          return emptyList()
        }
    val list = JSONArray(String(plain))
    return List(list.length()) { i ->
      val entry = list.getJSONObject(i)
      Share(
          entry.getString("id"),
          entry.getString("name"),
          entry.getString("relay"),
          Channel(entry.bytes("key"), entry.bytes("mailbox")),
          entry.getLong("until"),
          isOnce = entry.optBoolean("once"),
          isStopped = entry.getBoolean("stopped"),
          sent =
              entry.optJSONObject("sent")?.let {
                Sent(
                    Fix(
                        it.getDouble("latitude"),
                        it.getDouble("longitude"),
                        it.optDouble("accuracy").toFloat(),
                        it.getLong("measured"),
                    ),
                    it.getLong("at"),
                )
              },
          hasNews = entry.optBoolean("news"),
          // Versions before 0.9.0 did not store it.
          heldUntil = entry.optLong("held", entry.getLong("until")),
      )
    }
  }

  fun write(shares: List<Share>) {
    if (shares.isEmpty()) return prefs.edit().clear().apply()
    val list = JSONArray()
    for (share in shares) {
      list.put(
          JSONObject()
              .put("id", share.friendId)
              .put("name", share.friendName)
              .put("relay", share.relay)
              .put("key", Base64.encodeToString(share.channel.key, Base64.NO_WRAP))
              .put("mailbox", Base64.encodeToString(share.channel.mailbox, Base64.NO_WRAP))
              .put("until", share.until)
              .put("once", share.isOnce)
              .put("stopped", share.isStopped)
              .put("news", share.hasNews)
              .put("held", share.heldUntil)
              .put("sent", share.sent?.let(::json)),
      )
    }
    // The Keystore picks the nonce itself.
    val cipher = cipher { init(Cipher.ENCRYPT_MODE, key()) }
    val blob = cipher.iv + cipher.doFinal(list.toString().toByteArray())
    prefs.edit().putString(SHARES, Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
  }

  private fun json(sent: Sent) =
      JSONObject()
          .put("latitude", sent.fix.latitude)
          .put("longitude", sent.fix.longitude)
          .put("measured", sent.fix.measuredAt)
          .put("at", sent.at)
          // JSON has no NaN.
          .apply { if (!sent.fix.accuracyMeters.isNaN()) put("accuracy", sent.fix.accuracyMeters.toDouble()) }

  private fun JSONObject.bytes(name: String) = Base64.decode(getString(name), Base64.NO_WRAP)

  private fun cipher(start: Cipher.() -> Unit) = Cipher.getInstance("AES/GCM/NoPadding").apply(start)

  private fun key(): SecretKey {
    val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
    (store.getKey(ALIAS, null) as SecretKey?)?.let { return it }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        .apply {
          init(
              KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                  .setKeySize(256)
                  .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                  .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                  .build(),
          )
        }
        .generateKey()
  }

  private companion object {
    const val PROVIDER = "AndroidKeyStore"
    const val ALIAS = "live"
    const val SHARES = "shares"
    const val IV = 12
  }
}
