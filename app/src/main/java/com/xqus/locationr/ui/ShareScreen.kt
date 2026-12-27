package com.xqus.locationr.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xqus.locationr.R
import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Kind
import com.xqus.locationr.geo.PlaceList
import com.xqus.locationr.geo.Pois
import com.xqus.locationr.share.CardContent
import com.xqus.locationr.share.CardNumber
import com.xqus.locationr.share.CardShape
import com.xqus.locationr.share.CardTone
import com.xqus.locationr.share.Picture
import com.xqus.locationr.share.ShareCard
import com.xqus.locationr.share.ShareFacts
import com.xqus.locationr.share.Shareable
import com.xqus.locationr.share.mainWalks
import com.xqus.locationr.track.Insights
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.Visits
import com.xqus.locationr.vault.Zone
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Three steps to a picture: what to share, from when, and how it looks. */
@Composable
fun ShareScreen(history: History, wizard: ShareWizard, onZones: () -> Unit) {
  // Each step begins at its top.
  key(wizard.step) {
    Page {
      val geo = history.geo
      val insights = history.insights
      val zones = history.zones
      val visits = history.visits
      if (geo == null || insights == null || zones == null || visits == null) {
        Headline(stringResource(R.string.share_what))
        EmptyNote(stringResource(R.string.working))
        return@Page
      }
      if (insights.countries.isEmpty()) {
        Headline(stringResource(R.string.share_what))
        EmptyNote(stringResource(R.string.share_empty))
        KitCard { ZonesRow(zones.count { it.isPrivate }, onZones) }
        return@Page
      }
      BackHandler(wizard.step > 1) { wizard.step-- }
      Steps(wizard)
      if (wizard.step == 1) {
        WhatStep(wizard, zones, visits, onZones)
        return@Page
      }
      val held = rememberHeld(history, geo, insights, zones, visits.pois, wizard.period)
      if (wizard.step == 2) WhenStep(wizard, geo, held)
      else CardStep(wizard, geo, zones, held, onZones)
    }
  }
}

/** What a period holds, and what it was worked out from. */
private class Held(val zones: List<Zone>, val period: CardPeriod, val start: Long?, val facts: ShareFacts)

/** Null while it is worked out. Never something from before a zone became private. */
@Composable
private fun rememberHeld(
    history: History,
    geo: Geo,
    insights: Insights,
    zones: List<Zone>,
    pois: Pois,
    period: CardPeriod,
): Held? {
  val shareable by
      produceState<Pair<List<Zone>, Shareable>?>(null, insights, zones, pois) {
        value = zones to withContext(Dispatchers.Default) { Shareable(history.points, geo, insights, zones, pois) }
      }
  val held by
      produceState<Held?>(null, shareable, period) {
        val (from, source) = shareable ?: return@produceState
        val (first, end) = period.millis()
        value = withContext(Dispatchers.Default) { Held(from, period, source.start, source.facts(first, end)) }
      }
  return held?.takeIf { it.zones == zones && it.period == period }
}

@Composable
private fun Steps(wizard: ShareWizard) =
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (wizard.step > 1) {
          Row(
              Modifier.clickable(role = Role.Button) { wizard.step-- }.heightIn(min = 48.dp),
              Arrangement.spacedBy(6.dp),
              Alignment.CenterVertically,
          ) {
            Icon(painterResource(R.drawable.ic_back), null, Modifier.size(18.dp), Kit.trail)
            Text(
                stringResource(if (wizard.step == 2) R.string.share_what else R.string.share_when),
                style = Kit.label,
                color = Kit.trail,
            )
          }
        }
        Spacer(Modifier.weight(1f))
        Text(stringResource(R.string.step_of, wizard.step, STEPS), style = Kit.data, color = Kit.inkMuted)
      }
      Row(Modifier.clearAndSetSemantics {}, Arrangement.spacedBy(4.dp)) {
        for (step in 1..STEPS) {
          Box(
              Modifier.weight(1f)
                  .height(4.dp)
                  .clip(CircleShape)
                  .background(if (step <= wizard.step) Kit.trail else Kit.lineStrong),
          )
        }
      }
    }

