package com.xqus.locationr.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Shape
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Equal Earth, so that no country looks bigger than it is. X to the right and y down. */
object EqualEarth {
  fun x(latitude: Double, longitude: Double): Float {
    val t = theta(latitude)
    val slope = 9 * A4 * t.pow(8) + 7 * A3 * t.pow(6) + 3 * A2 * t * t + A1
    return (2 * sqrt(3.0) * Math.toRadians(longitude) * cos(t) / (3 * slope)).toFloat()
  }

  fun y(latitude: Double): Float {
    val t = theta(latitude)
    return -(A4 * t.pow(9) + A3 * t.pow(7) + A2 * t.pow(3) + A1 * t).toFloat()
  }

  private fun theta(latitude: Double) = asin(sqrt(3.0) / 2 * sin(Math.toRadians(latitude)))

  private const val A1 = 1.340264
  private const val A2 = -0.081106
  private const val A3 = 0.000893
  private const val A4 = 0.003796
}

enum class MapArea(west: Double, south: Double, east: Double, north: Double) {
  Europe(-11.0, 35.0, 33.0, 71.5),
  World(-180.0, -56.0, 180.0, 80.0);

  val box =
      listOf(south, (south + north) / 2, 0.0.coerceIn(south, north), north).let { latitudes ->
        Rect(
            latitudes.minOf { EqualEarth.x(it, west) },
            EqualEarth.y(north),
            latitudes.maxOf { EqualEarth.x(it, east) },
            EqualEarth.y(south),
        )
      }
}

/** Every country's outline, projected. */
class CountryPaths(geo: Geo) {
  val paths: List<Path> = geo.countries.map { project(it.shape) }

  private fun project(shape: Shape) =
      Path().apply {
        fillType = PathFillType.EvenOdd
        for (ring in shape.rings) {
          for (i in ring.indices step 2) {
            val latitude = ring[i + 1] / Shape.SCALE
            val x = EqualEarth.x(latitude, ring[i] / Shape.SCALE)
            val y = EqualEarth.y(latitude)
            if (i == 0) moveTo(x, y) else lineTo(x, y)
          }
          close()
        }
      }
}

/** @param levels 1 to 4 by country index. Countries that are not in it are drawn as never visited. */
@Composable
fun WorldMap(geo: Geo, levels: Map<Int, Int>, area: MapArea, description: String) {
  val countries = remember(geo) { CountryPaths(geo) }
  val shape = RoundedCornerShape(20.dp)
  Canvas(
      Modifier.fillMaxWidth()
          .aspectRatio(if (area == MapArea.World) 1.9f else 1f)
          .clip(shape)
          .background(Kit.lakeSoft)
          .border(1.dp, Kit.line, shape)
          .semantics { contentDescription = description },
  ) {
    val box = area.box
    val scale =
        if (area == MapArea.World) minOf(size.width / box.width, size.height / box.height)
        else maxOf(size.width / box.width, size.height / box.height)
    withTransform({
      translate(size.width / 2 - box.center.x * scale, size.height / 2 - box.center.y * scale)
      scale(scale, scale, Offset.Zero)
    }) {
      val border = Stroke(0.75.dp.toPx() / scale)
      countries.paths.forEachIndexed { index, path ->
        drawPath(path, Kit.cover[levels[index] ?: 0])
        drawPath(path, Kit.surfaceRaised, style = border)
      }
    }
  }
}
