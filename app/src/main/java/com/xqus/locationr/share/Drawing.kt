package com.xqus.locationr.share

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.withClip
import com.xqus.locationr.R
import com.xqus.locationr.geo.City
import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Grid
import com.xqus.locationr.geo.Kind
import com.xqus.locationr.geo.Poi
import com.xqus.locationr.geo.Shape
import com.xqus.locationr.track.Leg
import com.xqus.locationr.track.Travel
import com.xqus.locationr.ui.CountryPaths
import com.xqus.locationr.ui.EqualEarth
import com.xqus.locationr.ui.Kit
import com.xqus.locationr.ui.MapArea
import com.xqus.locationr.ui.mapIcon
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/** Draws one card. @param unit pixels for one dp of the design */
internal class Drawing(
    private val context: Context,
    private val canvas: Canvas,
    private val geo: Geo,
    private val tone: CardTone,
    private val unit: Float,
    height: Float,
) {
  private val display = ResourcesCompat.getFont(context, R.font.bricolage)!!
  private val sans = ResourcesCompat.getFont(context, R.font.figtree)!!
  private val mono = ResourcesCompat.getFont(context, R.font.dm_mono)!!
  private val left = 16 * unit
  private val right = ShareCard.WIDTH - left
  private val bottom = height - left
  private val icons = HashMap<Pair<Kind, Boolean>, Drawable>()

  fun draw(content: CardContent) {
    canvas.drawColor(tone.background)
    val brand = drawBrand()
    val period = text(mono, null, 12f)
    period.fitTo(content.period, brand - left - 10 * unit)
    canvas.drawText(content.period, left, 30 * unit, period)

    val top = 46 * unit
    val picture = content.picture
    if (picture == null) return drawLargeNumbers(content.numbers, top)
    val panel = RectF(left, top, right, drawNumbers(content.numbers) - 10 * unit)
    val clip = Path().apply { addRoundRect(panel, 12 * unit, 12 * unit, Path.Direction.CW) }
    canvas.withClip(clip) {
      when (picture) {
        is Picture.Countries -> drawCountries(picture.levels, panel)
        is Picture.OneCity -> drawCity(picture.city, picture.cells, panel)
        is Picture.Routes -> drawRoutes(picture.legs, picture.places, panel)
        is Picture.OneList -> drawPlaces(picture.places, panel)
      }
    }
  }

  /** The app's icon and name. Returns where they begin. */
  private fun drawBrand(): Float {
    val name = context.getString(R.string.app_name)
    val paint = text(mono, null, 12f)
    val textLeft = right - paint.measureText(name)
    canvas.drawText(name, textLeft, 30 * unit, paint)
    val size = 20 * unit
    val box = RectF(textLeft - 6 * unit - size, 16 * unit, textLeft - 6 * unit, 16 * unit + size)
    val corner = 5 * unit
    val clip = Path().apply { addRoundRect(box, corner, corner, Path.Direction.CW) }
    canvas.withClip(clip) {
      drawColor(Kit.trail.toArgb())
      ContextCompat.getDrawable(context, R.drawable.ic_launcher_foreground)?.run {
        // Launchers cut an icon's edges off. Its middle 72 of 108 are what is seen.
        val margin = size / 72 * 18
        setBounds(
            (box.left - margin).toInt(),
            (box.top - margin).toInt(),
            (box.right + margin).toInt(),
            (box.bottom + margin).toInt(),
        )
        draw(this@withClip)
      }
    }
    val edge =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
          style = Paint.Style.STROKE
          strokeWidth = unit
          color = 0x59FFFFFF
        }
    canvas.drawRoundRect(box, corner, corner, edge)
    return box.left
  }

  /** The numbers in one row at the bottom. Returns where the row begins. */
  private fun drawNumbers(numbers: List<CardNumber>): Float {
    if (numbers.isEmpty()) return bottom + 10 * unit
    val isFew = numbers.size <= 2
    val value = text(display, 700, if (isFew) 34f else 22f).apply { letterSpacing = -0.01f }
    val label = text(sans, 600, if (isFew) 12f else 11f).soften()
    fun widths() = numbers.map { max(value.measureText(it.value), label.measureText(it.label)) }
    val gaps = 18 * unit * (numbers.size - 1)
    val room = right - left - gaps
    if (widths().sum() > room) {
      val shrink = room / widths().sum()
      value.textSize *= shrink
      label.textSize *= shrink
    }
    val rowHeight = (if (isFew) 53 else 39) * unit
    var x = left
    numbers.zip(widths()).forEach { (number, width) ->
      canvas.drawText(number.value, x, bottom - (if (isFew) 24 else 19) * unit, value)
      canvas.drawText(number.label, x, bottom - 4 * unit, label)
      x += width + 18 * unit
    }
    return bottom - rowHeight
  }

  /** The numbers below each other, when there is no picture. */
  private fun drawLargeNumbers(numbers: List<CardNumber>, top: Float) {
    if (numbers.isEmpty()) return
    val row = min((bottom - top) / numbers.size, 130 * unit)
    val first = bottom - row * numbers.size
    numbers.forEachIndexed { i, number ->
      val end = first + row * (i + 1)
      val label = text(sans, 600, 14f).soften()
      val value = text(display, 800, min(row / unit * 0.62f, 72f)).apply { letterSpacing = -0.02f }
      value.fitTo(number.value, right - left)
      canvas.drawText(number.label, left, end - 6 * unit, label)
      canvas.drawText(number.value, left, end - 24 * unit, value)
    }
  }

  private fun drawCountries(levels: Map<Int, Int>, panel: RectF) {
    canvas.drawRect(panel, fill(Kit.lakeSoft.toArgb()))
    val middles =
        levels.keys
            .mapNotNull { middle(geo.countries[it].shape) }
            .map { (latitude, longitude) -> EqualEarth.x(latitude, longitude) to EqualEarth.y(latitude) }
    val area =
        MapArea.entries.firstOrNull { area ->
          area != MapArea.World &&
              middles.all { (x, y) -> x in area.box.left..area.box.right && y in area.box.top..area.box.bottom }
        } ?: MapArea.World
    val box = if (area == MapArea.World) around(middles, area.box) else area.box
    val scale = min(panel.width() / box.width, panel.height() / box.height)
    val world = MapArea.World.box
    val x = within(box.center.x, panel.width() / scale / 2, world.left, world.right)
    val y = within(box.center.y, panel.height() / scale / 2, world.top, world.bottom)
    val place = placement(x, y, scale, panel)
    val border = line(Kit.surfaceRaised.toArgb(), if (area == MapArea.World) 0.3f else 0.75f)
    CountryPaths(geo).paths.forEachIndexed { index, path ->
      val placed = Path(path.asAndroidPath()).apply { transform(place) }
      // A shade darker than in the app, because a card is seen small and only for a moment.
      val shade = levels[geo.countries[index].counted]?.let { min(it + 1, Kit.cover.lastIndex) } ?: 0
      canvas.drawPath(placed, fill(Kit.cover[shade].toArgb()))
      canvas.drawPath(placed, border)
    }
  }

  /** The part of the [world] with these places. Much of it is empty sea, and a tall card has no room for that. */
  private fun around(places: List<Pair<Float, Float>>, world: Rect): Rect {
    if (places.isEmpty()) return world
    val margin = world.width / 9
    return Rect(
            places.minOf { it.first } - margin,
            places.minOf { it.second } - margin,
            places.maxOf { it.first } + margin,
            places.maxOf { it.second } + margin,
        )
        .intersect(world)
  }

  /** Moves the [middle] of what is shown, so that as little as possible is beyond the edges of the world. */
  private fun within(middle: Float, half: Float, from: Float, to: Float): Float =
      if (2 * half >= to - from) (from + to) / 2 else middle.coerceIn(from + half, to - half)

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

  /** Places a small part of the earth, where a flat drawing is close enough. */
  private class Flat(south: Double, north: Double, west: Double, east: Double, area: RectF) {
    private val squeeze = cos(Math.toRadians((south + north) / 2))
    private val middleX = (west + east) / 2
    private val middleY = (south + north) / 2
    private val scale =
        min(area.width() / max((east - west) * squeeze, SMALLEST), area.height() / max(north - south, SMALLEST))
    private val centerX = area.centerX()
    private val centerY = area.centerY()

    fun x(longitude: Double) = (centerX + (longitude - middleX) * squeeze * scale).toFloat()

    fun y(latitude: Double) = (centerY - (latitude - middleY) * scale).toFloat()

    private companion object {
      /** About 500 m, so that a few steps don't look like a journey. */
      const val SMALLEST = 0.0045
    }
  }

  private fun drawCity(city: City, cells: Set<Long>, panel: RectF) {
    canvas.drawRect(panel, fill(Kit.surfaceSunken.toArgb()))
    val shape = city.shape
    val inner = RectF(panel).apply { inset(12 * unit, 12 * unit) }
    val flat =
        Flat(
            shape.south / Shape.SCALE,
            shape.north / Shape.SCALE,
            shape.west / Shape.SCALE,
            shape.east / Shape.SCALE,
            inner,
        )
    val outline =
        Path().apply {
          fillType = Path.FillType.EVEN_ODD
          for (ring in shape.rings) {
            for (i in ring.indices step 2) {
              val x = flat.x(ring[i] / Shape.SCALE)
              val y = flat.y(ring[i + 1] / Shape.SCALE)
              if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
          }
        }
    canvas.drawPath(outline, fill(Kit.surfaceRaised.toArgb()))
    val square = fill(Kit.trail.toArgb())
    for (cell in cells) {
      val x = flat.x(Grid.west(cell))
      val y = flat.y(Grid.north(cell))
      // At least a dot, so that one square of a large city can be seen.
      val side = max(flat.x(Grid.east(cell)) - x, 2.5f * unit)
      canvas.drawRect(x, y, x + side, y + side, square)
    }
    canvas.drawPath(outline, line(Kit.lineStrong.toArgb(), 1f))
  }

  private fun drawRoutes(legs: List<Leg>, places: List<Poi>, panel: RectF) {
    canvas.drawRect(panel, fill(tone.panel))
    val points = legs.flatMap { it.points }
    val south = points.minOf { it.latitude }
    val north = points.maxOf { it.latitude }
    val west = points.minOf { it.longitude }
    val east = points.maxOf { it.longitude }
    val inner = RectF(panel).apply { inset(24 * unit, 24 * unit) }
    val place: (Double, Double) -> Pair<Float, Float>
    if (max(north - south, east - west) < FAR_DEGREES) {
      drawGrid(panel)
      val flat = Flat(south, north, west, east, inner)
      place = { latitude, longitude -> flat.x(longitude) to flat.y(latitude) }
    } else {
      // The outlines are too rough to put behind a walk, but a long trip needs them to make sense.
      val xs = points.map { EqualEarth.x(it.latitude, it.longitude) }
      val ys = points.map { EqualEarth.y(it.latitude) }
      val scale = min(inner.width() / (xs.max() - xs.min()), inner.height() / (ys.max() - ys.min()))
      val matrix = placement((xs.min() + xs.max()) / 2, (ys.min() + ys.max()) / 2, scale, inner)
      val land = fill(tone.grid)
      for (path in CountryPaths(geo).paths) {
        canvas.drawPath(Path(path.asAndroidPath()).apply { transform(matrix) }, land)
      }
      val at = FloatArray(2)
      place = { latitude, longitude ->
        at[0] = EqualEarth.x(latitude, longitude)
        at[1] = EqualEarth.y(latitude)
        matrix.mapPoints(at)
        at[0] to at[1]
      }
    }

    for (leg in legs) {
      val path = Path()
      leg.points.forEachIndexed { i, point ->
        val (x, y) = place(point.latitude, point.longitude)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
      }
      val isFoot = leg.travel == Travel.Foot
      val paint = line(tone.ink, if (isFoot) 3.5f else 2f)
      if (!isFoot) paint.pathEffect = DashPathEffect(floatArrayOf(2 * unit, 5 * unit), 0f)
      canvas.drawPath(path, paint)
    }
    drawEnds(place, points.first().let { it.latitude to it.longitude }, points.last().let { it.latitude to it.longitude })
    for (poi in places) {
      val (x, y) = place(poi.latitude, poi.longitude)
      if (panel.contains(x, y)) drawIcon(poi.kind, isReached = true, x, y, 18 * unit)
    }
  }

  /** Six in a row, or more and smaller ones for a longer list. */
  private fun drawPlaces(places: List<Pair<Kind, Boolean>>, panel: RectF) {
    canvas.drawRect(panel, fill(tone.panel))
    val inner = RectF(panel).apply { inset(14 * unit, 14 * unit) }
    fun rows(columns: Int) = (inner.height() / (inner.width() / columns)).toInt()
    val columns = (6..MOST_COLUMNS).firstOrNull { it * rows(it) >= places.size } ?: MOST_COLUMNS
    val room = columns * rows(columns)
    // Of a very long list there is room for a part, and the visited ones must not be the ones left out.
    val shown = if (places.size <= room) places else places.sortedByDescending { it.second }.take(room)
    val cell = inner.width() / columns
    val lines = (shown.size + columns - 1) / columns
    val top = inner.centerY() - cell * lines / 2
    // As even as possible, so that no place is alone on the last line.
    shown.chunked((shown.size + lines - 1) / lines).forEachIndexed { row, line ->
      val start = inner.centerX() - cell * line.size / 2
      line.forEachIndexed { i, (kind, isReached) ->
        drawIcon(kind, isReached, start + cell * (i + 0.5f), top + cell * (row + 0.5f), cell * 0.75f)
      }
    }
  }

  private fun drawIcon(kind: Kind, isReached: Boolean, x: Float, y: Float, size: Float) {
    val icon = icons.getOrPut(kind to isReached) { ContextCompat.getDrawable(context, kind.mapIcon(isReached))!! }
    val half = size / 2
    icon.setBounds((x - half).toInt(), (y - half).toInt(), (x + half).toInt(), (y + half).toInt())
    icon.draw(canvas)
  }

  private fun drawGrid(panel: RectF) {
    val paint = line(tone.grid, 1f)
    val step = 26 * unit
    var x = panel.left + 14 * unit
    while (x < panel.right) {
      canvas.drawLine(x, panel.top, x, panel.bottom, paint)
      x += step
    }
    var y = panel.top + 14 * unit
    while (y < panel.bottom) {
      canvas.drawLine(panel.left, y, panel.right, y, paint)
      y += step
    }
  }

  /** A square where the routes start and a gold dot where they end. */
  private fun drawEnds(
      place: (Double, Double) -> Pair<Float, Float>,
      start: Pair<Double, Double>,
      end: Pair<Double, Double>,
  ) {
    val (startX, startY) = place(start.first, start.second)
    val half = 5.5f * unit
    canvas.drawRoundRect(
        startX - half, startY - half, startX + half, startY + half, 2 * unit, 2 * unit, fill(tone.ink),
    )
    val (endX, endY) = place(end.first, end.second)
    canvas.drawCircle(endX, endY, 6 * unit, fill(Kit.summit.toArgb()))
    canvas.drawCircle(endX, endY, 6 * unit, line(tone.ink, 2.5f))
  }

  private fun fill(ink: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink }

  private fun line(ink: Int, width: Float) =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = width * unit
        color = ink
      }

  private fun text(font: Typeface, weight: Int?, size: Float) =
      Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = font
        if (weight != null) fontVariationSettings = "'wght' $weight"
        textSize = size * unit
        color = tone.ink
      }

  private fun Paint.soften() = apply { alpha = 0xE0 }

  private fun Paint.fitTo(text: String, width: Float) {
    val measured = measureText(text)
    if (measured > width) textSize *= width / measured
  }

  private companion object {
    /** About 300 km. */
    const val FAR_DEGREES = 2.7
    const val MOST_COLUMNS = 14
  }
}
