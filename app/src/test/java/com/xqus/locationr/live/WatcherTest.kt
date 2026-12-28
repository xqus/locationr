package com.xqus.locationr.live

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatcherTest {
  private val asked = LinkedBlockingQueue<HttpExchange>()
  private var code = 200
  private val threads = Executors.newCachedThreadPool()
  private val server =
      HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = threads
        createContext("/v1/watch") {
          it.responseHeaders["Content-Type"] = "text/event-stream"
          it.sendResponseHeaders(code, if (code == 200) 0 else -1)
          if (code == 200) it.say(":\n\n") else it.close()
          asked += it
        }
        start()
      }
  private val address = "http://127.0.0.1:${server.address.port}"
  private val news = mutableListOf<Pair<Int, ByteArray?>>()
  private val tooOld = mutableSetOf<String>()

  @After
  fun stop() {
    server.stop(0)
    threads.shutdownNow()
  }

  private fun HttpExchange.say(text: String) {
    responseBody.write(text.toByteArray())
    responseBody.flush()
  }

  private fun box(n: Int) = ByteArray(32) { n.toByte() }

  private fun targets(vararg boxes: Int) =
      boxes.map { n -> Watcher.Target(address, box(n)) { news += n to it } }

  private fun watching(test: suspend CoroutineScope.(Watcher) -> Unit) = runBlocking {
    val all = Job(coroutineContext.job)
    withTimeout(20_000) { test(Watcher(CoroutineScope(coroutineContext + all), tooOld, ::RelayStream)) }
    // Unlike on Android, closing a connection here waits for the read to end, so the server ends it.
    server.stop(0)
    withTimeout(5_000) { all.cancelAndJoin() }
  }

  private suspend fun until(isTrue: () -> Boolean) {
    while (!isTrue()) delay(10)
  }

  /** The server counts a connection just after it has answered. */
  private suspend fun assertAsked(times: Int) {
    until { asked.size >= times }
    assertEquals(times, asked.size)
  }

  @Test
  fun `news comes to the right mailbox`() = watching { watcher ->
    watcher.follow(targets(1, 2))
    assertFalse(watcher.isLive(address, box(1)))
    watcher.settle()
    assertTrue(watcher.isLive(address, box(1)))
    assertFalse(watcher.isLive(address, box(3)))

    val relay = asked.take()
    assertEquals("${box(1).toBase64Url()},${box(2).toBase64Url()}", relay.requestHeaders.getFirst("Mailboxes"))
    relay.say("data: 1 ${byteArrayOf(5, 6).toBase64Url()}\n\ndata: 0 \n\n")
    until { news.size == 2 }
    assertEquals(2, news[0].first)
    assertArrayEquals(byteArrayOf(5, 6), news[0].second)
    assertEquals(1, news[1].first)
    assertNull(news[1].second)
  }

  @Test
  fun `one connection until the mailboxes change`() = watching { watcher ->
    repeat(3) {
      watcher.follow(targets(1))
      watcher.settle()
    }
    assertAsked(1)
    watcher.follow(targets(1, 2))
    watcher.settle()
    assertAsked(2)
    assertTrue(watcher.isLive(address, box(2)))
    watcher.follow(emptyList())
    assertFalse(watcher.isLive(address, box(1)))
  }

  @Test
  fun `connects again after it was cut`() = watching { watcher ->
    watcher.follow(targets(1))
    watcher.settle()
    asked.take().close()
    until { !watcher.isLive(address, box(1)) }
    watcher.follow(targets(1))
    watcher.settle()
    assertTrue(watcher.isLive(address, box(1)))
  }

  @Test
  fun `an old relay is asked once`() = watching { watcher ->
    code = 404
    repeat(3) {
      watcher.follow(targets(1))
      watcher.settle()
    }
    assertAsked(1)
    assertFalse(watcher.isLive(address, box(1)))
    assertEquals(setOf(address), tooOld)
  }

  @Test
  fun `gives up for now after some failures`() = watching { watcher ->
    code = 502
    repeat(5) {
      watcher.follow(targets(1))
      watcher.settle()
    }
    assertAsked(3)
    assertTrue(tooOld.isEmpty())
  }

  @Test
  fun `survives an address that makes no sense`() = watching { watcher ->
    watcher.follow(listOf(Watcher.Target("nonsense", box(1)) {}))
    watcher.settle()
    assertFalse(watcher.isLive("nonsense", box(1)))
  }

  @Test
  fun `does not trust what is not from a relay`() = watching { watcher ->
    watcher.follow(targets(1))
    watcher.settle()
    asked.take().say("data: " + "A".repeat(10_000))
    until { !watcher.isLive(address, box(1)) }
    assertTrue(news.isEmpty())
  }
}
