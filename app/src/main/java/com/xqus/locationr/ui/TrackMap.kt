package com.xqus.locationr.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.location.Location
import android.view.Gravity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withStarted
import com.xqus.locationr.LocationrApp
import com.xqus.locationr.R
import com.xqus.locationr.geo.Grid
import com.xqus.locationr.geo.Kind
import com.xqus.locationr.track.Drift
import com.xqus.locationr.track.Drifts
import com.xqus.locationr.track.Hotspot
import com.xqus.locationr.track.Hotspots
import com.xqus.locationr.track.Leg
import com.xqus.locationr.track.Tracks
import com.xqus.locationr.track.Travel
import com.xqus.locationr.vault.Zone
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.accumulated
import org.maplibre.android.style.expressions.Expression.all
import org.maplibre.android.style.expressions.Expression.concat
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.exponential
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.gt
import org.maplibre.android.style.expressions.Expression.has
import org.maplibre.android.style.expressions.Expression.heatmapDensity
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.max
import org.maplibre.android.style.expressions.Expression.not
import org.maplibre.android.style.expressions.Expression.product
import org.maplibre.android.style.expressions.Expression.rgba
import org.maplibre.android.style.expressions.Expression.step
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.sum
import org.maplibre.android.style.expressions.Expression.switchCase
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.HeatmapLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillAntialias
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.heatmapColor
import org.maplibre.android.style.layers.PropertyFactory.heatmapIntensity
import org.maplibre.android.style.layers.PropertyFactory.heatmapOpacity
import org.maplibre.android.style.layers.PropertyFactory.heatmapRadius
import org.maplibre.android.style.layers.PropertyFactory.heatmapWeight
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconOpacity
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textOptional
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

/** OpenFreeMap's light OpenStreetMap style, unless the user chose another. No account or key, and app use is allowed. */
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/positron"
private const val TRACK_SOURCE = "tracks"

/** The way from the end of the route to the position of the phone. */
private const val HERE_SOURCE = "here"

/** Paler than the route, because it is not recorded yet. */
private const val HERE_OPACITY = 0.5f

/** The map learns its position about once a second. */
private const val HERE_MILLIS = 1_000L

private const val SQUARE_SOURCE = "squares"
private const val DRIFT_SOURCE = "drifts"
private const val PLACE_SOURCE = "places"

/** All the places but the picked one. */
private const val PLACE_GROUP_SOURCE = "place-groups"

private const val MARKER_SOURCE = "markers"
private const val FRIEND_SOURCE = "friends"
private const val ZONE_SOURCE = "zones"
private const val ZONE_NAME_SOURCE = "zone-names"

/** Half of what is seen around the middle, so that the circle fits on a small phone. */
private const val FOCUS_DP = 100.0

/** From this zoom on no places are grouped. */
private const val PLACE_ZOOM = 11

/** The names would hide the map, so they wait until it shows single houses. */
private const val PLACE_NAME_ZOOM = 16f

/** From further away only groups with a reached place are drawn. The others would cover the map. */
private const val UNREACHED_ZOOM = 8.5f

/** The size of the pictures, which is that of a picked place. The others are drawn smaller, to stay in the background. */
private const val PLACE_DP = 33
private const val PICKED_PLACE_SIZE = 1f
private const val FAR_PLACE_SIZE = 11f / PLACE_DP
private const val PLACE_SIZE = 14f / PLACE_DP

/** From [PLACE_NAME_ZOOM] on. There is room for larger icons when the map shows single houses. */
private const val NEAR_PLACE_SIZE = 26f / PLACE_DP
private const val PLACE_GROUP_DP = 92

/** Between these the spots of a stay may grow with the map. */
private const val FAR_ZOOM = 8
private const val NEAREST_ZOOM = 22

/** The map multiplies all heat with this. */
private const val HEAT_FACTOR = 0.3989

/** Around the tap, beyond the edge of the picture that is hit. */
private const val TAP_DP = 6

/** A place is drawn much smaller than a friend, but is as easy to hit. */
private const val PLACE_TAP_DP = 17

private const val SQUARE_METERS = 324.0
private const val LEAST_SQUARE_DP = 20.0

