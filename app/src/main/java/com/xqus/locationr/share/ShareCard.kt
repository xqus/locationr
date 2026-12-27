package com.xqus.locationr.share

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.graphics.createBitmap
import com.xqus.locationr.geo.City
import com.xqus.locationr.geo.Geo
import com.xqus.locationr.geo.Kind
import com.xqus.locationr.geo.Poi
import com.xqus.locationr.track.Insights
import com.xqus.locationr.track.Leg

/** The four looks of the design kit. The colours are fixed, because the card leaves the app. */
enum class CardTone(
    val background: Int,
    val ink: Int,
    /** Behind a drawing of routes. */
    val panel: Int,
    val grid: Int,
) {
  Voyage(0xFFB34420.toInt(), 0xFFFFF6EC.toInt(), 0x24000000, 0x24FFFFFF),
  Trail(0xFF1E5A41.toInt(), 0xFFF3EEE2.toInt(), 0x24000000, 0x24FFFFFF),
  Night(0xFF1E2A26.toInt(), 0xFFF3EEE2.toInt(), 0x14FFFFFF, 0x1AFFFFFF),
  Paper(0xFFFBF8F0.toInt(), 0xFF18261F.toInt(), 0xFFE8E1D0.toInt(), 0x1F18261F),
}

/** @param base how wide the design is drawn */
enum class CardShape(val height: Int, val base: Float) {
  Square(1080, 300f),
  Story(1920, 244f),
}

/** The drawing on a card. */
sealed interface Picture {
  /** The scratch map. By index of the country, 1 to 4 for how much of it was visited. */
  class Countries(val levels: Map<Int, Int>) : Picture

  /** The squares visited in one city. */
  class OneCity(val city: City, val cells: Set<Long>) : Picture

  /** @param places the visited ones to mark */
  class Routes(val legs: List<Leg>, val places: List<Poi>) : Picture

  /** The places of one list as icons, in the order of the list and without their names. */
  class OneList(val places: List<Pair<Kind, Boolean>>) : Picture
}

class CardNumber(val value: String, val label: String)

/** What a card says. Only what is in here can end up in the image. */
class CardContent(val period: String, val numbers: List<CardNumber>, val picture: Picture?)

object ShareCard {
  const val WIDTH = 1080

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

  fun draw(context: Context, geo: Geo, content: CardContent, tone: CardTone, shape: CardShape): Bitmap {
    val bitmap = createBitmap(WIDTH, shape.height)
    Drawing(context, Canvas(bitmap), geo, tone, WIDTH / shape.base, shape.height.toFloat()).draw(content)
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
}
