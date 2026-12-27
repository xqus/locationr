package com.xqus.locationr.geo

import java.text.Normalizer

/**
 * Without accents and capitals, so that "more" finds "Møre" and "alesund" finds "Ålesund". It runs on the names of
 * all places, so it goes letter by letter: regular expressions are slow on Android.
 */
fun plain(text: String): String = buildString(text.length) {
  for (letter in text) {
    when (val small = letter.lowercaseChar()) {
      in '!'..'~' -> append(small)
      'å' -> append('a')
      'ø' -> append('o')
      'æ' -> append("ae")
      else ->
          if (small.isWhitespace()) {
            if (isNotEmpty() && last() != ' ') append(' ')
          } else {
            for (part in Normalizer.normalize(small.toString(), Normalizer.Form.NFD)) {
              if (Character.getType(part) != Character.NON_SPACING_MARK.toInt()) append(part)
            }
          }
    }
  }
  if (isNotEmpty() && last() == ' ') setLength(length - 1)
}
