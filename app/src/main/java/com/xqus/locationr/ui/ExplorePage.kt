package com.xqus.locationr.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xqus.locationr.LocationrApp
import com.xqus.locationr.R
import com.xqus.locationr.geo.Kind
import com.xqus.locationr.geo.Poi
import com.xqus.locationr.geo.plain
import com.xqus.locationr.lists.ListEntry
import com.xqus.locationr.lists.ListIndex
import com.xqus.locationr.lists.MyList
import com.xqus.locationr.lists.PlaceLists
import com.xqus.locationr.lists.hasWords
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.Visits
import com.xqus.locationr.track.distanceMeters
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The pages of the place lists. */
sealed interface Explore {
  /** Where the back button leads. */
  val back: Explore
    get() = Start

  data object Start : Explore

  /** All the lists that the user has. */
  data object Mine : Explore

  /** The lists that can be added. */
  data object Find : Explore

  data class One(val id: String, /** Added a moment ago. */ val isNew: Boolean = false, override val back: Explore = Start) :
      Explore
}

private const val FEW_LISTS = 5
private const val CLOSEST = 5
private const val NEAR_METERS = 100_000.0
private const val MAX_FOUND = 20
private const val ROWS = 30

/** A search waits this long for the next letter. */
private const val TYPING_MILLIS = 200L

@Composable
internal fun ExplorePage(
    history: History,
    here: Pair<Double, Double>?,
    page: Explore,
    onPage: (Explore) -> Unit,
    onPlace: (Poi) -> Unit,
) {
  val lists = history.lists
  val visits = history.visits
  if (lists == null || visits == null) {
    EmptyNote(stringResource(R.string.working))
    return
  }
  when (page) {
    Explore.Start -> Start(lists, visits, here, onPage, onPlace)
    Explore.Mine -> {
      BackLink(R.string.places_to_visit) { onPage(page.back) }
      Headline(stringResource(R.string.your_lists))
      val sorted = sortedLists(lists, here) ?: return
      ListRows(sorted, visits) { onPage(Explore.One(it, back = Explore.Mine)) }
    }
    Explore.Find -> Find(lists, here, onPage)
    is Explore.One -> One(lists, visits, here, page, onPage, onPlace)
  }
}

/** The one with the closest place first. Null until worked out. */
@Composable
private fun sortedLists(lists: List<MyList>, here: Pair<Double, Double>?): List<MyList>? {
  val order by
      produceState<Map<String, Double>?>(null, lists.map { it.list }, here) {
        value =
            withContext(Dispatchers.Default) {
              lists.associate { mine ->
                mine.list.id to
                    (here?.let { (latitude, longitude) ->
                      mine.list.places.minOf { distanceMeters(latitude, longitude, it.latitude, it.longitude) }
                    } ?: 0.0)
              }
            }
      }
  return order?.let { meters -> lists.sortedWith(compareBy({ meters[it.list.id] ?: 0.0 }, { it.list.name })) }
}

@Composable
private fun Start(
    lists: List<MyList>,
    visits: Visits,
    here: Pair<Double, Double>?,
    onPage: (Explore) -> Unit,
    onPlace: (Poi) -> Unit,
) {
  Headline(stringResource(R.string.places_to_visit))
  if (lists.isEmpty()) {
    Text(stringResource(R.string.no_lists), style = Kit.body)
    PrimaryButton(stringResource(R.string.find_lists), { onPage(Explore.Find) }, Modifier.fillMaxWidth())
    return
  }
  var query by remember { mutableStateOf("") }
  SearchField(query, stringResource(R.string.search_places)) { query = it }
  if (query.isNotBlank()) {
    Found(query, lists, visits, here, onPage, onPlace)
    return
  }
  Text(stringResource(R.string.your_lists), style = Kit.title)
  val sorted = sortedLists(lists, here)
  if (sorted != null) ListRows(sorted.take(FEW_LISTS), visits) { onPage(Explore.One(it)) }
  KitCard {
    if (lists.size > FEW_LISTS) {
      OpenRow(stringResource(R.string.all_your_lists, lists.size)) { onPage(Explore.Mine) }
      RowDivider()
    }
    OpenRow(stringResource(R.string.find_more_lists)) { onPage(Explore.Find) }
  }

  Text(stringResource(R.string.closest_to_you), style = Kit.title)
  if (here == null) {
    EmptyNote(stringResource(R.string.closest_unknown))
    return
  }
  val on = lists.filter { it.isOn }.map { it.list }
  val closest by
      produceState<List<Pair<Int, Double>>?>(null, visits.pois, on, here) {
        value =
            withContext(Dispatchers.Default) {
              visits.pois.nearest(here.first, here.second, CLOSEST, NEAR_METERS, visits.pois.on(on))
            }
      }
  closest?.let { places ->
    if (places.isEmpty()) EmptyNote(stringResource(R.string.closest_none))
    else PlaceRows(places, visits, showsList = true, onPlace)
  }
}

