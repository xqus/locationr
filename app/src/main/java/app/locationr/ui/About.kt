package app.locationr.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import app.locationr.BuildConfig
import app.locationr.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The license texts in assets/licenses. */
enum class LicenseText(val file: String) {
  Mit("locationr-mit.txt"),
  Epl("owntracks-epl-1.0.txt"),
  Apache("apache-2.0.txt"),
  MapLibre("maplibre.txt"),
  Other("other.txt"),
  Bricolage("bricolagegrotesque-OFL.txt"),
  Figtree("figtree-OFL.txt"),
  DmMono("dmmono-OFL.txt"),
}

private sealed interface AboutPage {
  data object Privacy : AboutPage

  data object License : AboutPage

  data object Libraries : AboutPage

  data object Data : AboutPage

  data class Text(val title: String, val text: LicenseText) : AboutPage
}

@Composable
fun About(onClose: () -> Unit, onDelete: () -> Unit) {
  // The pages opened on top of the first one.
  val pages = remember { mutableStateListOf<AboutPage>() }
  val back: () -> Unit = { if (pages.isEmpty()) onClose() else pages.removeAt(pages.lastIndex) }
  Dialog(back, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    val view = LocalView.current
    SideEffect {
      val window = (view.parent as DialogWindowProvider).window
      WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = true
    }
    Surface(
        Modifier.fillMaxSize().statusBarsPadding().padding(top = 8.dp),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = Kit.surfaceRaised,
    ) {
      when (val page = pages.lastOrNull()) {
        null -> Front(onOpen = pages::add, onClose, onDelete)
        AboutPage.Privacy ->
            SubPage(stringResource(R.string.privacy), back) {
              Text(stringResource(R.string.privacy_body), style = Kit.body)
            }
        AboutPage.License -> LicensePage(pages::add, back)
        AboutPage.Libraries -> LibrariesPage(pages::add, back)
        AboutPage.Data -> DataPage(back)
        is AboutPage.Text -> LicenseTextPage(page, back)
      }
    }
  }
}

@Composable
private fun Front(onOpen: (AboutPage) -> Unit, onClose: () -> Unit, onDelete: () -> Unit) =
    Column(Modifier.fillMaxSize()) {
      Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Hero()
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.app_name), Modifier.semantics { heading() }, style = Kit.headline)
            Text(stringResource(R.string.version, BuildConfig.VERSION_NAME), style = Kit.data, color = Kit.inkMuted)
          }
          Text(stringResource(R.string.about_tagline), style = Kit.body)
          PrivacyBadge(stringResource(R.string.about_badge), R.drawable.ic_lock)
          Column {
            HorizontalDivider(color = Kit.line)
            LinkRow(stringResource(R.string.privacy), stringResource(R.string.privacy_hint)) { onOpen(AboutPage.Privacy) }
            LinkRow(stringResource(R.string.license), stringResource(R.string.license_hint)) { onOpen(AboutPage.License) }
            LinkRow(stringResource(R.string.libraries), stringResource(R.string.libraries_hint)) { onOpen(AboutPage.Libraries) }
            LinkRow(stringResource(R.string.data), stringResource(R.string.data_hint)) { onOpen(AboutPage.Data) }
          }
          TextButton(onDelete, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(0.dp)) {
            Text(stringResource(R.string.delete_history), style = Kit.label, color = Kit.danger)
          }
        }
      }
      PrimaryButton(
          stringResource(R.string.close),
          onClose,
          Modifier.fillMaxWidth().navigationBarsPadding().padding(20.dp, 12.dp),
      )
    }

/** The place of the hero graphic, 390 by 214. Until there is one, it shows the app's own mark. */
@Composable
private fun Hero() =
    Box(Modifier.fillMaxWidth().aspectRatio(390f / 214f).background(Kit.trail), Alignment.Center) {
      Image(
          painterResource(R.drawable.ic_launcher_foreground),
          null,
          Modifier.size(200.dp),
          contentScale = ContentScale.Fit,
      )
    }

@Composable
private fun LicensePage(onOpen: (AboutPage) -> Unit, onBack: () -> Unit) =
    SubPage(stringResource(R.string.license), onBack) {
      Text(stringResource(R.string.license_body), style = Kit.body)
      Column {
        HorizontalDivider(color = Kit.line)
        TextRow(stringResource(R.string.license_of_app), stringResource(R.string.license_mit), LicenseText.Mit, onOpen)
        TextRow(
            stringResource(R.string.license_of_recorder),
            stringResource(R.string.license_epl),
            LicenseText.Epl,
            onOpen,
        )
        WebRow("OwnTracks", "github.com/owntracks/android", "https://github.com/owntracks/android")
      }
    }

