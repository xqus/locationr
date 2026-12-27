package com.xqus.locationr

import com.xqus.locationr.geo.Kind
import com.xqus.locationr.geo.PlaceList
import com.xqus.locationr.geo.Poi
import com.xqus.locationr.geo.Pois
import com.xqus.locationr.geo.plain
import com.xqus.locationr.lists.ListEntry
import com.xqus.locationr.lists.ListIndex
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The files in lists/ of the repository. */
object TestLists {
  private val folder = File("../lists")
  val all =
      folder
          .walk()
          .filter { it.extension == "csv" }
          .sorted()
          .map { PlaceList.parse(it.relativeTo(folder).path.removeSuffix(".csv"), it.readText())!! }
          .toList()
}

class PlaceListTest {
  private fun entryOf(list: PlaceList) =
      ListEntry(
          list.id,
          list.name,
          list.description,
          list.kind,
          words = "",
          list.places.size,
          bytes = 0,
          sha256 = "",
          list.places.flatMap { listOf(it.latitude, it.longitude) }.toDoubleArray(),
      )

  @Test
  fun readsAListAndLeavesOutWhatItDoesNotUnderstand() {
    val list =
        PlaceList.parse(
            "no/test",
            """
            # name: Test: one
            # kind: landmark
            # later: something new
            name,latitude,longitude,kind,height,within,color
            "Å, Lofoten",67.879,12.983,,,300,red
            Toppen,60.1,5.1,peak,~643,,
            Nowhere,abc,5.1,,,,
            Quiet,60.2,5.2
            """
                .trimIndent(),
        )!!
    assertEquals("Test: one", list.name)
    assertEquals(
        listOf(
            Poi("Å, Lofoten", 67.879, 12.983, Kind.Landmark, within = 300),
            Poi("Toppen", 60.1, 5.1, Kind.Peak, 643, isExact = false),
            Poi("Quiet", 60.2, 5.2, Kind.Landmark),
        ),
        list.places,
    )
    assertNull(PlaceList.parse("no/test", "<html>Not found</html>"))
  }

  @Test
  fun aPlaceOnTwoListsIsThereOnce() {
    val pois = Pois(TestLists.all)
    val seven = pois.lists.indexOfFirst { it.id == "no/de-syv-fjell" }
    assertEquals(7, pois.members[seven].size)
    val ulriken = pois.places.indices.filter { pois.places[it].name == "Ulriken" && pois.places[it].latitude < 60.4 }
    assertEquals(1, ulriken.size)
    assertEquals(seven, pois.listOf(ulriken.single()))
  }

  @Test
  fun theLandmarksInBergenAreTheSameOnBothLists() {
    val pois = Pois(TestLists.all.filter { it.kind == Kind.Landmark })
    val both = pois.members[0].intersect(pois.members[1].toSet()).map { pois.places[it].name }
    assertTrue(both.containsAll(listOf("Bryggen i Bergen", "Fløibanen", "Troldhaugen", "Ole Bulls villa på Lysøen")))
    assertEquals(12, both.size)
  }

  @Test
  fun theNearestThatAreOnComeFirst() {
    val pois = Pois(TestLists.all)
    val isOn = pois.on(pois.lists.filter { it.kind == Kind.Peak })
    // At the foot of Ulriken in Bergen.
    val near = pois.nearest(60.3745, 5.3750, 10, 50_000.0, isOn)
    assertEquals(10, near.size)
    assertEquals(near.map { it.second }.sorted(), near.map { it.second })
    assertTrue(near.take(3).any { pois.places[it.first].name == "Ulriken" })
    assertTrue(near.all { pois.places[it.first].kind == Kind.Peak })
    assertEquals(0, pois.nearest(38.7, -9.1, 10, 50_000.0, isOn).size)
  }

  @Test
  fun findsListsByWordAndSortsThemByTheClosestPlace() {
    val entries = TestLists.all.map(::entryOf)
    fun ids(query: String, here: Pair<Double, Double>?) = ListIndex.search(entries, query, here).map { it.first.id }
    assertEquals(listOf("no/bryggerier-i-bergen"), ids(" BRYGGERI bergen", null))
    assertEquals(listOf("no/peaks-more-og-romsdal"), ids("more romsdal", null))
    assertEquals(entries.size, ids("", null).size)
    // Downtown Oslo, then Bergen.
    assertEquals("no/landmarks", ids("", 59.9076 to 10.7367).first())
    assertEquals("no/bryggerier-i-bergen", ids("", 60.3952 to 5.3253).first())
  }

  @Test
  fun searchesWithoutAccentsAndCapitals() {
    assertEquals("alesund more ae cafe", plain("  Ålesund\t MØRE  Æ Café "))
    assertEquals("cacca", plain("\u010C\u00E1c\u0327\u010D\u00E1"))
  }

  @Test
  fun anIndexWithSomethingUnknownStillWorks() {
    val good =
        """{"id":"no/a","name":"A","kind":"new","places":1,"bytes":9,"sha256":"x","near":[60.0,5.0],"more":[1]}"""
    val entry = ListIndex.parse("""{"format":1,"lists":[$good,{"id":"../b","name":"B"},7]}""").single()
    assertEquals(Kind.Other, entry.kind)
    assertEquals(0.0, entry.metersFrom(60.0, 5.0), 0.1)
    assertEquals(0, ListIndex.parse("<html>").size)
  }
}
