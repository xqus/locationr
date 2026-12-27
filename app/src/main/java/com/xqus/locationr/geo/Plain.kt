package com.xqus.locationr.geo

import java.text.Normalizer

private val MARKS = Regex("\\p{Mn}+")
private val SPACES = Regex("\\s+")

/** Without accents and capitals, so that "more" finds "Møre" and "alesund" finds "Ålesund". */
fun plain(text: String): String =
    Normalizer.normalize(text.lowercase().replace('ø', 'o').replace("æ", "ae"), Normalizer.Form.NFD)
        .replace(MARKS, "")
        .trim()
        .replace(SPACES, " ")
