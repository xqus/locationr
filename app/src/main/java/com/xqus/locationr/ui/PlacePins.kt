package com.xqus.locationr.ui

import com.google.gson.JsonPrimitive
import com.xqus.locationr.R
import com.xqus.locationr.geo.Kind
import com.xqus.locationr.geo.PlaceList
import com.xqus.locationr.geo.Poi
import com.xqus.locationr.geo.Pois

internal val Kind.icon
  get() =
      when (this) {
        Kind.Peak -> R.drawable.ic_peak
        Kind.Landmark -> R.drawable.ic_landmark
        Kind.Other -> R.drawable.ic_other
      }

/** The one in color. Gold for a place that was visited. */
internal fun Kind.mapIcon(isReached: Boolean) =
    when (this) {
      Kind.Peak -> if (isReached) R.drawable.ic_peak_reached else R.drawable.ic_peak_unreached
      Kind.Landmark -> if (isReached) R.drawable.ic_landmark_reached else R.drawable.ic_landmark_unreached
      Kind.Other -> if (isReached) R.drawable.ic_other_reached else R.drawable.ic_other_unreached
    }

/** All the places of the lists that are on, wherever the map is moved. */
data class PlacePins(
    private val pois: Pois,
    /** Indexes in the places of [pois], like [picked]. */
    private val reached: Set<Int>,
    private val on: List<PlaceList>,
    /** The one from a list. It is larger, and never in a group. */
    val picked: Int? = null,
) {
  val pickedPlace: Poi?
    get() = picked?.let(pois.places::get)

  fun isReached(index: Int) = index in reached

  /** All but the picked one. They are too many to be made into features one by one. */
  fun toGeoJson(): String = buildString {
    append("""{"type":"FeatureCollection","features":[""")
    val isOn = pois.on(on)
    var isFirst = true
    pois.places.forEachIndexed { index, place ->
      if (index == picked || !isOn[index]) return@forEachIndexed
      if (!isFirst) append(',')
      isFirst = false
      append("""{"type":"Feature","properties":{"id":"""").append(index)
      append("""","kind":"""").append(place.kind.id)
      // For a group these two are summed.
      append("""","peaks":""").append(if (place.kind == Kind.Peak) 1 else 0)
      append(""","reached":""").append(if (index in reached) 1 else 0)
      append(""","label":""").append(JsonPrimitive(place.name))
      append("""},"geometry":{"type":"Point","coordinates":[""")
      append(place.longitude).append(',').append(place.latitude).append("]}}")
    }
    append("]}")
  }
}
