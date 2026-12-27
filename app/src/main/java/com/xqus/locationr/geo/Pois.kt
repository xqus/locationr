package com.xqus.locationr.geo

import com.xqus.locationr.track.distanceMeters

/** The places of all the lists that are on. A place that is on several lists is here once. */
class Pois(val lists: List<PlaceList>) {
  val places: List<Poi>

  /** For each of [lists], the indexes of its places in [places]. */
  val members: List<List<Int>>

  init {
    val all = ArrayList<Poi>()
    val byName = HashMap<String, ArrayList<Int>>()
    members =
        lists.map { list ->
          list.places
              .map { place ->
                val same = byName.getOrPut(place.name.lowercase()) { ArrayList() }
                same.firstOrNull {
                  val other = all[it]
                  distanceMeters(other.latitude, other.longitude, place.latitude, place.longitude) < SAME_METERS
                }
                    ?: all.size.also {
                      all += place
                      same += it
                    }
              }
              .distinct()
        }
    places = all
  }

  /** The names as [plain] text to search in. */
  val plainNames: List<String> by lazy { places.map { plain(it.name) } }

  private val index = PointIndex(places.map { it.latitude to it.longitude })

  /** The shortest list that a place is on, because that one says the most. */
  private val home =
      IntArray(places.size).also { home ->
        members.withIndex().sortedByDescending { it.value.size }.forEach { (list, places) ->
          places.forEach { home[it] = list }
        }
      }

  fun listOf(place: Int): Int = home[place]

  fun near(latitude: Double, longitude: Double, meters: Double): List<Int> =
      index.within(latitude, longitude, meters).map { it.first }

  /** For each place, if it is on one of these lists. */
  fun on(some: Collection<PlaceList>): BooleanArray {
    val result = BooleanArray(places.size)
    lists.forEachIndexed { i, list -> if (list in some) members[i].forEach { result[it] = true } }
    return result
  }

  /**
   * The [count] places nearest to a position with their distance in meters, the nearest first.
   *
   * @param isOn from [on]
   */
  fun nearest(
      latitude: Double,
      longitude: Double,
      count: Int,
      maxMeters: Double,
      isOn: BooleanArray,
  ): List<Pair<Int, Double>> =
      places.indices
          .filter { isOn[it] }
          .map { it to distanceMeters(latitude, longitude, places[it].latitude, places[it].longitude) }
          .filter { it.second <= maxMeters }
          .sortedBy { it.second }
          .take(count)

  companion object {
    /** Two lists rarely agree on the exact position of a place. */
    private const val SAME_METERS = 200.0
  }
}