/** What to draw, from bottom to top. */
data class MapContent(
    val zones: List<Zone> = emptyList(),
    val squares: List<Hotspot> = emptyList(),
    val legs: List<Leg> = emptyList(),
    /** The stays. The [legs] end at their edges. */
    val drifts: List<Drift> = emptyList(),
    /** They are grouped where they are close together. */
    val places: PlacePins? = null,
    val markers: List<Marker> = emptyList(),
    val friends: List<FriendPin> = emptyList(),
    /** Latitudes and longitudes the first view should hold. */
    val fit: List<Pair<Double, Double>> = emptyList(),
)

data class Marker(val latitude: Double, val longitude: Double, val kind: Kind, val label: String) {
  enum class Kind(val color: Color) {
    Peak(Kit.summit),
    Stay(Kit.voyage),
    Post(Kit.trail),
  }
}

/** Where to put the middle of the map, and how much should be seen around it. */
data class MapFocus(val latitude: Double, val longitude: Double, val radiusMeters: Int)

/** Where the middle of the map is. */
data class MapCenter(val latitude: Double, val longitude: Double, val zoom: Double) {
  /** False before the map has told. */
  val isKnown
    get() = zoom > 0

  /** How large something is on the screen. */
  fun dpFor(meters: Int): Double = if (isKnown) meters / metersPerDp(latitude, zoom) else 0.0
}

/** The world is 512 dp wide at zoom 0. */
private fun metersPerDp(latitude: Double, zoom: Double) = EQUATOR_METERS * cos(Math.toRadians(latitude)) / 512 / 2.0.pow(zoom)

private const val EQUATOR_METERS = 40_075_016.686

/** The part of the map that nothing covers. */
data class MapInsets(val top: Dp, val bottom: Dp, val side: Dp)

/**
 * @param fitKey the view is fitted to the content once for each value
 * @param ready true once the content is complete, so the view can fit it
 * @param toHere what to draw from the route to the position of the phone, with [showPosition]
 * @param followRequest increase to center on the user
 * @param isInteractive false for a picture inside a scrolling page
 * @param focus moves the map whenever it changes, instead of fitting it to the content
 * @param isClipped the map has round corners or scrolls with the page around it
 * @param onFriend gets the id of a friend who is tapped
 * @param onPlace gets the index of a place that is tapped
 * @param onView gets the middle of the map whenever it moves, once [focus] is in place
 */
