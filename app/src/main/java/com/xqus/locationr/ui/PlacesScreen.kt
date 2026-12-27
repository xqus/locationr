package com.xqus.locationr.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xqus.locationr.R
import com.xqus.locationr.geo.City
import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Grid
import com.xqus.locationr.geo.Peak
import com.xqus.locationr.geo.Shape
import com.xqus.locationr.track.CityVisit
import com.xqus.locationr.track.Insights
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.distanceMeters
import kotlin.math.cos

enum class Section(val label: Int) {
  Peaks(R.string.peaks),
  Countries(R.string.countries),
  Cities(R.string.cities),
}

@Composable
fun PlacesScreen(
    history: History,
    access: LocationAccess,
    section: Section,
    onSection: (Section) -> Unit,
    onPeak: (Peak) -> Unit,
) {
  val here = rememberHere(history, access)
  /** The country that the cities are limited to. */
  var country by remember { mutableStateOf<Int?>(null) }
  fun backToCountries() {
    country = null
    onSection(Section.Countries)
  }
  BackHandler(section == Section.Cities && country != null, ::backToCountries)
  // A page of its own for each, so that a new one starts at the top.
  key(section, country) {
    Page {
      Segmented(Section.entries.map { it to stringResource(it.label) }, section) {
        country = null
        onSection(it)
      }
      val geo = history.geo
      val insights = history.insights
      if (geo == null || insights == null) {
        EmptyNote(stringResource(R.string.working))
      } else {
        when (section) {
          Section.Peaks -> Peaks(geo, insights, here, onPeak)
          Section.Countries ->
              Countries(geo, insights) {
                country = it
                onSection(Section.Cities)
              }
          Section.Cities -> Cities(geo, insights, country) { country = null }
        }
      }
    }
  }
}

/** Where the phone is: the last recorded position, and a fresh one as soon as there is one. */
@Composable
internal fun rememberHere(history: History, access: LocationAccess): Pair<Double, Double>? {
  val context = LocalContext.current
  val fresh by
      produceState<Pair<Double, Double>?>(null, access.isGranted) {
        if (access.isGranted) value = context.currentPosition()?.let { it.latitude to it.longitude }
      }
  return fresh ?: history.points.lastOrNull()?.let { it.latitude to it.longitude }
}

/** De syv fjell matter to someone who is near Bergen or has begun on them. */
internal fun showsSeven(geo: Geo, insights: Insights, here: Pair<Double, Double>?) =
    geo.peaks.withIndex().any { (index, peak) ->
      peak.isOfSeven &&
          (index in insights.peaks ||
              (here != null && distanceMeters(here.first, here.second, peak.latitude, peak.longitude) < NEAR_METERS))
    }

private const val NEAR_METERS = 50_000.0
private const val NEAREST_COUNT = 10

private fun nearestPeaks(geo: Geo, here: Pair<Double, Double>) =
    geo.nearestPeaks(here.first, here.second, NEAREST_COUNT, NEAR_METERS)

/** All that the page of the peaks lists. */
internal fun listedPeaks(geo: Geo, insights: Insights, here: Pair<Double, Double>?): Set<Int> =
    insights.peaks.keys +
        here?.let { nearestPeaks(geo, it) }.orEmpty().map { it.first } +
        (if (showsSeven(geo, insights, here)) geo.peaks.indices.filter { geo.peaks[it].isOfSeven } else emptyList())

