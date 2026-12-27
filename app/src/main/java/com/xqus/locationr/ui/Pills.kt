package com.xqus.locationr.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import com.xqus.locationr.R
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Draws short texts in a pill as pictures, because the server of the map style lacks the app's font for figures. */
internal class Pills(private val context: Context) {
  private val density = context.resources.displayMetrics.density
  private val paint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = ResourcesCompat.getFont(context, R.font.dm_mono)
        textSize = 11 * density
      }

  fun draw(text: String): Bitmap = draw(text, null, 22, Kit.ink, Kit.ink)

  /** How many peaks lie here. Its edge is pale, because the peaks are only a background. */
  fun peaks(count: Int): Bitmap =
      draw("$count", context.getDrawable(R.drawable.ic_peak_unreached), 22, Kit.inkMuted, Kit.lineStrong)

  private fun draw(text: String, icon: Drawable?, heightDp: Int, ink: Color, border: Color): Bitmap {
    val height = heightDp * density
    val end = 9 * density
    val start = if (icon == null) end else (5 + ICON_DP + 3) * density
    val width = start + paint.measureText(text) + end
    val bitmap = Bitmap.createBitmap(ceil(width).toInt(), ceil(height).toInt(), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val edge = density / 2
    paint.color = Kit.surfaceRaised.toArgb()
    paint.style = Paint.Style.FILL
    canvas.drawRoundRect(edge, edge, width - edge, height - edge, height / 2, height / 2, paint)
    paint.color = border.toArgb()
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = density
    canvas.drawRoundRect(edge, edge, width - edge, height - edge, height / 2, height / 2, paint)
    paint.color = ink.toArgb()
    paint.style = Paint.Style.FILL
    canvas.drawText(text, start, height / 2 - (paint.ascent() + paint.descent()) / 2, paint)
    if (icon != null) {
      val size = (ICON_DP * density).roundToInt()
      val left = (5 * density).roundToInt()
      val top = ((height - size) / 2).roundToInt()
      icon.setBounds(left, top, left + size, top + size)
      icon.draw(canvas)
    }
    bitmap.density = (density * 160).toInt()
    return bitmap
  }

  private companion object {
    const val ICON_DP = 12
  }
}