@SuppressLint("MissingPermission")
@Composable
fun TrackMap(
    content: MapContent,
    ready: Boolean,
    insets: MapInsets,
    modifier: Modifier = Modifier,
    fitKey: Any = Unit,
    showPosition: Boolean = false,
    toHere: ((Location) -> Leg?)? = null,
    followRequest: Int = 0,
    isInteractive: Boolean = true,
    focus: MapFocus? = null,
    isClipped: Boolean = !isInteractive,
    onView: ((MapCenter) -> Unit)? = null,
    onFriend: ((String) -> Unit)? = null,
    onPlace: ((Int) -> Unit)? = null,
    onFailed: (Boolean) -> Unit = {},
) {
  val context = LocalContext.current
  val density = LocalDensity.current
  val currentOnFailed by rememberUpdatedState(onFailed)
  val currentOnView by rememberUpdatedState(onView)
  val currentOnFriend by rememberUpdatedState(onFriend)
  val currentOnPlace by rememberUpdatedState(onPlace)
  var map by remember { mutableStateOf<MapLibreMap?>(null) }
  var style by remember { mutableStateOf<Style?>(null) }
  var fitted by remember { mutableStateOf<Any?>(null) }
  /** In steps, because the lines are cut anew for each. */
  var zoomStep by remember { mutableDoubleStateOf(3.0) }

  val side = with(density) { insets.side.roundToPx() }
  val top = with(density) { insets.top.roundToPx() }
  val bottom = with(density) { insets.bottom.roundToPx() }

  var failures by remember { mutableIntStateOf(0) }
  val styleBuilder = {
    val styleUrl = (context.applicationContext as LocationrApp).settings.mapStyle.ifEmpty { STYLE_URL }
    Style.Builder().fromUri(styleUrl)
  }
  val pills = remember { Pills(context) }
  val view = remember {
    (context.applicationContext as LocationrApp).mapReady
    // A texture can be clipped and scrolled with the page around it. It is slower, so only there.
    MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(isClipped)).apply {
      onCreate(null)
      // Android would darken the whole map while it has keyboard focus.
      defaultFocusHighlightEnabled = false
      addOnDidFailLoadingMapListener {
        currentOnFailed(true)
        failures++
      }
      addOnDidFinishLoadingMapListener { currentOnFailed(false) }
      // How many places a group has is known only once it is on the screen.
      addOnStyleImageMissingListener { id ->
        val kind = listOf(PEAKS, MIXED).firstOrNull(id::startsWith)
        val numbers = kind?.let { id.removePrefix(it).split('/').mapNotNull(String::toIntOrNull) }
        if (numbers?.size == 2) style?.addImage(id, pills.places(numbers[1], numbers[0], isPeaks = kind == PEAKS))
      }
      getMapAsync { loaded ->
        map = loaded
        loaded.uiSettings.isLogoEnabled = false
        // The credit is printed below the card.
        loaded.uiSettings.isAttributionEnabled = false
        if (!isInteractive) loaded.uiSettings.setAllGesturesEnabled(false)
        loaded.uiSettings.compassGravity = Gravity.TOP or Gravity.END
        loaded.uiSettings.setCompassMargins(0, with(density) { 120.dp.roundToPx() }, with(density) { 20.dp.roundToPx() }, 0)
        loaded.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(62.0, 12.0), 3.0))
        loaded.setStyle(styleBuilder())
        // Not as the callback of setStyle, which is forgotten if the first try to load fails.
        loaded.getStyle {
          it.addHistoryLayers()
          style = it
          currentOnFailed(false)
        }
      }
    }
  }

  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle, view) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_START -> view.onStart()
        Lifecycle.Event.ON_RESUME -> view.onResume()
        Lifecycle.Event.ON_PAUSE -> view.onPause()
        Lifecycle.Event.ON_STOP -> view.onStop()
        else -> {}
      }
    }
    // Replays the events up to the current state, so the view catches up by itself.
    lifecycle.addObserver(observer)
    onDispose {
      lifecycle.removeObserver(observer)
      if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
      if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
      view.onDestroy()
    }
  }

  AndroidView({ view }, modifier)

  // The map library gives up after some errors. Try again, less and less often, but only while the map is seen.
  LaunchedEffect(failures) {
    if (failures == 0 || style != null) return@LaunchedEffect
    delay((failures * 5_000L).coerceAtMost(60_000L))
    lifecycle.withStarted { if (style == null) map?.setStyle(styleBuilder()) }
  }

  val pins = remember { FriendPins(context) }
  LaunchedEffect(style, content) {
    val loadedStyle = style ?: return@LaunchedEffect
    loadedStyle.getSourceAs<GeoJsonSource>(ZONE_SOURCE)?.setGeoJson(circles(content.zones))
    loadedStyle.getSourceAs<GeoJsonSource>(ZONE_NAME_SOURCE)?.setGeoJson(names(content.zones))
    loadedStyle.getSourceAs<GeoJsonSource>(DRIFT_SOURCE)?.setGeoJson(drifts(content.drifts))
    for (kind in Kind.entries) {
      for (isReached in listOf(true, false)) {
        val picture = placePicture(kind, isReached)
        if (loadedStyle.getImage(picture) == null) loadedStyle.addImage(picture, drawPlace(context, kind, isReached))
      }
    }
    loadedStyle.getSourceAs<GeoJsonSource>(PLACE_SOURCE)?.setGeoJson(picked(content.places))
    loadedStyle.getSourceAs<GeoJsonSource>(MARKER_SOURCE)?.setGeoJson(markers(content.markers))
    for (friend in content.friends) {
      val picture = FriendPins.picture(friend.name)
      if (loadedStyle.getImage(picture) == null) loadedStyle.addImage(picture, pins.draw(friend.name))
    }
    loadedStyle.getSourceAs<GeoJsonSource>(FRIEND_SOURCE)?.setGeoJson(friends(content.friends))
  }

  LaunchedEffect(style, content.places) {
    val loadedStyle = style ?: return@LaunchedEffect
    val places = content.places ?: return@LaunchedEffect
    val json = withContext(Dispatchers.Default) { places.toGeoJson() }
    loadedStyle.getSourceAs<GeoJsonSource>(PLACE_GROUP_SOURCE)?.setGeoJson(json)
  }

  val squareTimes = squareTimes(content.squares, zoomStep)
  LaunchedEffect(style, content.squares, squareTimes) {
    val loadedStyle = style ?: return@LaunchedEffect
    val merged = withContext(Dispatchers.Default) { squares(Hotspots.merge(content.squares, squareTimes)) }
    loadedStyle.getSourceAs<GeoJsonSource>(SQUARE_SOURCE)?.setGeoJson(merged)
  }

  LaunchedEffect(style, content.legs) {
    val loadedStyle = style ?: return@LaunchedEffect
    val lines = withContext(Dispatchers.Default) { Tracks.toGeoJson(content.legs) }
    loadedStyle.getSourceAs<GeoJsonSource>(TRACK_SOURCE)?.setGeoJson(lines)
  }

  LaunchedEffect(style, showPosition) {
    val loadedStyle = style ?: return@LaunchedEffect
    if (!showPosition) return@LaunchedEffect
    map?.locationComponent?.run {
      activateLocationComponent(
          LocationComponentActivationOptions.builder(context, loadedStyle)
              .locationComponentOptions(
                  // The dot jumps. Gliding would draw the map all the time, which costs battery.
                  LocationComponentOptions.builder(context)
                      .trackingAnimationDurationMultiplier(0f)
                      .backgroundDrawable(R.drawable.position_ring)
                      .backgroundDrawableStale(R.drawable.position_ring)
                      // Otherwise the dot hides the letter of a friend who is in the same place.
                      .layerBelow("friends")
                      .build(),
              )
              .build(),
      )
      isLocationComponentEnabled = true
      renderMode = RenderMode.NORMAL
    }
  }

  LaunchedEffect(style, map, showPosition, toHere, content.drifts, zoomStep.takeIf { content.drifts.isNotEmpty() }) {
    val source = style?.getSourceAs<GeoJsonSource>(HERE_SOURCE) ?: return@LaunchedEffect
    val component = map?.locationComponent ?: return@LaunchedEffect
    var drawn: List<Leg>? = null
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      while (true) {
        // The position of the dot, so that the line ends in it.
        val location = if (showPosition && component.isLocationComponentActivated) component.lastKnownLocation else null
        val leg = location?.let { toHere?.invoke(it) }
        // Inside a stay it would only show how the position of a phone at rest jumps about.
        val isStill =
            leg?.points?.last()?.let {
              Drifts.cover(content.drifts, it.latitude, it.longitude, metersPerDp(latitude = 0.0, zoomStep))
            } ?: false
        val lines = listOfNotNull(leg.takeUnless { isStill })
        if (lines != drawn) source.setGeoJson(Tracks.toGeoJson(lines))
        drawn = lines
        if (!showPosition || toHere == null) break
        delay(HERE_MILLIS)
      }
    }
  }

  LaunchedEffect(map, focus) {
    val loadedMap = map ?: return@LaunchedEffect
    if (focus == null) return@LaunchedEffect
    val zoom = log2(EQUATOR_METERS * cos(Math.toRadians(focus.latitude)) / 512 / (focus.radiusMeters / FOCUS_DP))
    loadedMap.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(focus.latitude, focus.longitude), zoom))
  }
  // After the effect above, so that it does not tell about the place where every map starts.
  DisposableEffect(map) {
    val loadedMap = map
    fun tell() {
      val target = loadedMap?.cameraPosition?.target ?: return
      zoomStep = (loadedMap.cameraPosition.zoom * 4).roundToInt() / 4.0
      currentOnView?.invoke(MapCenter(target.latitude, target.longitude, loadedMap.cameraPosition.zoom))
    }
    val listener = MapLibreMap.OnCameraMoveListener { tell() }
    loadedMap?.addOnCameraMoveListener(listener)
    onDispose { loadedMap?.removeOnCameraMoveListener(listener) }
  }

  DisposableEffect(map) {
    val loadedMap = map
    var last: String? = null
    val listener =
        MapLibreMap.OnMapClickListener { point ->
          val at = loadedMap!!.projection.toScreenLocation(point)
          fun hits(reachDp: Int, vararg layers: String): List<Feature> {
            val reach = with(density) { reachDp.dp.toPx() }
            return loadedMap.queryRenderedFeatures(RectF(at.x - reach, at.y - reach, at.x + reach, at.y + reach), *layers)
          }
          // Those who are together cover each other, so the next tap takes the next one.
          fun next(hits: List<Feature>): String? {
            val there = hits.mapNotNull { it.getStringProperty("id") }.distinct()
            return there.getOrNull((there.indexOf(last) + 1) % there.size.coerceAtLeast(1))?.also { last = it }
          }
          currentOnFriend?.let { tell ->
            next(hits(TAP_DP, "friends"))?.let {
              tell(it)
              return@OnMapClickListener true
            }
          }
          currentOnPlace?.let { tell ->
            // A reached place may hide below a group that is seen from afar, so the group goes first.
            val group = hits(PLACE_TAP_DP, "reached-groups", "place-groups").firstOrNull()
            val middle = group?.geometry() as? Point
            val source = loadedMap.style?.getSourceAs<GeoJsonSource>(PLACE_GROUP_SOURCE)
            if (middle != null && source != null) {
              // Just as close as it takes to tell them apart.
              val zoom = source.getClusterExpansionZoom(group).coerceAtLeast(1).toDouble()
              loadedMap.animateCamera(
                  CameraUpdateFactory.newLatLngZoom(LatLng(middle.latitude(), middle.longitude()), zoom),
              )
              return@OnMapClickListener true
            }
            next(hits(PLACE_TAP_DP, *PLACE_LAYERS))?.let {
              tell(it.toInt())
              return@OnMapClickListener true
            }
          }
          false
        }
    loadedMap?.addOnMapClickListener(listener)
    onDispose { loadedMap?.removeOnMapClickListener(listener) }
  }

  // Once, show it all. After that the map stays where the user put it.
  LaunchedEffect(map, ready, content, fitKey) {
    val loadedMap = map ?: return@LaunchedEffect
    val shown = content.fit
    if (!ready || fitted == fitKey || followRequest > 0 || shown.isEmpty()) return@LaunchedEffect
    fitted = fitKey
    if (loadedMap.locationComponent.isLocationComponentActivated) {
      loadedMap.locationComponent.cameraMode = CameraMode.NONE
    }
    val north = shown.maxOf { it.first }
    val south = shown.minOf { it.first }
    val east = shown.maxOf { it.second }
    val west = shown.minOf { it.second }
    if (north - south < 0.002 && east - west < 0.002) {
      loadedMap.moveCamera(
          CameraUpdateFactory.newCameraPosition(closeTo(LatLng(north, east), top, bottom)),
      )
    } else {
      loadedMap.moveCamera(
          CameraUpdateFactory.newLatLngBounds(
              LatLngBounds.from(north, east, south, west),
              side,
              top,
              side,
              bottom,
          ),
      )
    }
  }

  LaunchedEffect(style, showPosition, followRequest) {
    if (style == null || !showPosition || followRequest == 0) return@LaunchedEffect
    val loadedMap = map ?: return@LaunchedEffect
    val component = loadedMap.locationComponent
    if (!component.isLocationComponentActivated) return@LaunchedEffect
    // Right after permission is given the phone may still be looking for itself.
    var location = component.lastKnownLocation
    while (location == null) {
      delay(500)
      location = component.lastKnownLocation
    }
    component.cameraMode = CameraMode.NONE
    loadedMap.animateCamera(
        CameraUpdateFactory.newCameraPosition(closeTo(LatLng(location), top, bottom)),
        600,
        object : MapLibreMap.CancelableCallback {
          override fun onCancel() {}

          override fun onFinish() {
            component.cameraMode = CameraMode.TRACKING
          }
        },
    )
  }
}