/** The scratch map: every country with a visit is colored in. */
@Composable
private fun Countries(geo: Geo, insights: Insights, onCountry: (Int) -> Unit) {
  Headline(stringResource(R.string.where_you_have_been))
  val areas = remember(insights) { visitedAreas(geo, insights) }
  var picked by remember { mutableStateOf<MapArea?>(null) }
  val area = picked ?: areas.firstOrNull() ?: MapArea.World
  when (areas.size) {
    0 -> Unit
    1 -> OneArea(areas.single(), area) { picked = it }
    else -> AreaChips(listOf(MapArea.World) + areas, area) { picked = it }
  }
  val shares = remember(insights) { insights.countries.keys.associateWith { countryShare(geo, insights, it) } }
  // Visited but without regions in the data, such as a small island: the lightest shade.
  val levels = shares.mapValues { (_, share) -> Format.level(share?.percent ?: 0.0).coerceAtLeast(1) }
  val counted = insights.countedCountries(geo).size
  WorldMap(geo, levels, area, stringResource(R.string.world_map_description, counted))
  CoverageScale(stringResource(R.string.none), stringResource(R.string.most))
  CoverageBar(
      stringResource(R.string.world),
      100.0 * counted / COUNTRIES,
      stringResource(R.string.x_of_countries, counted),
      Tone.Voyage,
      icon = R.drawable.ic_globe,
  )
  if (insights.countries.isEmpty()) {
    EmptyNote(stringResource(R.string.no_countries))
    return
  }
  KitCard {
    val order = compareByDescending<Int> { shares[it]?.percent ?: 0.0 }.thenBy { geo.countries[it].name }
    insights.countries.keys.sortedWith(order).forEachIndexed { i, index ->
      if (i > 0) RowDivider()
      val share = shares[index]
      val count = insights.cities.keys.count { geo.cities[it].country == index }
      val cities = if (count == 0) null else pluralStringResource(R.plurals.x_cities, count, count)
      val regions = share?.let { stringResource(R.string.x_of_regions, it.part, it.total) }
      PlaceRow(
          geo.countries[index].name,
          R.drawable.ic_flag,
          Tone.Voyage,
          listOfNotNull(regions, cities).joinToString().ifEmpty { null },
          share?.percent?.let(Format::percent),
          onClick = { onCountry(index) },
      )
    }
  }
}

/** The continents with a visit, the one with the most days first. */
private fun visitedAreas(geo: Geo, insights: Insights): List<MapArea> =
    insights.countries.entries
        .mapNotNull { (index, visit) -> geo.countries[index].continent?.let { it to visit.days } }
        .groupBy({ it.first }, { it.second })
        .entries
        .sortedByDescending { it.value.sum() }
        .map { MapArea.of(it.key) }

/** With one continent there is nothing to pick but the whole world. */
@Composable
private fun OneArea(only: MapArea, shown: MapArea, onPick: (MapArea) -> Unit) {
  val other = if (shown == MapArea.World) only else MapArea.World
  Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    Text(stringResource(shown.label), style = Kit.label, color = Kit.inkMuted)
    Text(
        if (other == MapArea.World) stringResource(R.string.show_world)
        else stringResource(R.string.show_area, stringResource(other.label)),
        Modifier.clickable(role = Role.Button) { onPick(other) }.heightIn(min = 48.dp).wrapContentHeight(),
        style = Kit.label,
        color = Kit.trail,
    )
  }
}

@Composable
private fun AreaChips(areas: List<MapArea>, shown: MapArea, onPick: (MapArea) -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(), Arrangement.spacedBy(6.dp)) {
      for (area in areas) {
        val isShown = area == shown
        Box(
            Modifier.clip(CircleShape)
                .selectable(isShown, role = Role.RadioButton) { onPick(area) }
                // The chip is lower than what a finger needs.
                .heightIn(min = 48.dp)
                .wrapContentHeight()
                .height(32.dp)
                .background(if (isShown) Kit.ink else Kit.surfaceRaised, CircleShape)
                .border(1.dp, if (isShown) Kit.ink else Kit.lineStrong, CircleShape)
                .padding(horizontal = 12.dp),
            Alignment.Center,
        ) {
          Text(
              stringResource(area.label),
              style = Kit.label,
              color = if (isShown) Kit.surfaceRaised else Kit.ink,
              maxLines = 1,
          )
        }
      }
    }

private const val COUNTRIES = 195

private class RegionShare(val part: Int, val total: Int) {
  val percent = 100.0 * part / total
}

/** Null when the data has no regions for the country. */
private fun countryShare(geo: Geo, insights: Insights, country: Int): RegionShare? {
  val total = geo.regionTotals[country] ?: return null
  return RegionShare(insights.regions.count { geo.regions[it].country == country && geo.regions[it].counts }, total)
}

@Composable
private fun CountryBar(geo: Geo, insights: Insights, country: Int) {
  val share = countryShare(geo, insights, country) ?: return
  CoverageBar(
      geo.countries[country].name,
      share.percent,
      if (country == geo.norway) {
        stringResource(
            R.string.regions_and_municipalities,
            share.part,
            share.total,
            insights.kommuner.size,
            geo.kommuner.size,
        )
      } else {
        stringResource(R.string.x_of_regions, share.part, share.total)
      },
      Tone.Voyage,
      icon = R.drawable.ic_flag,
  )
}

