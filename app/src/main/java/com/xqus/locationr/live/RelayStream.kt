package com.xqus.locationr.live

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * One request whose answer stays open, and brings what comes into the mailboxes.
 *
 * @param onAlive gets the milliseconds until the relay answered, the first time, and then null each
 *   time it is heard from
 */
class RelayStream(address: String, mailboxes: List<ByteArray>, private val onAlive: (Long?) -> Unit = {}) {
  /** @param message null if the mailbox is empty */
  class News(val index: Int, val message: ByteArray?)

  private val connection = URL(address.trimEnd('/') + "/v1/watch").openConnection() as HttpURLConnection
  private var input: InputStream? = null
  @Volatile private var isClosed = false

  init {
    connection.connectTimeout = Relay.TIMEOUT_MILLIS
    connection.readTimeout = SILENT_MILLIS
    connection.instanceFollowRedirects = false
    connection.useCaches = false
    connection.setRequestProperty("Mailboxes", mailboxes.joinToString(",") { it.toBase64Url() })
    connection.setRequestProperty("Accept", "text/event-stream")
    // A proxy that compresses would hold it back.
    connection.setRequestProperty("Accept-Encoding", "identity")
    connection.setRequestProperty("User-Agent", "Locationr")
  }

  /**
   * Waits for the next news, or for a sign that the connection still works, which is null.
   *
   * @throws IOException if it has ended
   */
  fun next(): News? {
    val stream = input ?: connect()
    while (true) {
      val line = readLine(stream)
      if (line.isEmpty()) continue
      onAlive(null)
      return if (line.startsWith(DATA)) parse(line.removePrefix(DATA)) else null
    }
  }

  /** Also from another thread. Ends [next]. */
  fun close() {
    isClosed = true
    connection.disconnect()
  }

  private fun connect(): InputStream {
    val start = System.nanoTime()
    val code = connection.responseCode
    if (isClosed) {
      // It was closed too early for that to have an effect.
      connection.disconnect()
      throw IOException("Closed")
    }
    if (code != HttpURLConnection.HTTP_OK) throw WrongAnswerException(code)
    // Something else can answer for an address that the relay does not know.
    if (connection.contentType?.startsWith("text/event-stream") != true) throw WrongAnswerException(HttpURLConnection.HTTP_NOT_FOUND)
    onAlive((System.nanoTime() - start) / 1_000_000)
    return connection.inputStream.buffered().also { input = it }
  }

  private fun readLine(stream: InputStream): String {
    val line = StringBuilder()
    while (true) {
      val next = stream.read()
      if (next < 0) throw IOException("The relay ended the connection")
      if (next == '\n'.code) return line.toString()
      if (line.length >= MOST_CHARACTERS) throw IOException("The line is too long")
      line.append(next.toChar())
    }
  }

  private fun parse(text: String): News {
    val parts = text.split(' ')
    val index = parts[0].toIntOrNull() ?: throw IOException("Not from a relay")
    val message =
        try {
          Base64.getUrlDecoder().decode(parts.getOrElse(1) { "" })
        } catch (e: IllegalArgumentException) {
          throw IOException(e)
        }
    return News(index, message.takeIf { it.isNotEmpty() })
  }

  companion object {
    /** What the relay allows. */
    const val MOST_MAILBOXES = 100
    private const val DATA = "data: "
    /** The relay says something every 45 seconds. */
    private const val SILENT_MILLIS = 70_000
    private const val MOST_CHARACTERS = 500
  }
}