/** What a search on the first page finds: places on the lists of the user, and the lists themselves. */
@Composable
private fun Found(
    query: String,
    lists: List<MyList>,
    visits: Visits,
    here: Pair<Double, Double>?,
    onPage: (Explore) -> Unit,
    onPlace: (Poi) -> Unit,
) {
  val foundLists = remember(query, lists) { lists.filter { hasWords(plain("${it.list.name} ${it.list.description}"), query) }.take(FEW_LISTS) }
  val foundPlaces by
      produceState<List<Pair<Int, Double?>>?>(null, query, visits.pois, here) {
        delay(TYPING_MILLIS)
        value = withContext(Dispatchers.Default) { search(visits, visits.pois.places.indices, query, here) }
      }
  if (foundLists.isNotEmpty()) {
    Text(stringResource(R.string.your_lists), style = Kit.title)
    ListRows(foundLists, visits) { onPage(Explore.One(it)) }
  }
  val places = foundPlaces ?: return
  if (places.isNotEmpty()) {
    Text(stringResource(R.string.places), style = Kit.title)
    PlaceRows(places.take(MAX_FOUND), visits, showsList = true, onPlace)
  }
  if (places.isEmpty() && foundLists.isEmpty()) EmptyNote(stringResource(R.string.nothing_found))
  KitCard { OpenRow(stringResource(R.string.find_more_lists)) { onPage(Explore.Find) } }
}

/** The closest first, or without a position by name. */
private fun search(
    visits: Visits,
    among: Iterable<Int>,
    query: String,
    here: Pair<Double, Double>?,
): List<Pair<Int, Double?>> {
  val places = visits.pois.places
  val wanted = plain(query)
  return among
      .filter { wanted.isEmpty() || wanted in visits.pois.plainNames[it] }
      .map { index ->
        index to here?.let { distanceMeters(it.first, it.second, places[index].latitude, places[index].longitude) }
      }
      .sortedWith(compareBy({ it.second ?: 0.0 }, { places[it.first].name }))
}

@Composable
private fun Find(lists: List<MyList>, here: Pair<Double, Double>?, onPage: (Explore) -> Unit) {
  val context = LocalContext.current
  val store = (context.applicationContext as LocationrApp).lists
  val scope = rememberCoroutineScope()
  val index by store.index.collectAsState()
  var query by remember { mutableStateOf("") }
  /** How many times the user has asked for the lists. */
  var tries by remember { mutableIntStateOf(0) }
  var isLoading by remember { mutableStateOf(true) }
  var hasFailed by remember { mutableStateOf(false) }
  /** The id of the list that is being downloaded. */
  var adding by remember { mutableStateOf<String?>(null) }
  var notAdded by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(tries) {
    isLoading = true
    hasFailed = false
    try {
      store.refresh()
    } catch (_: IOException) {
      hasFailed = true
    }
    isLoading = false
  }

  BackLink(R.string.places_to_visit) { onPage(Explore.Find.back) }
  Headline(stringResource(R.string.find_lists))
  SearchField(query, stringResource(R.string.search_lists)) { query = it }
  Text(stringResource(R.string.find_lists_note), style = Kit.caption)
  if (hasFailed) {
    EmptyNote(stringResource(R.string.lists_failed))
    QuietButton(stringResource(R.string.try_again), { tries++ })
  }
  val mine = lists.map { it.list.id }.toSet()
  val found = remember(index, mine, query, here) { ListIndex.search(index.filter { it.id !in mine }, query, here) }
  when {
    found.isNotEmpty() ->
        KitCard {
          found.take(ROWS).forEachIndexed { i, (entry, meters) ->
            if (i > 0) RowDivider()
            EntryRow(entry, meters, isAdding = adding == entry.id, hasFailed = notAdded == entry.id) {
              if (adding == null) {
                adding = entry.id
                notAdded = null
                scope.launch {
                  try {
                    store.add(entry)
                    onPage(Explore.One(entry.id, isNew = true, back = Explore.Find))
                  } catch (_: IOException) {
                    notAdded = entry.id
                  }
                  adding = null
                }
              }
            }
          }
        }
    isLoading -> EmptyNote(stringResource(R.string.getting_lists))
    query.isNotBlank() -> EmptyNote(stringResource(R.string.nothing_found))
    !hasFailed -> EmptyNote(stringResource(R.string.has_all_lists))
  }
  KitCard { OpenRow(stringResource(R.string.make_list), stringResource(R.string.make_list_hint)) { context.openWeb(PlaceLists.HOW_TO) } }
}

