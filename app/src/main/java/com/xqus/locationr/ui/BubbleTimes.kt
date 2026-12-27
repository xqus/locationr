package com.xqus.locationr.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import com.xqus.locationr.R
import com.xqus.locationr.track.Bubble
import java.util.Locale
import kotlin.math.ceil

/** "35 min", "2 h 10", "26 h". Short, to fit into a circle. */
internal fun bubbleTime(bubble: Bubble): String {
  val minutes = bubble.millis / 60_000
  return when {
    minutes < 60 -> "$minutes min"
    minutes < 24 * 60 -> String.format(Locale.ROOT, "%d h %02d", minutes / 60, minutes % 60)
    else -> "${minutes / 60} h"
  }
}

/** Draws the times as pictures, because the server of the map style lacks the app's font for figures. */
internal class BubbleTimes(context: Context) {
  private val density = context.resources.displayMetrics.density
  private val paint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = ResourcesCompat.getFont(context, R.font.dm_mono) }

  /** Bare for the inside of the bubble, or in a pill to stand beside it. */
  fun draw(bubble: Bubble): Bitmap {
    return draw(bubbleTime(bubble), fits(bubble))
  }

  /** In a pill. */
  fun draw(text: String): Bitmap = draw(text, isInside = false)

  private fun draw(text: String, isInside: Boolean): Bitmap {
    paint.textSize = (if (isInside) 12 else 11) * density
    val padding = (if (isInside) 0 else 9) * density
    val width = paint.measureText(text) + 2 * padding
    val height = (if (isInside) 16 else 22) * density
    val bitmap = Bitmap.createBitmap(ceil(width).toInt(), ceil(height).toInt(), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    if (!isInside) {
      val edge = density / 2
      paint.color = Kit.surfaceRaised.toArgb()
      paint.style = Paint.Style.FILL
      canvas.drawRoundRect(edge, edge, width - edge, height - edge, height / 2, height / 2, paint)
      paint.color = Kit.lineStrong.toArgb()
      paint.style = Paint.Style.STROKE
      paint.strokeWidth = density
      canvas.drawRoundRect(edge, edge, width - edge, height - edge, height / 2, height / 2, paint)
    }
    paint.color = Kit.ink.toArgb()
    paint.style = Paint.Style.FILL
    canvas.drawText(text, padding, height / 2 - (paint.ascent() + paint.descent()) / 2, paint)
    bitmap.density = (density * 160).toInt()
    return bitmap
  }

  companion object {
    /** A figure is 7.2 dp wide at 12 sp in this font. */
    fun fits(bubble: Bubble) = bubbleTime(bubble).length * 7.2 / 2 + 3 <= bubble.radiusDp
  }
}
