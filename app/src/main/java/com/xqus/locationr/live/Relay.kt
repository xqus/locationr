package com.xqus.locationr.live

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** The three requests of the relay. All of them wait for the network. */
class Relay(private val address: String) {
  /** @throws IOException if the relay did not take the message */
  fun put(mailbox: ByteArray, message: ByteArray, expiresInSeconds: Long) =
      call("PUT", mailbox) {
        setRequestProperty("Expires-In", "$expiresInSeconds")
        setRequestProperty("Content-Type", "application/octet-stream")
        doOutput = true
        setFixedLengthStreamingMode(message.size)
        outputStream.use { it.write(message) }
        expect(HttpURLConnection.HTTP_NO_CONTENT)
      }

  /** Null if the friend does not share now. */
  fun get(mailbox: ByteArray): ByteArray? =
      call("GET", mailbox) {
        if (responseCode == HttpURLConnection.HTTP_NOT_FOUND) return@call null
        expect(HttpURLConnection.HTTP_OK)
        val buffer = ByteArray(MAX_BYTES + 1)
        var size = 0
        inputStream.use {
          while (size < buffer.size) {
            val read = it.read(buffer, size, buffer.size - size)
            if (read < 0) break
            size += read
          }
        }
        buffer.copyOf(size)
      }

  fun delete(mailbox: ByteArray) = call("DELETE", mailbox) { expect(HttpURLConnection.HTTP_NO_CONTENT) }

  private fun <T> call(method: String, mailbox: ByteArray, talk: HttpURLConnection.() -> T): T {
    val connection = URL(address.trimEnd('/') + "/v1/box").openConnection() as HttpURLConnection
    return try {
      connection.requestMethod = method
      connection.connectTimeout = TIMEOUT_MILLIS
      connection.readTimeout = TIMEOUT_MILLIS
      connection.instanceFollowRedirects = false
      connection.useCaches = false
      // In a header and not in the address, because proxies log addresses.
      connection.setRequestProperty("Mailbox", mailbox.toBase64Url())
      connection.setRequestProperty("User-Agent", "Locationr")
      connection.talk()
    } finally {
      connection.disconnect()
    }
  }

  private fun HttpURLConnection.expect(code: Int) {
    if (responseCode != code) throw IOException("The relay answered $responseCode")
  }

  private companion object {
    const val TIMEOUT_MILLIS = 10_000
    const val MAX_BYTES = 256
  }
}
