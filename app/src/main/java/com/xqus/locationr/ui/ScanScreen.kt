package com.xqus.locationr.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xqus.locationr.R
import com.xqus.locationr.scan.QrReader
import com.xqus.locationr.vault.Post
import com.xqus.locationr.vault.Vault
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun ScanScreen(history: History, vault: Vault, access: LocationAccess, onSeeTimeline: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var hasCamera by remember { mutableStateOf(context.hasCameraPermission()) }
  var wasDenied by remember { mutableStateOf(false) }
  val ask =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasCamera = it
        wasDenied = !it
      }

  var code by remember { mutableStateOf<String?>(null) }
  var foundAt by remember { mutableStateOf(0L) }
  var isOther by remember { mutableStateOf(false) }
  var number by remember { mutableStateOf("") }
  var saved by remember { mutableStateOf<Post?>(null) }
  var isSaving by remember { mutableStateOf(false) }

  Page {
    Headline(stringResource(R.string.scan_title))
    val done = saved
    val found = code
    when {
      done != null -> {
        KitCard {
          PlaceRow(done.label, R.drawable.ic_post, Tone.Trail, Format.date(done.timeMillis) + ", " + Format.time(done.timeMillis))
          Box(Modifier.padding(16.dp, 0.dp, 16.dp, 16.dp)) {
            Badge(stringResource(R.string.post_found), Tone.Summit, R.drawable.ic_check)
          }
        }
        if (!done.hasPosition) Text(stringResource(R.string.post_without_position), style = Kit.body)
        PrimaryButton(stringResource(R.string.see_timeline), onSeeTimeline, Modifier.fillMaxWidth())
        QuietButton(
            stringResource(R.string.scan_another),
            {
              saved = null
              code = null
              number = ""
            },
            Modifier.fillMaxWidth(),
        )
      }
      found != null -> {
        KitCard {
          Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.stolpejakten_post).uppercase(), style = Kit.overline)
            Text(found, style = Kit.displayLg)
            history.posts.lastOrNull { it.code == found }?.let {
              Text(stringResource(R.string.found_before, Format.date(it.timeMillis)), style = Kit.body)
            }
            OutlinedTextField(
                number,
                { text -> number = text.filter(Char::isDigit).take(4) },
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.post_number), style = Kit.caption) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
            )
            Text(stringResource(R.string.scan_note), style = Kit.caption)
          }
        }
        PrimaryButton(
            stringResource(if (isSaving) R.string.saving else R.string.save_post),
            {
              isSaving = true
              scope.launch {
                val position = if (access.isGranted) context.currentPosition() else null
                val post =
                    Post(
                        found,
                        number.toIntOrNull(),
                        foundAt,
                        position?.latitude ?: Double.NaN,
                        position?.longitude ?: Double.NaN,
                    )
                withContext(Dispatchers.IO) { vault.addPost(post) }
                saved = post
                isSaving = false
              }
            },
            Modifier.fillMaxWidth(),
            enabled = !isSaving,
        )
        QuietButton(stringResource(R.string.cancel), { code = null }, Modifier.fillMaxWidth())
      }
      hasCamera -> {
        val shape = RoundedCornerShape(20.dp)
        CodeCamera(Modifier.fillMaxWidth().aspectRatio(1f).clip(shape).border(1.dp, Kit.line, shape)) { text ->
          val post = Post.codeIn(text)
          isOther = post == null
          if (post != null) {
            foundAt = System.currentTimeMillis()
            code = post
          }
        }
        Text(stringResource(if (isOther) R.string.not_a_post else R.string.scan_hint), style = Kit.body)
      }
      else -> {
        EmptyNote(stringResource(if (wasDenied) R.string.camera_denied else R.string.camera_intro))
        PrimaryButton(
            stringResource(if (wasDenied) R.string.open_settings else R.string.allow_camera),
            {
              if (wasDenied) access.openAppSettings() else ask.launch(Manifest.permission.CAMERA)
            },
            Modifier.fillMaxWidth(),
        )
      }
    }

    if (code == null && history.posts.isNotEmpty()) {
      Text(stringResource(R.string.your_posts), style = Kit.title)
      KitCard {
        history.posts.asReversed().forEachIndexed { i, post ->
          if (i > 0) RowDivider()
          PlaceRow(post.label, R.drawable.ic_post, Tone.Trail, Format.date(post.timeMillis), Format.time(post.timeMillis))
        }
      }
    }
  }
}

/** The camera, until a QR code is in view. */
@Composable
fun CodeCamera(modifier: Modifier, onCode: (String) -> Unit) {
  val context = LocalContext.current
  val owner = LocalLifecycleOwner.current
  // A texture, so that the page can clip and scroll it.
  val view = remember {
    PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
  }
  val worker = remember { Executors.newSingleThreadExecutor() }
  DisposableEffect(Unit) { onDispose { worker.shutdown() } }
  LaunchedEffect(owner) {
    val provider = ProcessCameraProvider.awaitInstance(context)
    val selector =
        if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA
        else CameraSelector.DEFAULT_FRONT_CAMERA
    val preview = Preview.Builder().build().apply { surfaceProvider = view.surfaceProvider }
    val reader = QrReader()
    // The standard 640 by 480 is too coarse for a post at arm's length.
    val resolution =
        ResolutionSelector.Builder()
            .setResolutionStrategy(
                ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
            )
            .build()
    val analysis = ImageAnalysis.Builder().setResolutionSelector(resolution).build()
    analysis.setAnalyzer(worker) { image ->
      image.use { frame -> reader.read(frame)?.let { text -> view.post { onCode(text) } } }
    }
    provider.unbindAll()
    provider.bindToLifecycle(owner, selector, preview, analysis)
    try {
      awaitCancellation()
    } finally {
      provider.unbindAll()
    }
  }
  Box(modifier, Alignment.Center) { AndroidView({ view }, Modifier.fillMaxSize()) }
}

private fun QrReader.read(image: ImageProxy): String? {
  val plane = image.planes[0]
  // The last row can be shorter than the others.
  val bytes = ByteArray(plane.rowStride * image.height)
  plane.buffer.get(bytes, 0, minOf(bytes.size, plane.buffer.remaining()))
  return read(bytes, plane.rowStride, image.width, image.height)
}

internal fun Context.hasCameraPermission() =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/** Where the phone is now. Waits a moment for a good position, and gives up rather than guess. */
@SuppressLint("MissingPermission")
internal suspend fun Context.currentPosition(): Location? {
  val manager = getSystemService(LocationManager::class.java)
  val provider =
      listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
          .firstOrNull { it in manager.allProviders && manager.isProviderEnabled(it) } ?: return null
  return withTimeoutOrNull(12_000) {
    suspendCancellableCoroutine { waiting ->
      val signal = CancellationSignal()
      waiting.invokeOnCancellation { signal.cancel() }
      LocationManagerCompat.getCurrentLocation(manager, provider, signal, mainExecutor) { waiting.resume(it) }
    }
  }
}