private fun closeTo(target: LatLng, top: Int, bottom: Int) =
    CameraPosition.Builder()
        .target(target)
        .zoom(15.0)
        .padding(0.0, top.toDouble(), 0.0, bottom.toDouble())
        .build()

/** How much larger the squares must be to stay visible, in powers of two. */
private fun squareTimes(squares: List<Hotspot>, zoom: Double): Int {
  val any = squares.firstOrNull() ?: return 1
  val meters = LEAST_SQUARE_DP * metersPerDp(Grid.centerLatitude(any.cell), zoom)
  return 1 shl ceil(log2(meters / SQUARE_METERS)).toInt().coerceIn(0, 8)
}

private fun squares(squares: List<Hotspot>) =
    FeatureCollection.fromFeatures(
        squares.map {
          val south = it.grid.south(it.cell)
          val north = it.grid.north(it.cell)
          val west = it.grid.west(it.cell)
          val east = it.grid.east(it.cell)
          val ring = listOf(west to south, east to south, east to north, west to north, west to south)
          Feature.fromGeometry(
                  Polygon.fromLngLats(listOf(ring.map { (x, y) -> Point.fromLngLat(x, y) })),
              )
              .apply { addStringProperty("color", Kit.heat[it.level - 1].css()) }
        },
    )

