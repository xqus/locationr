package com.xqus.locationr.live

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.content.edit
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Why the last request to the relay failed. */
sealed interface RelayProblem {
  /** The phone has no network, which says nothing about the relay. */
  data object Offline : RelayProblem

  data object UnknownAddress : RelayProblem

  data object Certificate : RelayProblem

  data object Timeout : RelayProblem

  data object Refused : RelayProblem

  data class WrongAnswer(val code: Int) : RelayProblem

  data object Other : RelayProblem

  companion object {
    fun of(error: IOException, isOnline: Boolean): RelayProblem =
        when {
          error is WrongAnswerException -> WrongAnswer(error.code)
          !isOnline -> Offline
          error is UnknownHostException -> UnknownAddress
          error is SSLException -> Certificate
          error is SocketTimeoutException -> Timeout
          error is ConnectException -> Refused
          else -> Other
        }
  }
}

/** What this phone knows about its relay. The numbers are counted here and not by the relay. */
data class RelayStats(
    val address: String,
    /** When the counting started. */
    val since: Long,
    val sent: Int = 0,
    val received: Int = 0,
    val answered: Int = 0,
    val failed: Int = 0,
    /** 0 if it never answered. */
    val lastAnswer: Long = 0,
    /** When the state below was found, or 0 if it is not known now. */
    val checkedAt: Long = 0,
    val responseMillis: Long? = null,
    val problem: RelayProblem? = null,
) {
  val isKnown
    get() = checkedAt > 0

  val isConnected
    get() = isKnown && problem == null

  /** Null before the first request. */
  val answeredPercent: Double?
    get() = if (answered + failed == 0) null else 100.0 * answered / (answered + failed)

  fun afterAnswer(time: Long, millis: Long) =
      copy(answered = answered + 1, lastAnswer = time, checkedAt = time, responseMillis = millis, problem = null)

  fun afterFailure(time: Long, problem: RelayProblem) =
      copy(
          // Attempts before it first worked are about setting it up, not about how reliable it is.
          failed = if (problem == RelayProblem.Offline || lastAnswer == 0L) failed else failed + 1,
          checkedAt = time,
          responseMillis = null,
          problem = problem,
      )
}

/** Watches every request to the relay of this phone. Friends' other relays are not counted. */
class RelayMonitor(context: Context, private val settings: Settings) {
  private val prefs = context.getSharedPreferences("relay_stats", Context.MODE_PRIVATE)
  private val network = context.getSystemService(ConnectivityManager::class.java)
  /** When the newest counted message of each friend was sent, because the relay hands it out many times. */
  private val newest = HashMap<String, Long>()

  private var savedAt = 0L
  private val _stats = MutableStateFlow(read())

  /** Null until the relay was used. It can be about an earlier relay, see [RelayStats.address]. */
  val stats: StateFlow<RelayStats?> = _stats

  /** A relay whose answers are counted if it is the one of this phone. */
  fun relay(address: String) =
      Relay(address) { millis, error ->
        change(address) {
          val time = System.currentTimeMillis()
          if (error == null) it.afterAnswer(time, millis)
          else it.afterFailure(time, RelayProblem.of(error, isOnline()))
        }
      }

  /** Like [relay], for an answer that stays open. Its failures are not counted, because [relay] is asked instead. */
  fun stream(address: String, mailboxes: List<ByteArray>) =
      RelayStream(address, mailboxes) { millis ->
        change(address) {
          val time = System.currentTimeMillis()
          if (millis != null) it.afterAnswer(time, millis) else it.copy(lastAnswer = time, checkedAt = time, problem = null)
        }
      }

  /** The network in use, or null, and each one after it. */
  fun networks(): Flow<Network?> =
      callbackFlow {
            trySend(network.activeNetwork)
            val callback =
                object : ConnectivityManager.NetworkCallback() {
                  override fun onAvailable(network: Network) {
                    trySend(network)
                  }

                  override fun onLost(network: Network) {
                    trySend(null)
                  }
                }
            network.registerDefaultNetworkCallback(callback)
            awaitClose { network.unregisterNetworkCallback(callback) }
          }
          .distinctUntilChanged()

  fun isOnline() = network.activeNetwork != null

  fun onSent(address: String) = change(address) { it.copy(sent = it.sent + 1) }

  @Synchronized
  fun onReceived(address: String, friendId: String, sentAt: Long) {
    if (sentAt <= (newest[friendId] ?: 0)) return
    newest[friendId] = sentAt
    change(address) { it.copy(received = it.received + 1) }
  }

  /** Asks the relay whether it is there. Waits for the network. */
  fun check() {
    val address = settings.relay
    if (address.isEmpty()) return
    if (!isOnline()) {
      change(address) { it.afterFailure(System.currentTimeMillis(), RelayProblem.Offline) }
      return
    }
    // What was true a while ago should not be shown as true while waiting for the answer.
    change(address) { if (System.currentTimeMillis() - it.checkedAt > OLD) it.copy(checkedAt = 0) else it }
    try {
      relay(address).health()
    } catch (_: IOException) {
      // Already counted.
    }
  }

  /** True if nothing was heard for a minute, or for some seconds after a request failed. */
  fun needsCheck(): Boolean {
    val address = settings.relay
    if (address.isEmpty()) return false
    val current = _stats.value?.takeIf { Relay.isSame(it.address, address) } ?: return true
    val wait = if (current.isConnected) MINUTE else SOON
    return System.currentTimeMillis() - current.checkedAt >= wait
  }

  @Synchronized
  fun clear() {
    newest.clear()
    _stats.value = null
    prefs.edit { clear() }
  }

  @Synchronized
  private fun change(address: String, edit: (RelayStats) -> RelayStats) {
    if (address.isEmpty() || !Relay.isSame(address, settings.relay)) return
    val current = _stats.value?.takeIf { Relay.isSame(it.address, address) } ?: RelayStats(address, System.currentTimeMillis())
    _stats.value = edit(current)
    // The numbers change with every request, and storing them each time would cost battery.
    if (System.currentTimeMillis() - savedAt >= MINUTE) save()
  }

  /** Stores the numbers. */
  @Synchronized
  fun save() {
    val next = _stats.value ?: return
    savedAt = System.currentTimeMillis()
    prefs.edit {
      putString("address", next.address)
      putLong("since", next.since)
      putInt("sent", next.sent)
      putInt("received", next.received)
      putInt("answered", next.answered)
      putInt("failed", next.failed)
      putLong("last_answer", next.lastAnswer)
    }
  }

  private fun read(): RelayStats? {
    val address = prefs.getString("address", null) ?: return null
    return RelayStats(
        address,
        since = prefs.getLong("since", 0),
        sent = prefs.getInt("sent", 0),
        received = prefs.getInt("received", 0),
        answered = prefs.getInt("answered", 0),
        failed = prefs.getInt("failed", 0),
        lastAnswer = prefs.getLong("last_answer", 0),
    )
  }

  private companion object {
    /** A little less, so that a check every 15 seconds does not just miss it. */
    const val MINUTE = 55_000L
    const val SOON = 10_000L
    const val OLD = 120_000L
  }
}
