package com.xqus.locationr

import com.xqus.locationr.geo.Continent
import com.xqus.locationr.geo.Geo
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoTest {
  private val geo = Geo.read { File("src/main/assets/$it").inputStream() }

  @Test
  fun `the nearest peaks come first`() {
    // At the foot of Ulriken in Bergen.
    val near = geo.nearestPeaks(60.3745, 5.3750, 10, 50_000.0)
    assertEquals(10, near.size)
    assertEquals(near.map { it.second }.sorted(), near.map { it.second })
    assertTrue(near.take(3).any { geo.peaks[it.first].name.contains("Ulriken") })
  }

  @Test
  fun `the list reaches past the closest squares but not past its limit`() {
    // Out at sea, some 30 km west of Bergen's coast.
    assertTrue(geo.nearestPeaks(60.4, 4.3, 10, 50_000.0).all { it.second in 10_000.0..50_000.0 })
    assertEquals(0, geo.nearestPeaks(38.7, -9.1, 10, 50_000.0).size)
  }

  @Test
  fun `countries know their continent`() {
    fun of(iso: String) = geo.countries.first { it.iso == iso }.continent
    assertEquals(Continent.Europe, of("NO"))
    assertEquals(Continent.Asia, of("JP"))
    assertEquals(Continent.Africa, of("MU"))
    assertEquals(Continent.NorthAmerica, of("US"))
    assertEquals(Continent.SouthAmerica, of("BR"))
    assertEquals(Continent.Oceania, of("NZ"))
    assertEquals(null, of("AQ"))
  }
}
