package com.xqus.locationr.live

import java.io.IOException
import java.net.HttpURLConnection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps one connection open to each relay, so that news comes at once. Where that does not work,
 * [isLive] stays false, and the mailboxes must be asked now and then instead.
 *
 * It must be used from one thread, which is also that of [scope]. The connections end with [scope].
 *
 * @param tooOld relays that are known not to have this. Kept by the caller, so they are asked only once.
 */
internal class Watcher(
    private val scope: CoroutineScope,
    private val tooOld: MutableSet<String>,
    private val open: (relay: String, mailboxes: List<ByteArray>) -> RelayStream,
) {
  /** @param onNews gets the newest message, or null if the mailbox is empty. Called for both at the start too. */
  class Target(val relay: String, val mailbox: ByteArray, val onNews: suspend (ByteArray?) -> Unit)

  private class Connection(val targets: List<Target>) {
    lateinit var job: Job
    /** False if it ended before anything came. */
    val opened = CompletableDeferred<Boolean>()
  }

  private val connections = HashMap<String, Connection>()
  private val failures = HashMap<String, Int>()

  /** Also opens connections again that have ended. Call it now and then. */
  fun follow(targets: List<Target>) {
    val wanted = targets.groupBy { it.relay }.mapValues { it.value.take(RelayStream.MOST_MAILBOXES) }
    for (relay in connections.keys - wanted.keys) end(relay)
    for ((relay, here) in wanted) {
      val current = connections[relay]
      if (current != null) {
        if (isSame(current.targets, here)) continue
        end(relay)
      }
      if (relay in tooOld || (failures[relay] ?: 0) >= MOST_FAILURES) continue
      val connection = Connection(here)
      connections[relay] = connection
      connection.job = scope.launch { listen(relay, connection) }
    }
  }

  /** Waits a moment for connections that are being opened. */
  suspend fun settle() {
    withTimeoutOrNull(SETTLE_MILLIS) { connections.values.toList().forEach { it.opened.await() } }
  }

  /** True if news of this mailbox comes by itself. */
  fun isLive(relay: String, mailbox: ByteArray): Boolean {
    val connection = connections[relay] ?: return false
    return connection.opened.isCompleted && connection.targets.any { it.mailbox.contentEquals(mailbox) }
  }

  private fun end(relay: String) {
    connections.remove(relay)?.job?.cancel()
  }

  private suspend fun listen(relay: String, connection: Connection) {
    try {
      // This fails too, if the address makes no sense.
      val stream = open(relay, connection.targets.map { it.mailbox })
      coroutineScope {
        // Only closing it ends a read, and that must not happen on the main thread.
        val closer =
            launch(Dispatchers.IO, CoroutineStart.UNDISPATCHED) {
              try {
                delay(OPEN_MILLIS)
                if (connection.opened.isCompleted) awaitCancellation()
              } finally {
                stream.close()
              }
            }
        try {
          while (true) {
            val news = withContext(Dispatchers.IO) { stream.next() }
            failures -= relay
            connection.opened.complete(true)
            if (news != null) connection.targets.getOrNull(news.index)?.onNews?.invoke(news.message)
          }
        } finally {
          closer.cancel()
        }
      }
    } catch (e: IOException) {
      if (e is WrongAnswerException && e.code in OLD_ANSWERS) tooOld += relay
      if (!connection.opened.isCompleted) failures[relay] = (failures[relay] ?: 0) + 1
    } finally {
      if (connections[relay] === connection) connections -= relay
      connection.opened.complete(false)
    }
  }

  private fun isSame(a: List<Target>, b: List<Target>) =
      a.size == b.size && a.indices.all { a[it].mailbox.contentEquals(b[it].mailbox) }

  private companion object {
    val OLD_ANSWERS = setOf(HttpURLConnection.HTTP_NOT_FOUND, HttpURLConnection.HTTP_BAD_METHOD)
    /** In a row. A proxy that holds the answer back does so each time. */
    const val MOST_FAILURES = 3
    const val SETTLE_MILLIS = 3_000L
    const val OPEN_MILLIS = 10_000L
  }
}
