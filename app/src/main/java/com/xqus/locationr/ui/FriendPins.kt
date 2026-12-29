package com.xqus.locationr.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import com.xqus.locationr.R
import java.util.Locale
import kotlin.math.ceil

/** A friend on the map. */
data class FriendPin(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    /** Seen so long ago that they may be somewhere else. The details say when. */
    val isOld: Boolean,
)

/** A phone that lies still can take 25 minutes from one message to the next. */
internal const val OLD_MILLIS = 30 * 60_000L

/** How much of an old one is seen on the map, where nothing else tells that it is old. */
internal const val OLD_OPACITY = 0.6

/** White letters can be read on all of these, and none is the color of a route. */
private val friendColors =
    listOf(
        Kit.lake,
        Color(0xFF7B3F8C),
        Color(0xFFA8325E),
        Color(0xFF4B5563),
        Color(0xFF5F6B1E),
        Color(0xFF6B2437),
        Color(0xFF3F4FA3),
        Color(0xFF7A4A1E),
    )

/** The same for the same name, everywhere in the app and each time it starts. */
internal fun friendColor(name: String): Color =
    friendColors[name.trim().lowercase(Locale.ROOT).hashCode().mod(friendColors.size)]

/** The first letter of the name. It may take two characters, as an emoji does. */
internal fun initial(name: String): String {
  val trimmed = name.trim()
  if (trimmed.isEmpty()) return "?"
  return trimmed.substring(0, trimmed.offsetByCodePoints(0, 1)).uppercase(Locale.ROOT)
}

/** Draws friends as pictures, because the server of the map style lacks the app's font. */
internal class FriendPins(context: Context) {
  private val density = context.resources.displayMetrics.density
  private val paint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = ResourcesCompat.getFont(context, R.font.figtree)
        fontVariationSettings = "'wght' 600"
        textAlign = Paint.Align.CENTER
      }

  fun draw(name: String): Bitmap {
    val size = ceil(SIZE_DP * density).toInt()
    val middle = size / 2f
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    // Each part is a ring of its own, because the map is to be seen through them, and not the one below.
    val outer = middle - EDGE_DP * density
    val inner = outer - RING_DP * density
    paint.color = friendColor(name).copy(alpha = SEE_THROUGH).toArgb()
    canvas.drawCircle(middle, middle, inner, paint)
    ring(canvas, middle, inner, outer, Kit.surfaceRaised.copy(alpha = SEE_THROUGH))
    // The pale ring alone would be lost on the light map.
    ring(canvas, middle, outer, middle, Kit.ink)
    paint.color = Color.White.toArgb()
    paint.textSize = LETTER_DP * density
    canvas.drawText(initial(name), middle, middle - (paint.ascent() + paint.descent()) / 2, paint)
    bitmap.density = (density * 160).toInt()
    return bitmap
  }

  private fun ring(canvas: Canvas, middle: Float, from: Float, to: Float, color: Color) {
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = to - from
    paint.color = color.toArgb()
    canvas.drawCircle(middle, middle, (from + to) / 2, paint)
    paint.style = Paint.Style.FILL
  }

  companion object {
    private const val SIZE_DP = 38.5f
    private const val EDGE_DP = 1.25f
    private const val RING_DP = 2.5f
    private const val LETTER_DP = 17f

    /** The map shows through, but the white letter can still be read. */
    private const val SEE_THROUGH = 0.55f

    /** The picture is the same for all friends with this letter and color. */
    fun picture(name: String) = "friend-${initial(name)}-${friendColor(name).toArgb()}"
  }
}
