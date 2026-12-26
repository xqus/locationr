package com.xqus.locationr.share

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.ui.graphics.asAndroidPath
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import com.xqus.locationr.R
import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Shape
import com.xqus.locationr.track.Insights
import com.xqus.locationr.track.Leg
import com.xqus.locationr.track.Travel
import com.xqus.locationr.ui.CountryPaths
import com.xqus.locationr.ui.EqualEarth
import com.xqus.locationr.ui.MapArea
import kotlin.math.max
import kotlin.math.min

/** The four looks of the design kit. The colours are fixed, because the card leaves the app. */
enum class CardTone(
    val background: Int,
    val ink: Int,
    val soft: Int,
    val line: Int,
    val land: Int,
    val hit: Int,
) {
  Voyage(0xFF9A3A18.toInt(), Color.WHITE, 0xC7FFFFFF.toInt(), 0x29FFFFFF, 0x38FFFFFF, 0xFFF2C14E.toInt()),
  Trail(0xFF1E5A41.toInt(), Color.WHITE, 0xC7FFFFFF.toInt(), 0x29FFFFFF, 0x38FFFFFF, 0xFFF2C14E.toInt()),
  Night(0xFF0F1814.toInt(), Color.WHITE, 0xC7FFFFFF.toInt(), 0x29FFFFFF, 0x38FFFFFF, 0xFF6CC499.toInt()),
  Paper(
      0xFFF3EEE2.toInt(),
      0xFF18261F.toInt(),
      0xFF4F5C53.toInt(),
      0xFFD8CFBB.toInt(),
      0xFFE1D9C6.toInt(),
      0xFF1E5A41.toInt(),
  ),
}

/** What a card says. Only what is in here can end up in the image. */
class CardContent(
    val overline: String,
    val number: String,
    /** The same text in several lengths, the longest first. The first that fits is used. */
    val titles: List<String>,
    val footnote: String,
    /** Indexes of countries. */
    val countries: Set<Int>,
    /** Exact routes instead of the map of countries. */
    val legs: List<Leg>?,
)

object ShareCard {
  const val WIDTH = 1080
  const val HEIGHT = 1350

  /** The design is drawn 320 wide. */
  private const val UNIT = WIDTH / 320f

  /**
   * The routes without the parts near private places. A leg that passes one is cut in two, so the
   * line does not jump across.
   */
  fun withoutPrivatePlaces(legs: List<Leg>, insights: Insights): List<Leg> =
      legs.flatMap { leg ->
        val parts = ArrayList<Leg>()
        var start = 0
        for (i in 0..leg.points.size) {
          val isHidden =
              i == leg.points.size || insights.isPrivate(leg.points[i].latitude, leg.points[i].longitude)
          if (isHidden) {
            if (i - start >= 2) parts += Leg(leg.travel, leg.points.subList(start, i))
            start = i + 1
          }
        }
        parts
      }

  fun draw(context: Context, geo: Geo, content: CardContent, tone: CardTone): Bitmap {
    val bitmap = createBitmap(WIDTH, HEIGHT)
    val canvas = Canvas(bitmap)
    canvas.drawColor(tone.background)
    val display = ResourcesCompat.getFont(context, R.font.bricolage)!!
    val sans = ResourcesCompat.getFont(context, R.font.figtree)!!
    val left = 24 * UNIT
    val right = WIDTH - left

    canvas.drawText(content.overline.uppercase(), left, 40 * UNIT, text(sans, 700, 11f, tone.soft, 0.08f))

    val map = RectF(left, 60 * UNIT, right, 212 * UNIT)
    if (content.legs.isNullOrEmpty()) drawCountries(canvas, geo, content.countries, tone, map)
    else drawRoutes(canvas, geo, content.legs, tone, map)

    val number = text(display, 800, 76f, tone.ink, -0.04f)
    number.fitTo(content.number, right - left)
    canvas.drawText(content.number, left, 288 * UNIT, number)
    val title = text(display, 600, 20f, tone.ink, -0.01f)
    val wrapped = content.titles.map { lines(it, title, right - left) }
    (wrapped.firstOrNull { it.size <= 2 } ?: wrapped.last()).take(2).forEachIndexed { i, line ->
      canvas.drawText(line, left, (314 + 24 * i) * UNIT, title)
    }

    val rule = Paint().apply { color = tone.line }
    canvas.drawRect(left, 354 * UNIT, right, 355 * UNIT, rule)
    canvas.drawText(context.getString(R.string.app_name), left, 379 * UNIT, text(display, 700, 17f, tone.ink, -0.01f))
    val foot = text(sans, 500, 12f, tone.soft, 0f).apply { textAlign = Paint.Align.RIGHT }
    canvas.drawText(content.footnote, right, 378 * UNIT, foot)
    return bitmap
  }

  /** Saves to the phone's own Pictures folder. Nothing is uploaded. */
  fun save(context: Context, bitmap: Bitmap): Uri {
    val resolver = context.contentResolver
    val values =
        ContentValues().apply {
          put(MediaStore.Images.Media.DISPLAY_NAME, "Locationr ${System.currentTimeMillis()}.png")
          put(MediaStore.Images.Media.MIME_TYPE, "image/png")
          put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Locationr")
          put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    val uri =
        checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) { "No storage" }
    checkNotNull(resolver.openOutputStream(uri)).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    values.clear()
    values.put(MediaStore.Images.Media.IS_PENDING, 0)
    resolver.update(uri, values, null, null)
    return uri
  }

