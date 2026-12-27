package com.xqus.locationr.lists

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.xqus.locationr.geo.Kind
import com.xqus.locationr.geo.PlaceList
import com.xqus.locationr.track.distanceMeters
import java.text.Normalizer

/** What the index says about a list, so that one can be found without loading it. */
class ListEntry(
    val id: String,
    val name: String,
    val description: String,
    val kind: Kind,
    val words: String,
    val places: Int,
    val bytes: Int,
    val sha256: String,
    /** Latitude and longitude by turns: each place, or for a long list the squares of about 1 km they are in. */
    private val near: DoubleArray,
) {
  /** Meters to the closest place on the list. */
  fun metersFrom(latitude: Double, longitude: Double): Double =
      (0 until near.size - 1 step 2).minOfOrNull { distanceMeters(latitude, longitude, near[it], near[it + 1]) }
          ?: Double.MAX_VALUE

  private val text = ListIndex.plain("$name $description $words $id")

  /** Every word that is searched for must be there, in any order. */
  fun matches(query: String): Boolean = ListIndex.plain(query).split(' ').all { it in text }
}

object ListIndex {
  /** Also a folder name on the phone, so nothing else may be in it. */
  private val ID = Regex("[a-z]{2,5}/[a-z0-9-]{1,60}")

  fun isId(id: String) = ID.matches(id)

  /** An entry that is not understood is left out. Empty for anything that is not an index. */
  fun parse(text: String): List<ListEntry> =
      runCatching { JsonParser.parseString(text).asJsonObject.getAsJsonArray("lists").toList() }
          .getOrDefault(emptyList())
          .mapNotNull { runCatching { entry(it.asJsonObject) }.getOrNull() }

  private fun entry(json: JsonObject): ListEntry? {
    fun text(key: String) = json.get(key)?.asString.orEmpty()
    val id = text("id")
    if (!isId(id) || text("name").isEmpty()) return null
    return ListEntry(
        id,
        text("name"),
        text("description"),
        Kind.of(text("kind")) ?: Kind.Other,
        text("words"),
        json.get("places").asInt,
        json.get("bytes").asInt,
        text("sha256"),
        json.getAsJsonArray("near").map { it.asDouble }.toDoubleArray(),
    )
  }

  /** The closest first. Without a position, by name. */
  fun search(entries: List<ListEntry>, query: String, here: Pair<Double, Double>?): List<Pair<ListEntry, Double?>> =
      entries
          .filter { it.matches(query) }
          .map { it to here?.let { (latitude, longitude) -> it.metersFrom(latitude, longitude) } }
          .sortedWith(compareBy({ it.second ?: 0.0 }, { it.first.name }))

  /** The entry for a list that came with the app, for when there is no index yet. */
  fun entryOf(list: PlaceList) =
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

  private val MARKS = Regex("\\p{Mn}+")
  private val SPACES = Regex("\\s+")

  /** Without accents and capitals, so that "more" finds "Møre" and "alesund" finds "Ålesund". */
  fun plain(text: String): String =
      Normalizer.normalize(text.lowercase().replace('ø', 'o').replace("æ", "ae"), Normalizer.Form.NFD)
          .replace(MARKS, "")
          .trim()
          .replace(SPACES, " ")
}