@Composable
private fun WhatStep(wizard: ShareWizard, zones: List<Zone>, visits: Visits, onZones: () -> Unit) {
  var isPicking by remember { mutableStateOf(false) }
  val lists = visits.pois.lists
  LaunchedEffect(lists) {
    if (lists.none { it.id == wizard.listId }) wizard.listId = visits.bestList()?.id
    if (lists.isEmpty() && Thing.OneList in wizard.things) wizard.toggle(Thing.OneList)
  }
  val list = lists.firstOrNull { it.id == wizard.listId }
  Headline(stringResource(R.string.share_what))
  Text(stringResource(R.string.share_what_intro), style = Kit.body, color = Kit.inkMuted)
  KitCard {
    for (thing in Thing.entries.filter { it != Thing.OneList || list != null }) {
      if (thing.ordinal > 0) RowDivider()
      val isOn = thing in wizard.things
      val isEnabled = wizard.canAdd(thing)
      ChoiceRow(
          stringResource(thing.label),
          if (thing == Thing.OneList && list != null) list.name else stringResource(thing.hint),
          Modifier.toggleable(isOn, isEnabled, Role.Checkbox) { wizard.toggle(thing) },
          isEnabled,
      ) {
        Checkbox(isOn, null, enabled = isEnabled)
      }
      if (thing == Thing.OneList && isOn) {
        Text(
            stringResource(R.string.pick_other_list),
            Modifier.fillMaxWidth()
                .clickable(role = Role.Button) { isPicking = true }
                .heightIn(min = 48.dp)
                .padding(16.dp, 4.dp)
                .wrapContentHeight(),
            style = Kit.label,
            color = Kit.trail,
        )
      }
    }
  }
  Text(stringResource(R.string.things_chosen, wizard.things.size, Thing.MOST), style = Kit.data, color = Kit.inkMuted)
  PrimaryButton(
      stringResource(R.string.next_when),
      { wizard.step = 2 },
      Modifier.fillMaxWidth(),
      enabled = wizard.things.isNotEmpty(),
  )
  KitCard { ZonesRow(zones.count { it.isPrivate }, onZones) }
  if (isPicking) {
    ListDialog(visits, wizard.listId, { isPicking = false }) {
      wizard.listId = it
      wizard.pickedPicture = null
      isPicking = false
    }
  }
}

/** The one that the user has come furthest with. */
private fun Visits.bestList(): PlaceList? =
    pois.lists.indices.maxByOrNull { count(it).toDouble() / pois.members[it].size }?.let(pois.lists::get)

/** The lists with visits come first, because only they can be on a card. */
@Composable
private fun ListDialog(visits: Visits, picked: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
  val order = remember(visits) { visits.pois.lists.indices.sortedByDescending { visits.count(it) } }
  AlertDialog(
      onDismiss,
      title = { Text(stringResource(R.string.which_list), style = Kit.title) },
      text = {
        LazyColumn(Modifier.selectableGroup()) {
          items(order) { index ->
            val list = visits.pois.lists[index]
            ChoiceRow(
                list.name,
                stringResource(
                    R.string.x_of_y_visited,
                    Format.count(visits.count(index)),
                    Format.count(visits.pois.members[index].size),
                ),
                Modifier.selectable(list.id == picked, role = Role.RadioButton) { onPick(list.id) },
            ) {
              RadioButton(list.id == picked, null)
            }
          }
        }
      },
      confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel), style = Kit.label) } },
      containerColor = Kit.surfaceRaised,
  )
}

