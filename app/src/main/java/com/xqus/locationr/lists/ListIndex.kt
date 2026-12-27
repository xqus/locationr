package com.xqus.locationr.lists

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.xqus.locationr.geo.Kind
import com.xqus.locationr.geo.plain
import com.xqus.locationr.track.distanceMeters

/** Every word that is searched for must be in [text], which is [plain], in any order. */
fun hasWords(text: String, query: String): Boolean = plain(query).split(' ').all { it in text }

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

  private val text = plain("$name $description $words $id")

  fun matches(query: String): Boolean = hasWords(text, query)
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
}
