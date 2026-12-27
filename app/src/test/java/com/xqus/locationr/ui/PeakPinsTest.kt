package com.xqus.locationr.ui

import com.xqus.locationr.geo.Peak
import org.junit.Assert.assertEquals
import org.junit.Test

class PeakPinsTest {
  private fun peak(latitude: Double) = Peak("\"A\"", latitude, 5.5, 400, isOfSeven = false, isExact = true)

  @Test
  fun tellsWhichAreReachedAndLeavesOutThePicked() {
    val json = PeakPins(listOf(peak(60.0), peak(60.1), peak(60.2)), reached = setOf(0, 2), picked = 0).toGeoJson()
    fun feature(index: Int, reached: Int, latitude: Double) =
        """{"type":"Feature","properties":{"id":"$index","reached":$reached},""" +
            """"geometry":{"type":"Point","coordinates":[5.5,$latitude]}}"""
    assertEquals(
        """{"type":"FeatureCollection","features":[${feature(1, 0, 60.1)},${feature(2, 1, 60.2)}]}""",
        json,
    )
  }
}