@Composable
private fun WhenStep(wizard: ShareWizard, geo: Geo, held: Held?) {
  var isPicking by remember { mutableStateOf(false) }
  val today = LocalDate.now()
  val month = CardPeriod.Month(Span.Month.start(today))
  val year = CardPeriod.Year(Span.Year.start(today))
  val days = wizard.period as? PickedDays

  Headline(stringResource(R.string.share_when))
  KitCard(Modifier.selectableGroup()) {
    PeriodRow(R.string.this_month, name(month), wizard.period == month) { wizard.period = month }
    RowDivider()
    PeriodRow(R.string.this_year, name(year), wizard.period == year) { wizard.period = year }
    RowDivider()
    PeriodRow(
        R.string.all_time,
        held?.start?.let { stringResource(R.string.recorded_since, Format.date(it)) } ?: stringResource(R.string.since_start),
        wizard.period == CardPeriod.All,
    ) {
      wizard.period = CardPeriod.All
    }
    RowDivider()
    PeriodRow(
        R.string.choose_dates,
        days?.let { name(it) } ?: stringResource(R.string.choose_dates_hint),
        days != null,
    ) {
      isPicking = true
    }
  }
  if (isPicking) {
    DaysDialog(days, onDismiss = { isPicking = false }) {
      wizard.period = it
      isPicking = false
    }
  }

  Text(stringResource(R.string.what_you_have, name(wizard.period)), Modifier.semantics { heading() }, style = Kit.label)
  if (held == null) {
    EmptyNote(stringResource(R.string.working))
  } else {
    KitCard {
      Thing.entries.filter { it in wizard.things }.forEachIndexed { i, thing ->
        if (i > 0) RowDivider()
        HeldRow(thing, geo, held.facts, wizard.listId)
      }
    }
  }
  PrimaryButton(
      stringResource(R.string.next_card),
      { wizard.step = 3 },
      Modifier.fillMaxWidth(),
      enabled = held != null && wizard.things.any { wizard.isIn(it, held.facts) },
  )
}

@Composable
private fun PeriodRow(title: Int, hint: String, isOn: Boolean, onPick: () -> Unit) =
    ChoiceRow(stringResource(title), hint, Modifier.selectable(isOn, role = Role.RadioButton, onClick = onPick)) {
      RadioButton(isOn, null)
    }

/** One thing the user picked, and how much of it there is. */
@Composable
private fun HeldRow(thing: Thing, geo: Geo, facts: ShareFacts, listId: String?) =
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(16.dp, 8.dp)
            .semantics(mergeDescendants = true) {},
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
      val isIn = thing.isIn(facts, listId)
      val new =
          when (thing) {
            Thing.Countries -> facts.newCountries.map { geo.countries[it].name }
            Thing.Cities -> facts.newCities.map { geo.cities[it].name }
            else -> emptyList()
          }
      Column(Modifier.weight(1f)) {
        val list = if (thing == Thing.OneList) facts.indexOf(listId)?.let { facts.pois.lists[it].name } else null
        Text(list ?: stringResource(thing.label), style = Kit.label)
        val hint =
            when {
              !isIn -> stringResource(R.string.left_off)
              new.isNotEmpty() -> stringResource(R.string.new_ones, new.size, new.sorted().joinToString())
              else -> null
            }
        if (hint != null) Text(hint, style = Kit.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
      }
      if (isIn) {
        Text(
            if (thing != Thing.Routes) valueOf(thing, facts, listId)
            else pluralStringResource(R.plurals.routes, facts.legs.size, facts.legs.size),
            style = Kit.data,
        )
      }
    }

private data class Choice(val held: Held, val content: CardContent, val tone: CardTone, val shape: CardShape)

private class Drawn(val choice: Choice, val bitmap: Bitmap)

