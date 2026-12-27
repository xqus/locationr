package com.xqus.locationr.geo

import com.xqus.locationr.track.distanceMeters
import java.io.InputStream
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot

/** In the order of the data, where 0 is none. */
enum class Continent {
  Africa,
  Asia,
  Europe,
  NorthAmerica,
  SouthAmerica,
  Oceania,
}

/** @param counted the index of the country of the 195 that this one counts as, or -1 */
class Country(val name: String, val iso: String, val counted: Int, val continent: Continent?, val shape: Shape)

/** A fylke, state or province. Norwegian ones have no shape here, because the kommuner have it. */
class Region(val name: String, val country: Int, val counts: Boolean, val shape: Shape)

class Kommune(val name: String, val region: Int, val shape: Shape)

class City(val name: String, val country: Int, val cells: Int, val shape: Shape)

class NamedPlace(val name: String, val latitude: Double, val longitude: Double)

class Peak(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val height: Int,
    /** One of De syv fjell in Bergen. */
    val isOfSeven: Boolean,
    /** False when the height was read from a coarse terrain model. */
    val isExact: Boolean,
)

/** Where a position is. Indexes into the lists of [Geo]. */
data class Where(val country: Int, val region: Int, val kommune: Int?)

/** The place data that ships with the app, so that no position has to be sent anywhere. */
class Geo(
    val countries: List<Country>,
    val regions: List<Region>,
    val kommuner: List<Kommune>,
    val cities: List<City>,
    val places: List<NamedPlace>,
    val peaks: List<Peak>,
) {
  val norway = countries.indexOfFirst { it.iso == "NO" }

  /** How many regions of each country count. */
  val regionTotals: Map<Int, Int> = regions.filter { it.counts }.groupingBy { it.country }.eachCount()

  private val regionIndex = ShapeIndex(regions.map { it.shape })
  private val kommuneIndex = ShapeIndex(kommuner.map { it.shape })
  private val cityIndex = ShapeIndex(cities.map { it.shape })
  private val placeIndex = PointIndex(places.map { it.latitude to it.longitude })
  private val peakIndex = PointIndex(peaks.map { it.latitude to it.longitude })

  /** Null at sea. The outlines are a little rough, so close to a coast still counts. */
  fun where(latitude: Double, longitude: Double): Where? {
    kommuneIndex.containing(latitude, longitude)?.let { return ofKommune(it) }
    regionIndex.containing(latitude, longitude)?.let { return ofRegion(it) }
    val kommune = kommuneIndex.nearest(latitude, longitude)
    val region = regionIndex.nearest(latitude, longitude)
    return when {
      kommune != null && (region == null || kommune.second <= region.second) -> ofKommune(kommune.first)
      region != null -> ofRegion(region.first)
      else -> null
    }
  }

  private fun ofKommune(index: Int) = Where(norway, kommuner[index].region, index)

  private fun ofRegion(index: Int) = Where(regions[index].country, index, null)

  /** Index of the city whose outline holds this position. */
  fun cityAt(latitude: Double, longitude: Double): Int? = cityIndex.containing(latitude, longitude)

  /** The best name we have for a position: a neighbourhood or village, else the city or region. */
  fun nameOf(latitude: Double, longitude: Double): String? =
      placeIndex.within(latitude, longitude, 3_000.0).minByOrNull { it.second }?.let { places[it.first].name }
          ?: cityAt(latitude, longitude)?.let { cities[it].name }
          ?: where(latitude, longitude)?.let { at ->
            at.kommune?.let { kommuner[it].name } ?: regions[at.region].name
          }

  /** The [count] peaks nearest to a place with their distance in meters, the nearest first. */
  fun nearestPeaks(latitude: Double, longitude: Double, count: Int, maxMeters: Double): List<Pair<Int, Double>> =
      peaks.indices
          .map { it to distanceMeters(latitude, longitude, peaks[it].latitude, peaks[it].longitude) }
          .filter { it.second <= maxMeters }
          .sortedBy { it.second }
          .take(count)

  fun peaksNear(latitude: Double, longitude: Double, meters: Double): List<Int> =
      peakIndex.within(latitude, longitude, meters).map { it.first }

  companion object {
    fun read(open: (String) -> InputStream): Geo {
      fun <T> list(name: String, item: GeoReader.() -> T): List<T> {
        val reader = GeoReader(open("geo/$name.bin").use { it.readBytes() })
        return List(reader.uint()) { reader.item() }
      }
      return Geo(
          countries = list("countries") { Country(text(), text(), uint() - 1, Continent.entries.getOrNull(uint() - 1), shape()) },
          regions = list("regions") { Region(text(), uint(), uint() == 1, shape()) },
          kommuner = list("kommuner") { Kommune(text(), uint(), shape()) },
          cities =
              list("cities") {
                val name = text()
                val country = uint()
                val cells = uint()
                position()
                City(name, country, cells, shape())
              },
          places =
              list("places") {
                val name = text()
                val (longitude, latitude) = position()
                NamedPlace(name, latitude, longitude)
              },
          peaks =
              list("peaks") {
                val name = text()
                val (longitude, latitude) = position()
                val height = uint()
                val flags = uint()
                Peak(name, latitude, longitude, height, flags and 2 != 0, flags and 1 != 0)
              },
      )
    }
  }
}