@Composable
private fun EntryRow(entry: ListEntry, meters: Double?, isAdding: Boolean, hasFailed: Boolean, onAdd: () -> Unit) =
    Row(
        Modifier.fillMaxWidth().padding(16.dp, 10.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
      Icon(painterResource(entry.kind.icon), null, Modifier.size(24.dp), Kit.inkMuted)
      Column(Modifier.weight(1f)) {
        Text(entry.name, style = Kit.rowTitle)
        val places = pluralStringResource(R.plurals.x_places, entry.places, Format.count(entry.places))
        Text(
            if (meters == null) places
            else stringResource(R.string.places_closest, places, Tracks.formatDistance(meters)),
            style = Kit.caption,
        )
        if (hasFailed) Text(stringResource(R.string.list_failed), style = Kit.caption, color = Kit.danger)
      }
      QuietButton(stringResource(if (isAdding) R.string.adding else R.string.add), onAdd)
    }

@Composable
private fun One(
    lists: List<MyList>,
    visits: Visits,
    here: Pair<Double, Double>?,
    page: Explore.One,
    onPage: (Explore) -> Unit,
    onPlace: (Poi) -> Unit,
) {
  val context = LocalContext.current
  val store = (context.applicationContext as LocationrApp).lists
  val scope = rememberCoroutineScope()
  BackLink(
      when (page.back) {
        Explore.Find -> R.string.find_lists
        Explore.Mine -> R.string.your_lists
        else -> R.string.places_to_visit
      },
  ) {
    onPage(page.back)
  }
  val mine = lists.firstOrNull { it.list.id == page.id } ?: return
  val list = mine.list
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Headline(list.name)
    if (list.description.isNotEmpty()) Text(list.description, style = Kit.body)
    if (list.source.isNotEmpty()) Text(list.source, style = Kit.caption)
  }
  // The visits come a moment after the list was added.
  val index = visits.pois.lists.indexOf(list)
  if (index < 0) {
    EmptyNote(stringResource(R.string.checking_history))
    return
  }
  val members = visits.pois.members[index]
  val visited = members.filter { it in visits.byPlace }
  CoverageBar(
      stringResource(R.string.visited),
      100.0 * visited.size / members.size,
      stringResource(R.string.x_of_y, Format.count(visited.size), Format.count(members.size)),
      Tone.Summit,
  )
  if (page.isNew) {
    val before = if (visited.isEmpty()) "" else " " + stringResource(R.string.already_visited, visited.size)
    Badge(stringResource(R.string.added) + before, Tone.Trail, R.drawable.ic_check)
  }
  KitCard {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(mine.isOn, role = Role.Switch) { scope.launch { store.setOn(list.id, it) } }
            .padding(16.dp, 12.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
      Text(stringResource(R.string.show_on_map), Modifier.weight(1f), style = Kit.rowTitle)
      LakeSwitch(mine.isOn)
    }
    RowDivider()
    OpenRow(stringResource(R.string.remove_list), stringResource(R.string.remove_list_hint)) {
      scope.launch {
        store.remove(list.id)
        onPage(page.back)
      }
    }
  }

  var query by remember { mutableStateOf("") }
  if (members.size > ROWS) SearchField(query, stringResource(R.string.search_list)) { query = it }
  var onlyVisited by remember { mutableStateOf(false) }
  if (visited.isNotEmpty() && visited.size < members.size) {
    val options = listOf(false to stringResource(R.string.all_places), true to stringResource(R.string.visited))
    Segmented(options, onlyVisited) { onlyVisited = it }
  }
  val found by
      produceState<List<Pair<Int, Double?>>?>(null, visits, query, onlyVisited, here) {
        if (query.isNotEmpty()) delay(TYPING_MILLIS)
        value =
            withContext(Dispatchers.Default) {
              val places = search(visits, if (onlyVisited) visited else members, query, here)
              // The latest first, as in a diary.
              if (onlyVisited) places.sortedByDescending { visits.byPlace.getValue(it.first).first } else places
            }
      }
  var count by remember(query, onlyVisited) { mutableIntStateOf(ROWS) }
  found?.let { places ->
    if (places.isEmpty()) EmptyNote(stringResource(R.string.nothing_found))
    else PlaceRows(places.take(count), visits, showsList = false, onPlace)
    if (places.size > count) {
      QuietButton(stringResource(R.string.show_more), { count += ROWS }, Modifier.fillMaxWidth())
    }
  }
  if (list.places.any { it.height != null && !it.isExact }) {
    Text(stringResource(R.string.heights_note), style = Kit.caption)
  }
  KitCard {
    OpenRow(stringResource(R.string.suggest_change), stringResource(R.string.suggest_change_hint)) {
      context.openWeb(PlaceLists.sourceOf(list.id))
    }
  }
}

