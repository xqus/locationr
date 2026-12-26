package com.xqus.locationr.live

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayTest {
  @Test
  fun `tells about each request`() {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    var code = 204
    var path = ""
    server.createContext("/") {
      path = it.requestURI.path
      it.sendResponseHeaders(code, -1)
      it.close()
    }
    server.start()
    try {
      val errors = mutableListOf<IOException?>()
      val relay = Relay("http://127.0.0.1:${server.address.port}/relay/") { _, error -> errors += error }
      relay.health()
      assertEquals("/relay/health", path)
      assertNull(errors.single())

      code = 404
      assertThrows(IOException::class.java) { relay.health() }
      assertEquals(RelayProblem.WrongAnswer(404), RelayProblem.of(errors.last()!!, true))
      // No message in the mailbox is a good answer.
      assertNull(relay.get(ByteArray(32)))
      assertNull(errors.last())
      assertEquals(3, errors.size)
    } finally {
      server.stop(0)
    }
  }

  @Test
  fun `knows a relay however its address is written`() {
    assertTrue(Relay.isSame("https://relay.example/", "https://relay.example"))
    assertTrue(Relay.isSame("https://Relay.example:443", "https://relay.example"))
    assertFalse(Relay.isSame("https://relay.example/a", "https://relay.example/b"))
    assertFalse(Relay.isSame("https://relay.example:8443", "https://relay.example"))
    assertFalse(Relay.isSame("", "https://relay.example"))
  }

  @Test
  fun `names the problem`() {
    assertEquals(RelayProblem.UnknownAddress, RelayProblem.of(UnknownHostException(), true))
    assertEquals(RelayProblem.Offline, RelayProblem.of(UnknownHostException(), false))
    assertEquals(RelayProblem.Certificate, RelayProblem.of(SSLHandshakeException(""), true))
    assertEquals(RelayProblem.Timeout, RelayProblem.of(SocketTimeoutException(), true))
    assertEquals(RelayProblem.Other, RelayProblem.of(IOException(), true))
  }

  @Test
  fun `counts only failures of a relay that has worked`() {
    val start = RelayStats("https://relay.example", since = 1)
    assertNull(start.answeredPercent)
    assertFalse(start.isKnown)

    val notYet = start.afterFailure(5, RelayProblem.Refused)
    assertTrue(notYet.isKnown)
    assertNull(notYet.answeredPercent)

    val offline = start.afterAnswer(10, 80).afterFailure(20, RelayProblem.Offline)
    assertFalse(offline.isConnected)
    assertEquals(100.0, offline.answeredPercent!!, 0.0)

    val down = offline.afterFailure(30, RelayProblem.Refused)
    assertEquals(50.0, down.answeredPercent!!, 0.0)
    assertEquals(10L, down.lastAnswer)
    assertTrue(down.afterAnswer(40, 80).isConnected)
  }
}
