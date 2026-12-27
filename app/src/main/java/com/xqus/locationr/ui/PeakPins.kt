package com.xqus.locationr.ui

import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Peak

/** All the peaks the app knows, wherever the map is moved. */
data class PeakPins(
    private val all: List<Peak>,
    /** Indexes in [all], like [picked]. */
    private val reached: Set<Int>,
    /** The one from the list of peaks. It stands out with its name, and is never in a group. */
    val picked: Int? = null,
) {
  val pickedPeak
    get() = picked?.let(all::get)

  fun isReached(index: Int) = index in reached

  /** All but the picked one. They are too many to be made into features one by one. */
  fun toGeoJson(): String = buildString {
    append("""{"type":"FeatureCollection","features":[""")
    var isFirst = true
    all.forEachIndexed { index, peak ->
      if (index == picked) return@forEachIndexed
      if (!isFirst) append(',')
      isFirst = false
      append("""{"type":"Feature","properties":{"id":"""").append(index)
      append("""","reached":""").append(if (index in reached) 1 else 0)
      append("""},"geometry":{"type":"Point","coordinates":[""")
      append(peak.longitude).append(',').append(peak.latitude).append("]}}")
    }
    append("]}")
  }
}