@Composable
private fun ListRows(lists: List<MyList>, visits: Visits, onOpen: (String) -> Unit) {
  if (lists.isEmpty()) return
  val store = (LocalContext.current.applicationContext as LocationrApp).lists
  val scope = rememberCoroutineScope()
  KitCard {
    lists.forEachIndexed { i, mine ->
      if (i > 0) RowDivider()
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f)
                .clickable { onOpen(mine.list.id) }
                .heightIn(min = 64.dp)
                .padding(start = 16.dp, top = 8.dp, bottom = 8.dp)
                .semantics(mergeDescendants = true) {},
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
          Icon(painterResource(mine.list.kind.icon), null, Modifier.size(24.dp), if (mine.isOn) Kit.ink else Kit.inkMuted)
          Column(Modifier.weight(1f)) {
            Text(mine.list.name, style = Kit.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val index = visits.pois.lists.indexOf(mine.list)
            if (index >= 0) Text(progress(visits, index), style = Kit.caption)
          }
        }
        val label = stringResource(R.string.show_list_on_map, mine.list.name)
        Row(
            Modifier.toggleable(mine.isOn, role = Role.Switch) { scope.launch { store.setOn(mine.list.id, it) } }
                .semantics { contentDescription = label }
                .heightIn(min = 64.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
          LakeSwitch(mine.isOn)
        }
      }
    }
  }
}

/** @param places indexes with the distance in meters, if it is known */
@Composable
private fun PlaceRows(places: List<Pair<Int, Double?>>, visits: Visits, showsList: Boolean, onPlace: (Poi) -> Unit) =
    KitCard {
      places.forEachIndexed { i, (index, meters) ->
        if (i > 0) RowDivider()
        val place = visits.pois.places[index]
        val visit = visits.byPlace[index]
        val status =
            if (visit != null) stringResource(R.string.visited_on, Format.date(visit.first))
            else stringResource(R.string.not_visited).takeIf { !showsList }
        val list = visits.pois.lists[visits.pois.listOf(index)].name.takeIf { showsList }
        val height =
            place.height
                ?.takeIf { place.kind == Kind.Peak && !showsList }
                ?.let { stringResource(if (place.isExact) R.string.meters else R.string.about_meters, it) }
        PlaceRow(
            place.name,
            place.kind.icon,
            Tone.Summit,
            listOfNotNull(list, status, height).joinToString(" · "),
            meters?.let(Tracks::formatDistance),
            isReached = visit != null,
            onClick = { onPlace(place) },
        )
      }
    }

@Composable
private fun SearchField(query: String, label: String, onChange: (String) -> Unit) =
    OutlinedTextField(
        query,
        { onChange(it.take(60)) },
        Modifier.fillMaxWidth(),
        placeholder = { Text(label, style = Kit.body, color = Kit.inkMuted) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), null, Modifier.size(20.dp), Kit.inkMuted) },
        singleLine = true,
        shape = CircleShape,
    )

@Composable
private fun OpenRow(title: String, hint: String? = null, onClick: () -> Unit) =
    Row(
        Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(16.dp, 10.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
      Column(Modifier.weight(1f)) {
        Text(title, style = Kit.label)
        if (hint != null) Text(hint, style = Kit.caption)
      }
      Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(18.dp), Kit.inkMuted)
    }

@Composable
internal fun BackLink(label: Int, onBack: () -> Unit) =
    Row(
        Modifier.clickable(role = Role.Button, onClick = onBack).heightIn(min = 48.dp),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically,
    ) {
      Icon(painterResource(R.drawable.ic_back), null, Modifier.size(18.dp), Kit.trail)
      Text(stringResource(label), style = Kit.label, color = Kit.trail)
    }