@Composable
private fun ColumnScope.CardStep(wizard: ShareWizard, geo: Geo, zones: List<Zone>, held: Held?, onZones: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  Headline(stringResource(R.string.share_card))
  val facts = held?.facts
  // A zone that became private can leave nothing to show.
  if (facts != null && wizard.things.none { wizard.isIn(it, facts) }) {
    EmptyNote(stringResource(R.string.nothing_left))
    KitCard { ZonesRow(zones.count { it.isPrivate }, onZones) }
    return
  }

  val picture = facts?.let(wizard::picture)
  val content = facts?.let { cardContent(wizard, name(wizard.period), it, geo, wizard.picture(it)) }
  val choice =
      remember(held, wizard.things, wizard.listId, picture, wizard.tone, wizard.shape) {
        if (held == null || content == null) null else Choice(held, content, wizard.tone, wizard.shape)
      }
  var drawn by remember { mutableStateOf<Drawn?>(null) }
  var saved by remember { mutableStateOf<Pair<Choice, Uri>?>(null) }
  var isSaving by remember { mutableStateOf(false) }
  var hasFailed by remember { mutableStateOf(false) }
  LaunchedEffect(choice) {
    if (choice == null) return@LaunchedEffect
    val bitmap =
        withContext(Dispatchers.Default) { ShareCard.draw(context, geo, choice.content, choice.tone, choice.shape) }
    drawn = Drawn(choice, bitmap)
  }
  // What can be shared is only what fits the choices on the screen now.
  val card = drawn?.takeIf { it.choice == choice }

  // The frame has its size from the start, so the page does not jump when the card is drawn.
  Box(
      Modifier.align(Alignment.CenterHorizontally)
          .widthIn(max = wizard.shape.base.dp)
          .fillMaxWidth()
          .aspectRatio(ShareCard.WIDTH.toFloat() / wizard.shape.height)
          .clip(RoundedCornerShape(20.dp))
          .background(Kit.surfaceSunken),
  ) {
    drawn?.takeIf { it.choice.shape == wizard.shape }?.let {
      Image(it.bitmap.asImageBitmap(), stringResource(R.string.card_preview), Modifier.fillMaxSize())
    }
  }
  Labelled(R.string.card_shape) {
    Segmented(
        listOf(
            CardShape.Square to stringResource(R.string.shape_square),
            CardShape.Story to stringResource(R.string.shape_story),
        ),
        wizard.shape,
    ) {
      wizard.shape = it
    }
  }
  Labelled(R.string.card_style) {
    Segmented(
        listOf(
            CardTone.Voyage to stringResource(R.string.tone_voyage),
            CardTone.Trail to stringResource(R.string.tone_trail),
            CardTone.Night to stringResource(R.string.tone_night),
            CardTone.Paper to stringResource(R.string.tone_paper),
        ),
        wizard.tone,
    ) {
      wizard.tone = it
    }
  }
  if (facts != null && picture != null) {
    Labelled(R.string.card_picture) {
      Segmented(wizard.pictures(facts).map { it to stringResource(it.label) }, picture) { wizard.pickedPicture = it }
      if (picture == CardPicture.Routes) Text(stringResource(R.string.routes_note), style = Kit.caption)
    }
  }
  KitCard { ZonesRow(zones.count { it.isPrivate }, onZones) }
  if (hasFailed) Text(stringResource(R.string.save_failed), style = Kit.body, color = Kit.danger)
  PrimaryButton(
      stringResource(R.string.share_picture),
      {
        val ready = card ?: return@PrimaryButton
        saved?.takeIf { it.first == ready.choice }?.let { return@PrimaryButton context.share(it.second) }
        isSaving = true
        scope.launch {
          try {
            val uri = withContext(Dispatchers.IO) { ShareCard.save(context, ready.bitmap) }
            saved = ready.choice to uri
            hasFailed = false
            context.share(uri)
          } catch (_: IOException) {
            hasFailed = true
          } catch (_: IllegalStateException) {
            hasFailed = true
          }
          isSaving = false
        }
      },
      Modifier.fillMaxWidth(),
      enabled = card != null && !isSaving,
  )
  Text(stringResource(R.string.share_saves), style = Kit.caption)
}

@Composable
private fun Labelled(label: Int, content: @Composable ColumnScope.() -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(stringResource(label), style = Kit.label)
      content()
    }

@Composable
private fun ChoiceRow(
    title: String,
    hint: String,
    modifier: Modifier,
    isEnabled: Boolean = true,
    mark: @Composable () -> Unit,
) =
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).padding(16.dp, 8.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
      Column(Modifier.weight(1f)) {
        Text(title, style = Kit.label, color = if (isEnabled) Kit.ink else Kit.inkMuted)
        Text(hint, style = Kit.caption)
      }
      mark()
    }

/** Private zones have no switch here, because they are never on a card. */
@Composable
private fun ZonesRow(privateCount: Int, onOpen: () -> Unit) =
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).heightIn(min = 64.dp).padding(16.dp, 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.private_zones), style = Kit.label)
        Text(
            if (privateCount == 0) stringResource(R.string.private_zones_none)
            else pluralStringResource(R.plurals.private_zones_count, privateCount, privateCount),
            style = Kit.caption,
        )
      }
      Text(stringResource(R.string.manage), style = Kit.label, color = Kit.trail)
    }

