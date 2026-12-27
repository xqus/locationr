package com.xqus.locationr.ui

import com.xqus.locationr.geo.Kind
import com.xqus.locationr.geo.PlaceList
import com.xqus.locationr.geo.Poi
import com.xqus.locationr.geo.Pois
import org.junit.Assert.assertEquals
import org.junit.Test

class PlacePinsTest {
  private fun list(id: String, vararg places: Poi) = PlaceList(id, id, "", Kind.Other, "", "", places.toList())

  @Test
  fun holdsWhatIsOnAndLeavesOutThePicked() {
    val on =
        list(
            "no/on",
            Poi("A", 60.0, 5.5, Kind.Peak),
            Poi("\"B\"", 60.1, 5.5, Kind.Peak),
            Poi("C", 60.2, 5.5, Kind.Landmark),
        )
    val off = list("no/off", Poi("D", 60.3, 5.5, Kind.Other))
    val json = PlacePins(Pois(listOf(off, on)), reached = setOf(0, 1, 3), listOf(on), picked = 1).toGeoJson()
    fun feature(index: Int, kind: String, peaks: Int, reached: Int, label: String, latitude: Double) =
        """{"type":"Feature","properties":{"id":"$index","kind":"$kind","peaks":$peaks,"reached":$reached,""" +
            """"label":"$label"},"geometry":{"type":"Point","coordinates":[5.5,$latitude]}}"""
    assertEquals(
        """{"type":"FeatureCollection","features":[${feature(2, "peak", 1, 0, "\\\"B\\\"", 60.1)},""" +
            """${feature(3, "landmark", 0, 1, "C", 60.2)}]}""",
        json,
    )
  }
}