/** The edge of a private zone is also dashed, for those who don't see the difference. */
fun zoneColor(isPrivate: Boolean) = if (isPrivate) Kit.lake else Kit.trail

private fun circles(zones: List<Zone>) =
    FeatureCollection.fromFeatures(
        zones.map { zone ->
          val north = zone.radiusMeters / 111_195.0
          val east = north / cos(Math.toRadians(zone.latitude))
          val ring =
              (0..64).map {
                val angle = 2 * PI * (it % 64) / 64
                Point.fromLngLat(zone.longitude + east * sin(angle), zone.latitude + north * cos(angle))
              }
          Feature.fromGeometry(Polygon.fromLngLats(listOf(ring))).apply {
            addStringProperty("color", zoneColor(zone.isPrivate).css())
            addBooleanProperty("private", zone.isPrivate)
          }
        },
    )

private fun drifts(drifts: List<Drift>) =
    FeatureCollection.fromFeatures(
        drifts.flatMap { drift ->
          val size = Drifts.SPOT_METERS / metersPerDp(drift.latitude, 0.0)
          drift.spots.map {
            Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)).apply {
              addNumberProperty("weight", it.weight / HEAT_FACTOR)
              addNumberProperty("size", size)
            }
          }
        },
    )

private const val PEAKS = "peaks-"
private const val MIXED = "places-"
private val PLACE_LAYERS = arrayOf("picked-place", "reached-places", "places")

