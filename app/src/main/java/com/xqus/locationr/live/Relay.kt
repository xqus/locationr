package com.xqus.locationr.live

import java.io.IOException
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.URL

/**
 * The requests of the relay. All of them wait for the network.
 *
 * @param onResult gets the milliseconds of each request, and what went wrong if it failed
 */
class Relay(private val address: String, private val onResult: (Long, IOException?) -> Unit = { _, _ -> }) {
  /** @throws IOException if there is no working relay at the address */
  fun health() = call("GET", null, "/health") { expect(HttpURLConnection.HTTP_NO_CONTENT) }

  /** @throws IOException if the relay did not take the message */
  fun put(mailbox: ByteArray, message: ByteArray, expiresInSeconds: Long) =
      call("PUT", mailbox) {
        setRequestProperty("Expires-In", "$expiresInSeconds")
        setRequestProperty("Content-Type", "application/octet-stream")
        doOutput = true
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

  private fun <T> call(
      method: String,
      mailbox: ByteArray?,
      path: String = "/v1/box",
      talk: HttpURLConnection.() -> T,
  ): T {
    val connection = URL(address.trimEnd('/') + path).openConnection() as HttpURLConnection
    val start = System.nanoTime()
    fun millis() = (System.nanoTime() - start) / 1_000_000
    return try {
      connection.requestMethod = method
      connection.connectTimeout = TIMEOUT_MILLIS
      connection.readTimeout = TIMEOUT_MILLIS
      connection.instanceFollowRedirects = false
      connection.useCaches = false
      // In a header and not in the address, because proxies log addresses.
      if (mailbox != null) connection.setRequestProperty("Mailbox", mailbox.toBase64Url())
      connection.setRequestProperty("User-Agent", "Locationr")
      val answer = connection.talk()
      // Read to its end, so that Android can use the connection for the next request too.
      connection.errorStream?.use { it.skip(MAX_BYTES.toLong()) }
      onResult(millis(), null)
      answer
    } catch (e: IOException) {
      connection.disconnect()
      onResult(millis(), e)
      throw e
    }
  }

  private fun HttpURLConnection.expect(code: Int) {
    if (responseCode != code) throw WrongAnswerException(responseCode)
  }

  companion object {
    /** The same relay can be written in several ways, such as with a slash at the end. */
    fun isSame(a: String, b: String) = plain(a) == plain(b)

    private fun plain(address: String): String =
        try {
          val url = URL(address)
          val port = if (url.port == url.defaultPort) -1 else url.port
          URL(url.protocol.lowercase(), url.host.lowercase(), port, url.path.trimEnd('/')).toString()
        } catch (_: MalformedURLException) {
          address
        }

    const val TIMEOUT_MILLIS = 10_000
    const val MAX_BYTES = 256
  }
}

class WrongAnswerException(val code: Int) : IOException("The relay answered $code")
