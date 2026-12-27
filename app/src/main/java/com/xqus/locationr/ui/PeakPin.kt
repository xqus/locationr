package com.xqus.locationr.ui

import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Peak
import com.xqus.locationr.track.Insights

/** A peak on the map. */
data class PeakPin(
    /** In the list of all peaks. */
    val index: Int,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val isReached: Boolean,
    /** In the list of mountains, so it stands out. */
    val isPicked: Boolean,
)

internal fun peakPins(geo: Geo, insights: Insights, here: Pair<Double, Double>?, picked: Peak?): List<PeakPin> =
    (listedPeaks(geo, insights, here) + setOfNotNull(picked?.let(geo.peaks::indexOf))).map {
      val peak = geo.peaks[it]
      PeakPin(it, peak.name, peak.latitude, peak.longitude, isReached = it in insights.peaks, isPicked = peak === picked)
    }