private fun placePicture(kind: Kind, isReached: Boolean) = "${kind.id}-${if (isReached) 1 else 0}"

private fun drawPlace(context: Context, kind: Kind, isReached: Boolean): Bitmap {
  val density = context.resources.displayMetrics.density
  val size = (PLACE_DP * density).roundToInt()
  return context.getDrawable(kind.mapIcon(isReached))!!.toBitmap(size, size).also { it.density = (density * 160).toInt() }
}

private fun picked(places: PlacePins?): FeatureCollection {
  val place = places?.pickedPlace ?: return FeatureCollection.fromFeatures(emptyList())
  val isReached = places.isReached(places.picked!!)
  val feature =
      Feature.fromGeometry(Point.fromLngLat(place.longitude, place.latitude)).apply {
        addStringProperty("id", places.picked.toString())
        addStringProperty("label", place.name)
        addStringProperty("picture", placePicture(place.kind, isReached))
      }
  return FeatureCollection.fromFeatures(listOf(feature))
}

private const val PLACE_NAME_SP = 11f

/** On the top edge, because the time of a stay may be in the middle. */
private fun names(zones: List<Zone>) =
    FeatureCollection.fromFeatures(
        zones.map {
          Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude + it.radiusMeters / 111_195.0)).apply {
            addStringProperty("label", it.name)
          }
        },
    )

private fun markers(markers: List<Marker>) =
    FeatureCollection.fromFeatures(
        markers.map {
          Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)).apply {
            addStringProperty("color", it.kind.color.css())
            addStringProperty("label", it.label)
          }
        },
    )

private fun friends(friends: List<FriendPin>) =
    FeatureCollection.fromFeatures(
        friends.map {
          Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)).apply {
            addStringProperty("id", it.id)
            addStringProperty("picture", FriendPins.picture(it.name))
            addNumberProperty("opacity", if (it.isOld) OLD_OPACITY else 1)
          }
        },
    )

private fun Color.css() = String.format(Locale.ROOT, "#%06X", toArgb() and 0xFFFFFF)