  private fun drawCountries(canvas: Canvas, geo: Geo, countries: Set<Int>, tone: CardTone, area: RectF) {
    // Europe if that holds them all, else the world.
    val europe = MapArea.Europe.box
    val isEurope =
        countries.all { index ->
          val (latitude, longitude) = middle(geo.countries[index].shape) ?: return@all true
          val x = EqualEarth.x(latitude, longitude)
          val y = EqualEarth.y(latitude)
          x in europe.left..europe.right && y in europe.top..europe.bottom
        }
    val box = if (isEurope) europe else MapArea.World.box
    val scale = min(area.width() / box.width, area.height() / box.height)
    val place = placement(box.center.x, box.center.y, scale, area)
    canvas.withClip(RectF(box.left, box.top, box.right, box.bottom).also(place::mapRect)) {
      drawLand(canvas, geo, countries, tone.hit, tone.land, place)
    }
  }

  /** The middle of a country's largest piece. Its islands can be far away. */
  private fun middle(shape: Shape): Pair<Double, Double>? {
    fun box(ring: IntArray) =
        RectF(
            ring.filterIndexed { i, _ -> i % 2 == 0 }.min().toFloat(),
            ring.filterIndexed { i, _ -> i % 2 == 1 }.min().toFloat(),
            ring.filterIndexed { i, _ -> i % 2 == 0 }.max().toFloat(),
            ring.filterIndexed { i, _ -> i % 2 == 1 }.max().toFloat(),
        )
    val largest = shape.rings.map(::box).maxByOrNull { it.width() * it.height() } ?: return null
    return largest.centerY() / Shape.SCALE to largest.centerX() / Shape.SCALE
  }

  private fun placement(centerX: Float, centerY: Float, scale: Float, area: RectF) =
      Matrix().apply {
        setScale(scale, scale)
        postTranslate(area.centerX() - centerX * scale, area.centerY() - centerY * scale)
      }

  private fun drawLand(canvas: Canvas, geo: Geo, countries: Set<Int>, hit: Int, land: Int, place: Matrix) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    CountryPaths(geo).paths.forEachIndexed { index, path ->
      paint.color = if (index in countries) hit else land
      canvas.drawPath(Path(path.asAndroidPath()).apply { transform(place) }, paint)
    }
  }

  private fun drawRoutes(canvas: Canvas, geo: Geo, legs: List<Leg>, tone: CardTone, area: RectF) {
    val points = legs.flatMap { it.points }
    val xs = points.map { EqualEarth.x(it.latitude, it.longitude) }
    val ys = points.map { EqualEarth.y(it.latitude) }
    val width = max(xs.max() - xs.min(), 1e-6f)
    val height = max(ys.max() - ys.min(), 1e-6f)
    val scale = min(area.width() / width, area.height() / height)
    val place = placement(xs.min() + width / 2, ys.min() + height / 2, scale, area)
    // The borders are too rough to put behind a walk, but a long trip needs them to make sense.
    if (max(width, height) > 0.05) {
      canvas.withClip(RectF(0f, area.top - 8 * UNIT, WIDTH.toFloat(), area.bottom + 8 * UNIT)) {
        drawLand(canvas, geo, emptySet(), tone.land, tone.land, place)
      }
    }
    val line =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
          style = Paint.Style.STROKE
          strokeCap = Paint.Cap.ROUND
          strokeJoin = Paint.Join.ROUND
          strokeWidth = 2.5f * UNIT
        }
    val at = FloatArray(2)
    for (leg in legs) {
      val path = Path()
      leg.points.forEachIndexed { i, point ->
        at[0] = EqualEarth.x(point.latitude, point.longitude)
        at[1] = EqualEarth.y(point.latitude)
        place.mapPoints(at)
        if (i == 0) path.moveTo(at[0], at[1]) else path.lineTo(at[0], at[1])
      }
      val isFoot = leg.travel == Travel.Foot
      line.color = if (isFoot) tone.hit else tone.ink
      line.pathEffect = if (isFoot) null else DashPathEffect(floatArrayOf(2 * UNIT, 6 * UNIT), 0f)
      canvas.drawPath(path, line)
    }
  }

  private fun text(font: Typeface, weight: Int, size: Float, ink: Int, spacing: Float) =
      Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = font
        fontVariationSettings = "'wght' $weight"
        textSize = size * UNIT
        color = ink
        letterSpacing = spacing
      }

  private fun Paint.fitTo(text: String, width: Float) {
    val measured = measureText(text)
    if (measured > width) textSize *= width / measured
  }

  private fun lines(text: String, paint: Paint, width: Float): List<String> {
    val lines = ArrayList<String>()
    for (word in text.split(' ')) {
      val longer = lines.lastOrNull()?.let { "$it $word" }
      if (longer != null && paint.measureText(longer) <= width) lines[lines.size - 1] = longer else lines += word
    }
    return lines
  }
}
