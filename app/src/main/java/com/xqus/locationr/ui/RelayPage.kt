package com.xqus.locationr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.xqus.locationr.R
import com.xqus.locationr.live.Relay
import com.xqus.locationr.live.RelayProblem
import com.xqus.locationr.live.RelayStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What is known about the relay the phone uses now, or null. */
@Composable
fun relayStats(friends: Friends): RelayStats? {
  val stats by friends.monitor.stats.collectAsStateWithLifecycle()
  return stats?.takeIf { Relay.isSame(it.address, friends.settings.relay) }
}

/** "Connected", "Not connected" or "Checking". */
@Composable
fun relayState(stats: RelayStats?): String =
    stringResource(
        when {
          stats == null || !stats.isKnown -> R.string.relay_checking
          stats.isConnected -> R.string.relay_connected
          stats.problem == RelayProblem.Offline -> R.string.relay_phone_offline
          else -> R.string.relay_not_connected
        },
    )

fun relayColor(stats: RelayStats?): Color =
    when {
      stats == null || !stats.isKnown || stats.problem == RelayProblem.Offline -> Kit.lineStrong
      stats.isConnected -> Kit.trail
      else -> Kit.danger
    }

/** Whether the relay answers, and what has passed through it. */
@Composable
fun RelayPage(friends: Friends, onChange: () -> Unit, onBack: () -> Unit) =
    SubPage(stringResource(R.string.relay), onBack) {
      val scope = rememberCoroutineScope()
      val stats = relayStats(friends)
      var isAsking by remember { mutableStateOf(false) }
      suspend fun check() = withContext(Dispatchers.IO) { friends.monitor.check() }
      val lifecycle = LocalLifecycleOwner.current.lifecycle
      LaunchedEffect(friends.settings.relay) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
          check()
          while (true) {
            delay(15_000)
            // Once a minute is enough while it works.
            if (friends.monitor.needsCheck()) check()
          }
        }
      }

      KitCard {
        Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(6.dp)) {
          Row(
              Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
              Arrangement.spacedBy(10.dp),
              Alignment.CenterVertically,
          ) {
            Dot(relayColor(stats))
            Text(relayState(stats), style = Kit.rowTitle)
          }
          stats?.takeIf { it.isKnown }?.problem?.let { Text(explain(it), style = Kit.body) }
          Text(friends.settings.relay, style = Kit.caption)
        }
      }

      Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        StatTile(
            stringResource(R.string.relay_response),
            stats?.responseMillis?.let { stringResource(R.string.milliseconds, it) } ?: NOTHING,
            R.drawable.ic_clock,
            Tone.Lake,
            Modifier.weight(1f),
        )
        StatTile(
            stringResource(R.string.relay_answered),
            stats?.answeredPercent?.let(Format::percent) ?: NOTHING,
            R.drawable.ic_check,
            Tone.Trail,
            Modifier.weight(1f),
        )
      }
      Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        StatTile(
            stringResource(R.string.relay_sent),
            Format.count(stats?.sent ?: 0),
            R.drawable.ic_position,
            Tone.Voyage,
            Modifier.weight(1f),
        )
        StatTile(
            stringResource(R.string.relay_received),
            Format.count(stats?.received ?: 0),
            R.drawable.ic_friends,
            Tone.Summit,
            Modifier.weight(1f),
        )
      }
      if (stats?.answeredPercent != null) {
        val requests = stats.answered + stats.failed
        Text(
            stringResource(
                R.string.relay_counted,
                Format.count(stats.answered),
                Format.count(requests),
                Format.date(stats.since),
            ),
            style = Kit.caption,
        )
        if (stats.lastAnswer > 0) {
          val time = "${Format.date(stats.lastAnswer)}, ${Format.time(stats.lastAnswer)}"
          Text(stringResource(R.string.relay_last_answer, time), style = Kit.caption)
        }
      }
      PrimaryButton(
          stringResource(if (isAsking) R.string.relay_checking else R.string.relay_check),
          {
            isAsking = true
            scope.launch {
              check()
              isAsking = false
            }
          },
          Modifier.fillMaxWidth(),
          enabled = !isAsking,
      )
      QuietButton(stringResource(R.string.relay_change), onChange, Modifier.fillMaxWidth())
    }

@Composable
private fun explain(problem: RelayProblem): String =
    when (problem) {
      RelayProblem.Offline -> stringResource(R.string.problem_offline)
      RelayProblem.UnknownAddress -> stringResource(R.string.problem_unknown_address)
      RelayProblem.Certificate -> stringResource(R.string.problem_certificate)
      RelayProblem.Timeout -> stringResource(R.string.problem_timeout)
      RelayProblem.Refused -> stringResource(R.string.problem_refused)
      RelayProblem.Other -> stringResource(R.string.problem_other)
      is RelayProblem.WrongAnswer ->
          stringResource(
              when (problem.code) {
                429 -> R.string.problem_too_many
                in 500..599 -> R.string.problem_server
                else -> R.string.problem_not_a_relay
              },
              problem.code,
          )
    }

@Composable
fun Dot(color: Color, modifier: Modifier = Modifier) =
    Box(modifier.size(14.dp).background(color, CircleShape).border(2.dp, Kit.surfaceRaised, CircleShape))

private const val NOTHING = "–"