private fun percentOf(insights: Insights, geo: Geo, city: Int) =
    // The outline is counted by the middle of each square, so a small place can end up a square over.
    (100.0 * insights.cities.getValue(city).cells.size / geo.cities[city].cells).coerceAtMost(100.0)

@Composable
private fun squares(seen: Int, city: City) =
    stringResource(R.string.x_of_squares, Format.count(minOf(seen, city.cells)), Format.count(city.cells))

@Composable
private fun SevenBar(geo: Geo, insights: Insights) {
  val reached = insights.peaks.keys.count { geo.peaks[it].isOfSeven }
  CoverageBar(
      stringResource(R.string.seven_mountains),
      100.0 * reached / 7,
      stringResource(R.string.x_of_seven, reached),
      Tone.Summit,
  )
}

@Composable
private fun Peaks(geo: Geo, insights: Insights, here: Pair<Double, Double>?, onPeak: (Peak) -> Unit) {
  Headline(stringResource(R.string.peaks))
  val reached = insights.peaks.entries.sortedByDescending { it.value }
  val latest = reached.firstOrNull()
  if (latest == null) {
    EmptyNote(stringResource(R.string.no_peaks))
  } else {
    val peak = geo.peaks[latest.key]
    KitCard {
      Ridge()
      Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
          Text(peak.name, Modifier.weight(1f), style = Kit.title)
          Badge(stringResource(R.string.reached), Tone.Summit, R.drawable.ic_check)
        }
        Text(peakHeight(peak.height, peak.isExact) + "   " + Format.date(latest.value), style = Kit.data)
      }
    }
  }

  Text(stringResource(R.string.nearest_peaks), style = Kit.title)
  val nearest = remember(geo, here) { here?.let { nearestPeaks(geo, it) } }
  when {
    nearest == null -> EmptyNote(stringResource(R.string.nearest_unknown))
    nearest.isEmpty() -> EmptyNote(stringResource(R.string.nearest_none))
    else -> PeakList(geo, insights, nearest.map { it.first }, onPeak) { i -> Tracks.formatDistance(nearest[i].second) }
  }

  if (showsSeven(geo, insights, here)) {
    Text(stringResource(R.string.seven_mountains), style = Kit.title)
    KitCard { Column(Modifier.padding(16.dp)) { SevenBar(geo, insights) } }
    PeakList(geo, insights, geo.peaks.indices.filter { geo.peaks[it].isOfSeven }, onPeak)
  }

  if (reached.isNotEmpty()) {
    Text(stringResource(R.string.your_summits), style = Kit.title)
    PeakList(geo, insights, reached.map { it.key }, onPeak)
  }
  Text(stringResource(R.string.mountains_note), style = Kit.caption)
}

@Composable
private fun PeakList(
    geo: Geo,
    insights: Insights,
    peaks: List<Int>,
    onPeak: (Peak) -> Unit,
    away: ((Int) -> String)? = null,
) = KitCard {
  peaks.forEachIndexed { i, index ->
    if (i > 0) RowDivider()
    val peak = geo.peaks[index]
    val time = insights.peaks[index]
    val status =
        if (time != null) stringResource(R.string.reached_on, Format.date(time)) else stringResource(R.string.not_yet)
    PlaceRow(
        peak.name,
        R.drawable.ic_peak,
        Tone.Summit,
        if (away == null) status else stringResource(R.string.peak_away, away(i), status),
        peakHeight(peak.height, peak.isExact),
        isReached = time != null,
        onClick = { onPeak(peak) },
    )
  }
}

@Composable
internal fun peakHeight(meters: Int, isExact: Boolean) =
    stringResource(if (isExact) R.string.meters else R.string.about_meters, meters)

/** The drawing on top of the latest summit. The same for every mountain. */
@Composable
private fun Ridge() =
    Canvas(Modifier.fillMaxWidth().height(96.dp)) {
      drawRect(Kit.trailSoft)
      val heights = listOf(0.2f, 0.3f, 0.48f, 0.4f, 0.65f, 0.9f, 0.7f, 0.45f, 0.55f, 0.3f, 0.2f)
      val path =
          Path().apply {
            moveTo(0f, size.height)
            heights.forEachIndexed { i, h ->
              lineTo(size.width * i / (heights.size - 1), size.height * (1 - h))
            }
            lineTo(size.width, size.height)
            close()
          }
      drawPath(path, Kit.trail)
    }

