package com.xqus.locationr

import com.xqus.locationr.geo.Continent
import com.xqus.locationr.geo.Geo
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class GeoTest {
  private val geo = Geo.read { File("src/main/assets/$it").inputStream() }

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