@Composable
private fun LibrariesPage(onOpen: (AboutPage) -> Unit, onBack: () -> Unit) =
    SubPage(stringResource(R.string.libraries), onBack) {
      Column {
        HorizontalDivider(color = Kit.line)
        TextRow(
            stringResource(R.string.libraries_maplibre),
            stringResource(R.string.libraries_maplibre_hint),
            LicenseText.MapLibre,
            onOpen,
        )
        TextRow(
            stringResource(R.string.libraries_apache),
            stringResource(R.string.libraries_apache_hint),
            LicenseText.Apache,
            onOpen,
        )
        TextRow(
            stringResource(R.string.libraries_other),
            stringResource(R.string.libraries_other_hint),
            LicenseText.Other,
            onOpen,
        )
        WebRow(
            stringResource(R.string.libraries_suffixes),
            stringResource(R.string.libraries_suffixes_hint),
            "https://publicsuffix.org",
        )
        val font = stringResource(R.string.font_license)
        TextRow("Bricolage Grotesque", font, LicenseText.Bricolage, onOpen)
        TextRow("Figtree", font, LicenseText.Figtree, onOpen)
        TextRow("DM Mono", font, LicenseText.DmMono, onOpen)
      }
    }

@Composable
private fun DataPage(onBack: () -> Unit) =
    SubPage(stringResource(R.string.data), onBack) {
      Column {
        HorizontalDivider(color = Kit.line)
        WebRow(
            stringResource(R.string.data_osm),
            stringResource(R.string.data_osm_hint),
            "https://www.openstreetmap.org/copyright",
        )
        WebRow(
            stringResource(R.string.data_tiles),
            stringResource(R.string.data_tiles_hint),
            "https://openfreemap.org",
        )
        WebRow(
            stringResource(R.string.data_kartverket),
            stringResource(R.string.data_kartverket_hint),
            "https://www.kartverket.no",
        )
        WebRow(
            stringResource(R.string.data_geonames),
            stringResource(R.string.data_geonames_hint),
            "https://www.geonames.org",
        )
        WebRow(
            stringResource(R.string.data_natural_earth),
            stringResource(R.string.data_natural_earth_hint),
            "https://www.naturalearthdata.com",
        )
        WebRow("CC BY 4.0", "creativecommons.org", "https://creativecommons.org/licenses/by/4.0/")
      }
    }

@Composable
private fun LicenseTextPage(page: AboutPage.Text, onBack: () -> Unit) {
  val context = LocalContext.current
  val paragraphs by
      produceState(emptyList<String>(), page) {
        value = withContext(Dispatchers.IO) { context.licenseParagraphs(page.text) }
      }
  Column(Modifier.fillMaxSize()) {
    SubPageTitle(page.title, onBack)
    LazyColumn(Modifier.weight(1f).navigationBarsPadding().padding(horizontal = 20.dp)) {
      items(paragraphs) { Text(it, Modifier.padding(bottom = 12.dp), style = Kit.body) }
    }
  }
}

private fun Context.licenseParagraphs(text: LicenseText): List<String> =
    paragraphs(assets.open("licenses/${text.file}").bufferedReader().use { it.readText() })

/** Splits at blank lines and lets each paragraph flow to the width of the phone. */
internal fun paragraphs(text: String): List<String> =
    text
        .split(Regex("\\n\\s*\\n"))
        .map { it.lines().joinToString(" ") { line -> line.trim().trimStart('#').trim() }.trim() }
        .filter { it.any(Char::isLetterOrDigit) }

@Composable
private fun SubPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize()) {
      SubPageTitle(title, onBack)
      Column(
          Modifier.weight(1f)
              .verticalScroll(rememberScrollState())
              .navigationBarsPadding()
              .padding(20.dp, 4.dp, 20.dp, 20.dp),
          Arrangement.spacedBy(16.dp),
          content = content,
      )
    }

@Composable
private fun SubPageTitle(title: String, onBack: () -> Unit) =
    Row(
        Modifier.fillMaxWidth().padding(16.dp, 16.dp, 20.dp, 12.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
      RoundButton(R.drawable.ic_back, stringResource(R.string.back), onBack)
      Text(title, Modifier.semantics { heading() }, style = Kit.title)
    }

@Composable
private fun LinkRow(title: String, hint: String, onClick: () -> Unit) {
  Row(
      Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(vertical = 10.dp),
      Arrangement.spacedBy(12.dp),
      Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      Text(title, style = Kit.label)
      Text(hint, style = Kit.caption)
    }
    Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(20.dp), Kit.inkMuted)
  }
  HorizontalDivider(color = Kit.line)
}

@Composable
private fun TextRow(title: String, hint: String, text: LicenseText, onOpen: (AboutPage) -> Unit) =
    LinkRow(title, hint) { onOpen(AboutPage.Text(title, text)) }

@Composable
private fun WebRow(title: String, hint: String, url: String) {
  val context = LocalContext.current
  LinkRow(title, hint) {
    try {
      context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
      // A phone without a browser. The name of the source is on the screen already.
    }
  }
}
