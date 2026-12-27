package com.xqus.locationr.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xqus.locationr.R
import com.xqus.locationr.geo.City
import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Peak
import com.xqus.locationr.geo.Grid
import com.xqus.locationr.geo.Shape
import com.xqus.locationr.track.CityVisit
import com.xqus.locationr.track.Insights
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.distanceMeters
import kotlin.math.cos

enum class Section(val label: Int) {
  Countries(R.string.countries),
  Coverage(R.string.coverage),
  Mountains(R.string.mountains),
  Cities(R.string.cities),
  Zones(R.string.zones),
}

private enum class Scope(val label: Int) {
  World(R.string.world),
  Country(R.string.country),
  City(R.string.city),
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
  Page {
    Segmented(Section.entries.map { it to stringResource(it.label) }, section, onSection)
    val geo = history.geo
    val insights = history.insights
    if (geo == null || insights == null) {
      EmptyNote(stringResource(R.string.working))
    } else {
      when (section) {
        Section.Countries -> Countries(geo, insights)
        Section.Coverage -> Coverage(geo, insights, here)
        Section.Mountains -> Mountains(geo, insights, here, onPeak)
        Section.Cities -> Cities(geo, insights)
        Section.Zones -> Zones(history, insights)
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

/** All that the page of the mountains lists. */
internal fun listedPeaks(geo: Geo, insights: Insights, here: Pair<Double, Double>?): Set<Int> =
    insights.peaks.keys +
        here?.let { nearestPeaks(geo, it) }.orEmpty().map { it.first } +
        (if (showsSeven(geo, insights, here)) geo.peaks.indices.filter { geo.peaks[it].isOfSeven } else emptyList())

/** The scratch map: every country with a visit is colored in. */
@Composable
private fun Countries(geo: Geo, insights: Insights) {
  Headline(stringResource(R.string.where_you_have_been))
  var area by remember { mutableStateOf(MapArea.Europe) }
  Segmented(
      listOf(
          MapArea.Europe to stringResource(R.string.europe),
          MapArea.World to stringResource(R.string.world),
      ),
      area,
  ) {
    area = it
  }
  val percents = insights.countries.keys.associateWith { insights.percentOfCountry(geo, it) }
  // Visited but without regions in the data, such as a small island: the lightest shade.
  val levels = percents.mapValues { (_, percent) -> Format.level(percent ?: 0.5).coerceAtLeast(1) }
  val counted = insights.countedCountries(geo).size
  WorldMap(geo, levels, area, stringResource(R.string.world_map_description, counted))
  CoverageScale(stringResource(R.string.none), stringResource(R.string.most))
  Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
    StatTile(
        stringResource(R.string.countries),
        "$counted",
        R.drawable.ic_flag,
        Tone.Voyage,
        Modifier.weight(1f),
        stringResource(R.string.of_195),
    )
    StatTile(
        stringResource(R.string.cities),
        "${insights.cities.size}",
        R.drawable.ic_city,
        Tone.Voyage,
        Modifier.weight(1f),
        stringResource(R.string.visited),
    )
  }
  if (insights.countries.isEmpty()) {
    EmptyNote(stringResource(R.string.no_countries))
  } else {
    KitCard {
      insights.countries.entries.sortedByDescending { it.value.first }.forEachIndexed { i, (index, visit) ->
        if (i > 0) RowDivider()
        PlaceRow(
            geo.countries[index].name,
            R.drawable.ic_flag,
            Tone.Voyage,
            stringResource(R.string.first_visit, Format.date(visit.first)),
            percents[index]?.let(Format::percent),
        )
      }
    }
  }
}

/** A share of something, with the count behind it. */
private class Share(val label: String, val part: Int, val total: Int) {
  val percent = if (total == 0) 0.0 else 100.0 * part / total
}

private fun percentOf(insights: Insights, geo: Geo, city: Int) =
    // The outline is counted by the middle of each square, so a small place can end up a square over.
    (100.0 * insights.cities.getValue(city).cells.size / geo.cities[city].cells).coerceAtMost(100.0)

@Composable
private fun Coverage(geo: Geo, insights: Insights, here: Pair<Double, Double>?) {
  var scope by remember { mutableStateOf(Scope.World) }
  Headline(stringResource(R.string.how_much))
  Segmented(Scope.entries.map { it to stringResource(it.label) }, scope) { scope = it }

  val world = Share(stringResource(R.string.world), insights.countedCountries(geo).size, 195)
  val country = insights.countries.maxByOrNull { it.value.days }?.key
  val countryShare =
      country?.let { index ->
        Share(
            geo.countries[index].name,
            insights.regions.count { geo.regions[it].country == index && geo.regions[it].counts },
            geo.regionTotals[index] ?: 0,
        )
      }
  val city = insights.cities.maxByOrNull { it.value.visit.days * 100_000L + it.value.cells.size }?.key

  val shown =
      when (scope) {
        Scope.World -> world.label to world.percent
        Scope.Country -> (countryShare?.label ?: stringResource(R.string.no_country)) to (countryShare?.percent ?: 0.0)
        Scope.City ->
            (city?.let { geo.cities[it].name } ?: stringResource(R.string.no_city)) to
                (city?.let { percentOf(insights, geo, it) } ?: 0.0)
      }
  KitCard {
    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      CoverageRing(shown.second, shown.first, if (scope == Scope.City) Tone.Trail else Tone.Voyage)
    }
  }
  KitCard {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(20.dp)) {
      CoverageBar(world.label, world.percent, stringResource(R.string.x_of_countries, world.part), Tone.Voyage)
      if (country != null && countryShare != null && countryShare.total > 0) {
        val isNorway = country == geo.norway
        CoverageBar(
            countryShare.label,
            countryShare.percent,
            stringResource(
                if (isNorway) R.string.x_of_fylker else R.string.x_of_regions,
                countryShare.part,
                countryShare.total,
            ),
            Tone.Voyage,
        )
        if (isNorway) {
          val kommuner = Share("", insights.kommuner.size, geo.kommuner.size)
          CoverageBar(
              stringResource(R.string.kommuner),
              kommuner.percent,
              stringResource(R.string.x_of_kommuner, kommuner.part, kommuner.total),
              Tone.Voyage,
          )
        }
      }
      if (city != null) {
        CoverageBar(
            geo.cities[city].name,
            percentOf(insights, geo, city),
            squares(insights.cities.getValue(city).cells.size, geo.cities[city]),
            Tone.Trail,
        )
      }
      if (showsSeven(geo, insights, here)) SevenBar(geo, insights)
    }
  }
  Text(stringResource(R.string.coverage_note), style = Kit.caption)
}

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
private fun Mountains(geo: Geo, insights: Insights, here: Pair<Double, Double>?, onPeak: (Peak) -> Unit) {
  Headline(stringResource(R.string.mountains))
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
private fun Cities(geo: Geo, insights: Insights) {
  Headline(stringResource(R.string.cities))
  val cities =
      insights.cities.entries.sortedWith(
          compareByDescending<Map.Entry<Int, CityVisit>> { it.value.visit.days }
              .thenByDescending { it.value.cells.size },
      )
  if (cities.isEmpty()) {
    EmptyNote(stringResource(R.string.no_cities))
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