/** Reads what tools/build_geo.py writes. */
class GeoReader(private val bytes: ByteArray, private var at: Int = 0) {

  fun uint(): Int {
    var value = 0
    var shift = 0
    while (true) {
      val next = bytes[at++].toInt()
      value = value or (next and 127 shl shift)
      if (next >= 0) return value
      shift += 7
    }
  }

  fun int(): Int = uint().let { (it ushr 1) xor -(it and 1) }

  fun text(): String {
    val length = uint()
    return String(bytes, at, length, Charsets.UTF_8).also { at += length }
  }

  /** Longitude, then latitude. */
  fun position(): Pair<Double, Double> = int() / Shape.SCALE to int() / Shape.SCALE

  fun shape(): Shape {
    val count = uint()
    if (count == 0) return Shape.Empty
    val west = int()
    val south = int()
    val east = int()
    val north = int()
    val length = uint()
    val start = at
    at += length
    return Shape(west, south, east, north) { GeoReader(bytes, start).rings(count) }
  }

  private fun rings(count: Int): List<IntArray> =
      List(count) {
        val ring = IntArray(uint() * 2)
        var x = 0
        var y = 0
        for (i in ring.indices step 2) {
          x += int()
          y += int()
          ring[i] = x
          ring[i + 1] = y
        }
        ring
      }
}

/** Finds shapes by position through one-degree buckets. */
private class ShapeIndex(private val shapes: List<Shape>) {
  private val buckets = HashMap<Int, ArrayList<Int>>()

  init {
    shapes.forEachIndexed { index, shape ->
      if (!shape.isEmpty) {
        for (y in degree(shape.south / Shape.SCALE - MARGIN)..degree(shape.north / Shape.SCALE + MARGIN)) {
          for (x in degree(shape.west / Shape.SCALE - MARGIN)..degree(shape.east / Shape.SCALE + MARGIN)) {
            buckets.getOrPut(y * 1000 + x) { ArrayList() } += index
          }
        }
      }
    }
  }

  private fun near(latitude: Double, longitude: Double): List<Int> =
      buckets[degree(latitude) * 1000 + degree(longitude)].orEmpty()

  fun containing(latitude: Double, longitude: Double): Int? =
      near(latitude, longitude).firstOrNull { shapes[it].contains(latitude, longitude) }

  /** The nearest shape within 10 km and its distance in meters. */
  fun nearest(latitude: Double, longitude: Double): Pair<Int, Double>? {
    val x = longitude * Shape.SCALE
    val y = latitude * Shape.SCALE
    val margin = MARGIN * Shape.SCALE
    return near(latitude, longitude)
        .filter {
          val shape = shapes[it]
          x > shape.west - margin && x < shape.east + margin && y > shape.south - margin && y < shape.north + margin
        }
        .map { it to shapes[it].metersToEdge(latitude, longitude) }
        .filter { it.second < 10_000 }
        .minByOrNull { it.second }
  }

  private fun degree(value: Double) = floor(value).toInt()

  private companion object {
    /** Degrees. Wide enough for 10 km east or west as far north as Svalbard. */
    const val MARGIN = 0.5
  }
}

/** Finds points by position through buckets of a tenth of a degree. */
private class PointIndex(private val points: List<Pair<Double, Double>>) {
  private val buckets = points.indices.groupBy { key(tenth(points[it].first), tenth(points[it].second)) }

  /** Indexes and distances in meters. [meters] must stay well below a bucket's width. */
  fun within(latitude: Double, longitude: Double, meters: Double): List<Pair<Int, Double>> {
    val y = tenth(latitude)
    val x = tenth(longitude)
    val squeeze = cos(Math.toRadians(latitude))
    val result = ArrayList<Pair<Int, Double>>()
    for (dy in -1..1) {
      for (dx in -1..1) {
        for (index in buckets[key(y + dy, x + dx)].orEmpty()) {
          val point = points[index]
          val distance =
              hypot(point.first - latitude, (point.second - longitude) * squeeze) * 111_195
          if (distance <= meters) result += index to distance
        }
      }
    }
    return result
  }

  private fun tenth(value: Double) = floor(value * 10).toInt()

  private fun key(y: Int, x: Int) = y * 10_000 + x
}
