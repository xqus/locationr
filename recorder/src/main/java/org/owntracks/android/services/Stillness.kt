package org.owntracks.android.services

// Added for Locationr, 2026. Not part of OwnTracks.

/**
 * Tells how long after a recorded fix the phone may count as lying still. A phone at rest indoors
 * sometimes reports a place some hundred meters away and is back at once, which should not keep it
 * looking for its position. Not thread safe.
 *
 * @param patienceMillis how long nothing may be recorded before the phone lies still
 */
internal class Stillness(private val patienceMillis: Long, private val distanceMeters: (Fix, Fix) -> Float) {
  private var place: Fix? = null

  /** The first fix far from [place], if it is not known yet whether the phone went there. */
  private var jump: Fix? = null

  /** Must get every recorded fix. The milliseconds from it until the phone counts as still. */
  fun after(fix: Fix): Long {
    val place = place
    val jump = jump
    if (place != null && jump != null && isBack(place, jump, fix)) {
      this.jump = null
      return (place.timeMillis + patienceMillis - fix.timeMillis).coerceIn(0, patienceMillis)
    }
    if (place != null && jump == null && distanceMeters(place, fix) >= JUMP_METERS) {
      this.jump = fix
    } else {
      this.place = fix
      this.jump = null
    }
    return patienceMillis
  }

  /** Someone on foot would have been seen on the way back. */
  private fun isBack(place: Fix, jump: Fix, fix: Fix) =
      fix.timeMillis - jump.timeMillis < patienceMillis &&
          distanceMeters(place, fix) <= PLACE_METERS &&
          distanceMeters(jump, fix) >= JUMP_METERS

  private companion object {
    const val JUMP_METERS = 150f
    const val PLACE_METERS = 120f
  }
}