@Composable
private fun Cities(geo: Geo, insights: Insights, country: Int?, onAll: () -> Unit) {
  Headline(stringResource(R.string.cities))
  val cities =
      insights.cities.entries
          .filter { country == null || geo.cities[it.key].country == country }
          .sortedWith(
              compareByDescending<Map.Entry<Int, CityVisit>> { it.value.visit.days }
                  .thenByDescending { it.value.cells.size },
          )
  if (country != null) {
    CountryFilter(geo.countries[country].name, cities.size, onAll)
    CountryBar(geo, insights, country)
  }
  if (cities.isEmpty()) {
    EmptyNote(stringResource(if (country == null) R.string.no_cities else R.string.no_cities_here))
    return
  }
  var picked by remember { mutableStateOf<Int?>(null) }
  val index = picked?.takeIf { it in insights.cities } ?: cities.first().key
  val city = geo.cities[index]
  val cells = insights.cities.getValue(index).cells
  KitCard {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp)) {
      Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
          Text(geo.countries[city.country].name.uppercase(), style = Kit.overline)
          Text(city.name, style = Kit.title)
        }
        Text(Format.percent(percentOf(insights, geo, index)), style = Kit.displayLg)
      }
      CityOutline(city, cells, stringResource(R.string.city_map_description, city.name))
      Text(squares(cells.size, city), style = Kit.caption)
    }
  }
  KitCard {
    cities.forEachIndexed { i, (key, visit) ->
      if (i > 0) RowDivider()
      PlaceRow(
          geo.cities[key].name,
          R.drawable.ic_city,
          Tone.Voyage,
          pluralStringResource(R.plurals.days, visit.visit.days, visit.visit.days),
          Format.percent(percentOf(insights, geo, key)),
          onClick = { picked = key },
      )
    }
  }
}

/** What the cities are limited to, and how many that leaves. */
@Composable
private fun CountryFilter(name: String, count: Int, onRemove: () -> Unit) =
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      Row(
          Modifier.clip(CircleShape)
              .clickable(onClickLabel = stringResource(R.string.show_all_cities), role = Role.Button, onClick = onRemove)
              .background(Kit.ink)
              .heightIn(min = 48.dp)
              .padding(horizontal = 14.dp),
          Arrangement.spacedBy(8.dp),
          Alignment.CenterVertically,
      ) {
        Text(name, style = Kit.label, color = Kit.surfaceRaised)
        Icon(painterResource(R.drawable.ic_close), null, Modifier.size(16.dp), Kit.surfaceRaised)
      }
      Text(pluralStringResource(R.plurals.x_cities, count, count), style = Kit.caption)
    }

/** The city's outline with the squares that were visited. */
@Composable
private fun CityOutline(city: City, cells: Set<Long>, description: String) =
    Box(Modifier.fillMaxWidth()) {
      Canvas(Modifier.fillMaxWidth().height(260.dp).semantics { contentDescription = description }) {
        val shape = city.shape
        val west = shape.west / Shape.SCALE
        val north = shape.north / Shape.SCALE
        val squeeze = cos(Math.toRadians((shape.south + shape.north) / 2 / Shape.SCALE))
        val width = (shape.east - shape.west) / Shape.SCALE * squeeze
        val height = (shape.north - shape.south) / Shape.SCALE
        val scale = minOf(size.width / width, size.height / height)
        val left = (size.width - width * scale) / 2
        fun x(longitude: Double) = (left + (longitude - west) * squeeze * scale).toFloat()
        fun y(latitude: Double) = ((north - latitude) * scale).toFloat()
        val outline =
            Path().apply {
              fillType = PathFillType.EvenOdd
              for (ring in shape.rings) {
                for (i in ring.indices step 2) {
                  val px = x(ring[i] / Shape.SCALE)
                  val py = y(ring[i + 1] / Shape.SCALE)
                  if (i == 0) moveTo(px, py) else lineTo(px, py)
                }
                close()
              }
            }
        drawPath(outline, Kit.cover[0])
        for (cell in cells) {
          val topLeft = Offset(x(Grid.west(cell)), y(Grid.north(cell)))
          // At least a dot, so that one square of a large city can be seen.
          val side = maxOf(x(Grid.east(cell)) - topLeft.x, 2.dp.toPx())
          drawRect(Kit.trail, topLeft, Size(side, side))
        }
        drawPath(outline, Kit.lineStrong, style = Stroke(1.dp.toPx()))
      }
    }