private fun Style.addHistoryLayers() {
  addSource(GeoJsonSource(ZONE_SOURCE))
  addLayer(FillLayer("zones", ZONE_SOURCE).withProperties(fillColor(get("color")), fillOpacity(0.16f)))
  addLayer(
      LineLayer("zone-edges", ZONE_SOURCE)
          .withFilter(eq(get("private"), literal(false)))
          .withProperties(lineColor(get("color")), lineWidth(2f)),
  )
  addLayer(
      LineLayer("private-zone-edges", ZONE_SOURCE)
          .withFilter(eq(get("private"), literal(true)))
          .withProperties(lineColor(get("color")), lineWidth(2f), lineDasharray(arrayOf(2.5f, 2.5f))),
  )
  addSource(GeoJsonSource(SQUARE_SOURCE))
  val squares =
      FillLayer("squares", SQUARE_SOURCE)
          .withProperties(fillColor(get("color")), fillOpacity(0.65f), fillAntialias(false))
  // Below the names of the map, so that they can still be read.
  val names = layers.firstOrNull { it is SymbolLayer }
  if (names == null) addLayer(squares) else addLayerBelow(squares, names.id)
  addSource(GeoJsonSource(DRIFT_SOURCE))
  addLayerAbove(driftLayer(), squares.id)
  addRouteLayers("here", HERE_SOURCE, HERE_OPACITY)
  addRouteLayers("track", TRACK_SOURCE, opacity = 1f)
  addSource(GeoJsonSource(ZONE_NAME_SOURCE))
  addLayer(
      SymbolLayer("zone-names", ZONE_NAME_SOURCE)
          .withProperties(
              textField(get("label")),
              textFont(arrayOf("Noto Sans Regular")),
              textSize(12f),
              textColor(Kit.ink.toArgb()),
              textHaloColor(Kit.surfaceRaised.toArgb()),
              textHaloWidth(1.5f),
              textAnchor(Property.TEXT_ANCHOR_BOTTOM),
              textOffset(arrayOf(0f, -0.2f)),
          ),
  )
  addPlaceLayers()
  addSource(GeoJsonSource(MARKER_SOURCE))
  // A dark edge around the pale ring, which alone would be lost on the light map.
  addLayer(
      CircleLayer("marker-edges", MARKER_SOURCE)
          .withProperties(circleColor(Kit.ink.toArgb()), circleRadius(9.75f)),
  )
  addLayer(
      CircleLayer("markers", MARKER_SOURCE)
          .withProperties(
              circleColor(get("color")),
              circleRadius(6f),
              circleStrokeColor(Kit.surfaceRaised.toArgb()),
              circleStrokeWidth(2.5f),
          ),
  )
  addLayer(
      SymbolLayer("marker-labels", MARKER_SOURCE)
          .withProperties(
              textField(get("label")),
              // The style's server has this font.
              textFont(arrayOf("Noto Sans Regular")),
              textSize(12f),
              textColor(Kit.ink.toArgb()),
              textHaloColor(Kit.surfaceRaised.toArgb()),
              textHaloWidth(1.5f),
              textAnchor(Property.TEXT_ANCHOR_BOTTOM),
              textOffset(arrayOf(0f, -0.8f)),
              textOptional(true),
          ),
  )
  addSource(GeoJsonSource(FRIEND_SOURCE))
  // Always shown, also where names or other friends are in the way.
  addLayer(
      SymbolLayer("friends", FRIEND_SOURCE)
          .withProperties(
              iconImage(get("picture")),
              iconOpacity(get("opacity")),
              iconAllowOverlap(true),
              iconIgnorePlacement(true),
          ),
  )
}

private fun Style.addRouteLayers(id: String, source: String, opacity: Float) {
  addSource(GeoJsonSource(source))
  addLayer(
      LineLayer("$id-vehicle", source)
          .withFilter(eq(get("travel"), literal(Travel.Vehicle.id)))
          .withProperties(
              lineColor(Kit.voyage.toArgb()),
              lineOpacity(opacity),
              lineWidth(3f),
              lineDasharray(arrayOf(2f, 1.5f)),
              lineJoin(Property.LINE_JOIN_ROUND),
          ),
  )
  addLayer(
      LineLayer("$id-foot", source)
          .withFilter(eq(get("travel"), literal(Travel.Foot.id)))
          .withProperties(
              lineColor(Kit.trail.toArgb()),
              lineOpacity(opacity),
              lineWidth(3f),
              lineCap(Property.LINE_CAP_ROUND),
              lineJoin(Property.LINE_JOIN_ROUND),
          ),
  )
}

private fun driftLayer(): HeatmapLayer {
  // The size of a spot doubles with each zoom, from the zoom on where it is larger than the least.
  val sizes =
      (FAR_ZOOM..NEAREST_ZOOM).map {
        stop(it, max(literal(Drifts.LEAST_SPOT_DP), product(get("size"), literal(2.0.pow(it)))))
      }
  val green = Kit.trail
  fun heat(value: Double, alpha: Float) =
      stop(value, rgba(green.red * 255, green.green * 255, green.blue * 255, alpha))
  return HeatmapLayer("drifts", DRIFT_SOURCE)
      .withProperties(
          heatmapWeight(get("weight")),
          heatmapIntensity(1f),
          heatmapRadius(interpolate(exponential(2), zoom(), *sizes.toTypedArray())),
          // The scale ends at 1, so stays that lie over each other do not become a dark blot.
          heatmapColor(
              interpolate(
                  linear(),
                  heatmapDensity(),
                  heat(0.0, 0f),
                  heat(Drifts.LEAST_HEAT, 0.12f),
                  heat(0.12, 0.24f),
                  heat(0.5, 0.45f),
                  heat(1.0, 0.7f),
              ),
          ),
          heatmapOpacity(1f),
      )
}

