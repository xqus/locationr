package com.xqus.locationr.geo

enum class Kind(val id: String, val within: Int) {
  Peak("peak", 150),
  Landmark("landmark", 100),
  /** Anything else, such as a brewery. It takes a stop to visit one. */
  Other("other", 75);

  companion object {
    fun of(id: String?): Kind? = entries.firstOrNull { it.id == id }
  }
}

/** A place that can be visited. */
data class Poi(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val kind: Kind,
    /** Meters above the sea, or null when the list does not say. */
    val height: Int? = null,
    /** False when the height was read from a coarse terrain model. */
    val isExact: Boolean = true,
    /** How close in meters a visit must come. */
    val within: Int = kind.within,
)

/** A list of places from lists/ in the repository. lists/README.md explains the files. */
class PlaceList(
    /** The path of the file, such as "no/de-syv-fjell". */
    val id: String,
    val name: String,
    val description: String,
    val kind: Kind,
    val source: String,
    val license: String,
    val places: List<Poi>,
) {
  companion object {
    /** What is not understood is left out, so that an old app can read a newer list. Null without any place. */
    fun parse(id: String, text: String): PlaceList? {
      val lines = text.lineSequence().iterator()
      val about = HashMap<String, String>()
      var header: List<String>? = null
      while (header == null && lines.hasNext()) {
        val line = lines.next()
        if (line.startsWith("#")) about[line.substring(1).substringBefore(':').trim()] = line.substringAfter(':', "").trim()
        else if (line.isNotBlank()) header = line.trim().split(',')
      }
      val name = about["name"]?.takeIf { it.isNotEmpty() } ?: return null
      val columns = header ?: return null
      val kind = Kind.of(about["kind"]) ?: Kind.Other
      val places = lines.asSequence().mapNotNull { place(split(it), columns, kind) }.toList()
      if (places.isEmpty()) return null
      return PlaceList(
          id,
          name,
          about["description"].orEmpty(),
          kind,
          about["source"].orEmpty(),
          about["license"].orEmpty(),
          places,
      )
    }

    private fun place(row: List<String>, columns: List<String>, usual: Kind): Poi? {
      fun cell(column: String) = row.getOrNull(columns.indexOf(column))?.trim()?.takeIf { it.isNotEmpty() }
      val name = cell("name") ?: return null
      val latitude = cell("latitude")?.toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return null
      val longitude = cell("longitude")?.toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return null
      val kind = Kind.of(cell("kind")) ?: usual
      val height = cell("height")
      return Poi(
          name,
          latitude,
          longitude,
          kind,
          height?.removePrefix("~")?.toIntOrNull(),
          isExact = height?.startsWith("~") != true,
          within = cell("within")?.toIntOrNull()?.coerceIn(25, MAX_WITHIN) ?: kind.within,
      )
    }

    /** Commas inside quotes belong to the text, and two quotes there are one. */
    private fun split(line: String): List<String> {
      if ('"' !in line) return line.split(',')
      val cells = ArrayList<String>()
      val cell = StringBuilder()
      var isQuoted = false
      var i = 0
      while (i < line.length) {
        val letter = line[i++]
        when {
          letter == '"' && isQuoted && line.getOrNull(i) == '"' -> cell.append(line[i++])
          letter == '"' -> isQuoted = !isQuoted
          letter == ',' && !isQuoted -> {
            cells += cell.toString()
            cell.clear()
          }
          else -> cell.append(letter)
        }
      }
      return cells + cell.toString()
    }

    const val MAX_WITHIN = 1000
  }
}
