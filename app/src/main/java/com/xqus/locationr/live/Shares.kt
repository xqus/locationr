package com.xqus.locationr.live

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.io.IOException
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
 * Keystore key that needs no unlock. It holds keys to write to friends, not to read anything. While
 * sharing, the last position that was sent is there too, to repeat it after a restart.
 */
class ShareStore(context: Context) {
  private val prefs = context.getSharedPreferences("live", Context.MODE_PRIVATE)

  internal fun read(): Outbox.State {
    val stored = prefs.getString(SHARES, null) ?: return Outbox.State()
    val plain =
        try {
          val blob = decode(stored)
          cipher { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob, 0, IV)) }.doFinal(blob, IV, blob.size - IV)
        } catch (_: GeneralSecurityException) {
          // Without its key it is of no use.
          prefs.edit(commit = true) { clear() }
          return Outbox.State()
        }
    val text = String(plain)
    // Before 0.10.0 there were only shares.
    if (text.startsWith("[")) return Outbox.State(shares = JSONArray(text).map(::share))
    val all = JSONObject(text)
    return Outbox.State(
        all.getJSONArray("shares").map(::share),
        all.getJSONArray("lines").map(::line),
        all.getJSONArray("errands").map(::errand),
        all.getJSONArray("ended").let { list -> List(list.length(), list::getString).toSet() },
    )
  }

  /** It is on the disk when this returns. @throws IOException if it could not be written */
  internal fun write(state: Outbox.State) {
    if (state == Outbox.State()) return store(prefs.edit().clear())
    val all =
        JSONObject()
            .put("shares", JSONArray(state.shares.map(::json)))
            .put("lines", JSONArray(state.lines.map(::json)))
            .put("errands", JSONArray(state.errands.map(::json)))
            .put("ended", JSONArray(state.ended))
    // The Keystore picks the nonce itself.
    val cipher = cipher { init(Cipher.ENCRYPT_MODE, key()) }
    val blob = cipher.iv + cipher.doFinal(all.toString().toByteArray())
    store(prefs.edit().putString(SHARES, encode(blob)))
  }

  private fun store(edit: SharedPreferences.Editor) {
    if (!edit.commit()) throw IOException("What is shared could not be stored")
  }

  private fun share(entry: JSONObject) =
      Share(
          entry.getString("id"),
          entry.getString("name"),
          entry.getString("relay"),
          if (entry.has("key")) Channel(entry.bytes("key"), entry.bytes("mailbox")) else null,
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
          since = entry.optLong("since"),
      )

  private fun json(share: Share) =
      JSONObject()
          .put("id", share.friendId)
          .put("name", share.friendName)
          .put("relay", share.relay)
          .put("until", share.until)
          .put("once", share.isOnce)
          .put("stopped", share.isStopped)
          .put("news", share.hasNews)
          .put("held", share.heldUntil)
          .put("since", share.since)
          .put("sent", share.sent?.let(::json))
          .apply { share.channel?.let { put("key", encode(it.key)).put("mailbox", encode(it.mailbox)) } }

  private fun line(entry: JSONObject) =
      Line(
          entry.getString("id"),
          entry.getString("relay"),
          Sending.decode(entry.bytes("sending")),
          entry.bytes("end"),
          box(entry.getJSONObject("theirs")),
          entry.getBoolean("confirmed"),
          if (entry.has("accept")) entry.getLong("accept") else null,
          entry.getLong("repeat"),
          entry.getLong("accepted"),
          entry.getLong("urgent"),
          entry.getLong("checked"),
      )

  private fun json(line: Line) =
      JSONObject()
          .put("id", line.friendId)
          .put("relay", line.relay)
          .put("sending", encode(line.sending.encode()))
          .put("end", encode(line.endProof))
          .put("theirs", json(line.theirs))
          .put("confirmed", line.isConfirmed)
          .put("accept", line.acceptAt)
          .put("repeat", line.repeatUntil)
          .put("accepted", line.acceptedAt)
          .put("urgent", line.urgentUntil)
          .put("checked", line.checkedAt)

  private fun errand(entry: JSONObject) =
      Errand(
          entry.getString("id"),
          entry.getString("relay"),
          entry.bytes("mailbox"),
          if (entry.has("message")) entry.bytes("message") else null,
          entry.getLong("until"),
          entry.getLong("urgent"),
          entry.getBoolean("repeated"),
          entry.optJSONObject("theirs")?.let(::box),
          entry.getLong("done"),
          isRequest = entry.getBoolean("request"),
      )

  private fun json(errand: Errand) =
      JSONObject()
          .put("id", errand.friendId)
          .put("relay", errand.relay)
          .put("mailbox", encode(errand.mailbox))
          .put("message", errand.message?.let(::encode))
          .put("until", errand.until)
          .put("urgent", errand.urgentUntil)
          .put("repeated", errand.isRepeated)
          .put("theirs", errand.theirs?.let(::json))
          .put("done", errand.doneAt)
          .put("request", errand.isRequest)

  private fun box(entry: JSONObject) = Box(entry.getString("relay"), entry.bytes("mailbox"), entry.bytes("end"))

  private fun json(box: Box) =
      JSONObject().put("relay", box.relay).put("mailbox", encode(box.mailbox)).put("end", encode(box.endProof))

  private fun json(sent: Sent) =
      JSONObject()
          .put("latitude", sent.fix.latitude)
          .put("longitude", sent.fix.longitude)
          .put("measured", sent.fix.measuredAt)
          .put("at", sent.at)
          // JSON has no NaN.
          .apply { if (!sent.fix.accuracyMeters.isNaN()) put("accuracy", sent.fix.accuracyMeters.toDouble()) }

  private fun <T> JSONArray.map(read: (JSONObject) -> T) = List(length()) { read(getJSONObject(it)) }

  private fun JSONObject.bytes(name: String) = decode(getString(name))

  private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

  private fun decode(text: String) = Base64.decode(text, Base64.NO_WRAP)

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
