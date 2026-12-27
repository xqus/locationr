package com.xqus.locationr.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xqus.locationr.R
import com.xqus.locationr.share.CardShape
import com.xqus.locationr.share.CardTone
import com.xqus.locationr.share.ShareFacts
import java.time.LocalDate

/** What can be put on a card. */
enum class Thing(val label: Int, val hint: Int) {
  Countries(R.string.share_countries, R.string.share_countries_hint),
  Cities(R.string.share_cities, R.string.share_cities_hint),
  Walked(R.string.share_walked, R.string.share_walked_hint),
  Travelled(R.string.share_travelled, R.string.share_travelled_hint),
  Peaks(R.string.share_peaks, R.string.share_peaks_hint),
  Places(R.string.share_places, R.string.share_places_hint),
  OneList(R.string.share_list, R.string.share_list_hint),
  Routes(R.string.share_routes, R.string.share_routes_hint);

  /** Whether there is something to show. */
  fun isIn(facts: ShareFacts, listId: String? = null): Boolean =
      when (this) {
        Countries -> facts.countries.isNotEmpty()
        Cities -> facts.cities.isNotEmpty()
        // Less than this is shown as nothing.
        Walked -> facts.walkedMeters >= 1
        Travelled -> facts.travelledMeters >= 1
        Peaks -> facts.peakCount > 0
        Places -> facts.visited.isNotEmpty()
        OneList -> facts.indexOf(listId)?.let { facts.countOn(it) > 0 } == true
        Routes -> facts.legs.isNotEmpty()
      }

  companion object {
    const val MOST = 4
  }
}

/** The days a card is about. */
sealed interface CardPeriod : DaySpan {
  data class Month(val start: LocalDate) : CardPeriod {
    override val days
      get() = start to start.plusMonths(1).minusDays(1)
  }

  data class Year(val start: LocalDate) : CardPeriod {
    override val days
      get() = start to start.plusYears(1).minusDays(1)
  }

  data object All : CardPeriod {
    override val days = null
  }
}

enum class CardPicture(val label: Int) {
  Map(R.string.picture_map),
  Routes(R.string.picture_routes),
  Places(R.string.picture_places),
  None(R.string.picture_none),
}

/** The choices of the share wizard. They are kept while the user looks at another page. */
@Stable
class ShareWizard {
  var step by mutableStateOf(1)
  var things by mutableStateOf(setOf(Thing.Countries, Thing.Cities, Thing.Walked))
    private set

  /** The list for [Thing.OneList]. */
  var listId by mutableStateOf<String?>(null)
  var period by mutableStateOf<CardPeriod>(CardPeriod.Year(Span.Year.start(LocalDate.now())))
  var shape by mutableStateOf(CardShape.Square)
  var tone by mutableStateOf(CardTone.Voyage)

  /** Null until the user picks one. Then the one that fits the things is used. */
  var pickedPicture by mutableStateOf<CardPicture?>(null)

  fun canAdd(thing: Thing) = thing in things || things.size < Thing.MOST

  fun toggle(thing: Thing) {
    if (!canAdd(thing)) return
    things = if (thing in things) things - thing else things + thing
    // A picture was picked for other things.
    pickedPicture = null
  }

  fun isIn(thing: Thing, facts: ShareFacts) = thing.isIn(facts, listId)

  /** The pictures that show something in the period. */
  fun pictures(facts: ShareFacts): List<CardPicture> = buildList {
    if (facts.countries.isNotEmpty()) add(CardPicture.Map)
    if (facts.legs.isNotEmpty()) add(CardPicture.Routes)
    if (Thing.OneList in things && isIn(Thing.OneList, facts)) add(CardPicture.Places)
    // The routes alone are the picture, so without it nothing is left.
    if (things.any { it != Thing.Routes && isIn(it, facts) }) add(CardPicture.None)
  }

  fun picture(facts: ShareFacts): CardPicture {
    val possible = pictures(facts)
    val fitting =
        when {
          Thing.Routes in things -> CardPicture.Routes
          Thing.Countries in things || Thing.Cities in things -> CardPicture.Map
          Thing.OneList in things -> CardPicture.Places
          else -> CardPicture.Routes
        }
    return pickedPicture?.takeIf { it in possible } ?: fitting.takeIf { it in possible } ?: possible.first()
  }
}