private fun Style.addPlaceLayers() {
  val isReached = gt(get("reached"), literal(0))
  addSource(
      GeoJsonSource(
          PLACE_GROUP_SOURCE,
          GeoJsonOptions()
              .withCluster(true)
              .withClusterRadius(PLACE_GROUP_DP)
              .withClusterMaxZoom(PLACE_ZOOM - 1)
              .withClusterProperty("reached", sum(accumulated(), get("reached")), get("reached"))
              .withClusterProperty("peaks", sum(accumulated(), get("peaks")), get("peaks")),
      ),
  )
  fun groups(id: String) =
      SymbolLayer(id, PLACE_GROUP_SOURCE)
          .withProperties(
              iconImage(
                  concat(
                      switchCase(eq(get("peaks"), get("point_count")), literal(PEAKS), literal(MIXED)),
                      Expression.toString(get("reached")),
                      literal("/"),
                      Expression.toString(get("point_count")),
                  ),
              ),
              iconAllowOverlap(true),
          )
  fun singles(id: String, opacity: Float) =
      SymbolLayer(id, PLACE_GROUP_SOURCE)
          .withProperties(
              iconImage(concat(get("kind"), literal("-"), Expression.toString(get("reached")))),
              iconSize(
                  interpolate(
                      linear(),
                      zoom(),
                      stop(PLACE_ZOOM - 1, FAR_PLACE_SIZE),
                      stop(PLACE_ZOOM, PLACE_SIZE),
                      stop(PLACE_NAME_ZOOM, NEAR_PLACE_SIZE),
                  ),
              ),
              iconOpacity(opacity),
              iconAllowOverlap(true),
          )
  // The reached ones last, so that they lie on top.
  addLayer(
      groups("place-groups")
          .withFilter(all(has("point_count"), not(isReached)))
          .withProperties(iconOpacity(0.7f))
          .apply { minZoom = UNREACHED_ZOOM },
  )
  addLayer(
      singles("places", opacity = 0.6f)
          .withFilter(all(not(has("point_count")), not(isReached)))
          .apply { minZoom = UNREACHED_ZOOM },
  )
  addLayer(groups("reached-groups").withFilter(all(has("point_count"), isReached)))
  addLayer(
      singles("reached-places", opacity = 0.85f)
          .withFilter(all(not(has("point_count")), isReached)),
  )
  addLayer(
      SymbolLayer("place-names", PLACE_GROUP_SOURCE)
          .withProperties(*placeName(NEAR_PLACE_SIZE))
          .withFilter(not(has("point_count")))
          .apply { minZoom = PLACE_NAME_ZOOM },
  )
  addSource(GeoJsonSource(PLACE_SOURCE))
  addLayer(
      SymbolLayer("picked-place", PLACE_SOURCE)
          .withProperties(iconImage(get("picture")), iconSize(PICKED_PLACE_SIZE), iconAllowOverlap(true)),
  )
  addLayer(
      SymbolLayer("picked-place-name", PLACE_SOURCE)
          .withProperties(*placeName(PICKED_PLACE_SIZE))
          .apply { minZoom = PLACE_NAME_ZOOM },
  )
}

/** To the right of an icon of this size. */
private fun placeName(iconSize: Float) =
    arrayOf(
        textField(get("label")),
        textFont(arrayOf("Noto Sans Bold")),
        textSize(PLACE_NAME_SP),
        textColor(Kit.ink.toArgb()),
        textHaloColor(Kit.surfaceRaised.toArgb()),
        textHaloWidth(1.5f),
        textAnchor(Property.TEXT_ANCHOR_LEFT),
        // The name begins 4 dp from the icon. The map counts in the size of the letters.
        textOffset(arrayOf((PLACE_DP / 2f * iconSize + 4) / PLACE_NAME_SP, 0f)),
    )