@Composable
private fun name(period: CardPeriod): String =
    when (period) {
      is CardPeriod.Month -> Span.Month.format(period.start)
      is CardPeriod.Year -> Span.Year.format(period.start)
      is PickedDays -> period.format()
      CardPeriod.All -> stringResource(R.string.all_time)
    }

@Composable
private fun valueOf(thing: Thing, facts: ShareFacts, listId: String?): String =
    when (thing) {
      Thing.Countries -> Format.count(facts.countries.size)
      Thing.Cities -> Format.count(facts.cities.size)
      Thing.Walked -> Tracks.formatDistance(facts.walkedMeters)
      Thing.Travelled -> Tracks.formatDistance(facts.travelledMeters)
      Thing.Peaks -> Format.count(facts.peakCount)
      Thing.Places -> Format.count(facts.visited.size)
      Thing.OneList ->
          facts.indexOf(listId)?.let {
            stringResource(R.string.card_x_of_y, Format.count(facts.countOn(it)), Format.count(facts.pois.members[it].size))
          } ?: ""
      Thing.Routes -> ""
    }

@Composable
private fun cardContent(
    wizard: ShareWizard,
    period: String,
    facts: ShareFacts,
    geo: Geo,
    picture: CardPicture,
): CardContent {
  val things = wizard.things
  val shown = Thing.entries.filter { it in things && it != Thing.Routes && wizard.isIn(it, facts) }
  // A single city says more with its name than as "1".
  val onlyCity = facts.cities.entries.singleOrNull()?.takeIf { shown == listOf(Thing.Cities) }
  val numbers =
      if (onlyCity != null) {
        val city = geo.cities[onlyCity.key]
        // The outline is counted by the middle of each square, so a small place can end up a square over.
        val percent = Format.percent((100.0 * onlyCity.value.size / city.cells).coerceAtMost(100.0))
        val label = if (onlyCity.key in facts.newCities) R.string.card_new_city else R.string.card_city
        listOf(CardNumber(city.name, stringResource(label, percent)))
      } else {
        shown.map { CardNumber(valueOf(it, facts, wizard.listId), labelOf(it, facts, wizard.listId)) }
      }
  return CardContent(
      period,
      numbers,
      when (picture) {
        CardPicture.Map ->
            if (onlyCity != null) Picture.OneCity(geo.cities[onlyCity.key], onlyCity.value)
            else Picture.Countries(facts.countries)
        CardPicture.Routes -> {
          val isAll = Thing.Routes in things || Thing.Travelled in things
          val legs = if (isAll) facts.legs else facts.legs.mainWalks().ifEmpty { facts.legs }
          val marked =
              facts.marked.filter { Thing.Places in things || Thing.Peaks in things && it.kind == Kind.Peak }
          Picture.Routes(legs, marked)
        }
        CardPicture.Places ->
            Picture.OneList(
                facts.indexOf(wizard.listId)?.let(facts.pois.members::get).orEmpty().map {
                  facts.pois.places[it].kind to (it in facts.visited)
                },
            )
        CardPicture.None -> null
      },
  )
}

@Composable
private fun labelOf(thing: Thing, facts: ShareFacts, listId: String?): String =
    when (thing) {
      Thing.Countries -> pluralStringResource(R.plurals.card_countries, facts.countries.size)
      Thing.Cities -> pluralStringResource(R.plurals.card_cities, facts.cities.size)
      Thing.Walked -> stringResource(R.string.card_walked)
      Thing.Travelled -> stringResource(R.string.card_travelled)
      Thing.Peaks -> pluralStringResource(R.plurals.card_peaks, facts.peakCount)
      Thing.Places -> pluralStringResource(R.plurals.card_places, facts.visited.size)
      Thing.OneList -> facts.indexOf(listId)?.let { facts.pois.lists[it].name } ?: ""
      Thing.Routes -> ""
    }

private const val STEPS = 3

private fun Context.share(uri: Uri) =
    startActivity(
        Intent.createChooser(
            Intent(Intent.ACTION_SEND)
                .setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            null,
        ),
    )
