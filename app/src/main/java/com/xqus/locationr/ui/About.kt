package com.xqus.locationr.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.xqus.locationr.BuildConfig
import com.xqus.locationr.LocationrApp
import com.xqus.locationr.R
import com.xqus.locationr.export.BACKUP_DAYS
import java.io.File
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

  data object MapStyle : AboutPage

  data object Export : AboutPage

  data object MakeBackup : AboutPage

  data object MakeGpx : AboutPage

  data object Ready : AboutPage

  data object Restore : AboutPage

  data class Text(val title: String, val text: LicenseText) : AboutPage
}

@Composable
fun About(onClose: () -> Unit, onDelete: () -> Unit) {
  // The pages opened on top of the first one.
  val pages = remember { mutableStateListOf<AboutPage>() }
  val back: () -> Unit = { if (pages.isEmpty()) onClose() else pages.removeAt(pages.lastIndex) }
  Sheet(back) {
    when (val page = pages.lastOrNull()) {
      null -> Front(onOpen = pages::add, onClose, onDelete)
      AboutPage.Privacy ->
          SubPage(stringResource(R.string.privacy), back) {
            Text(stringResource(R.string.privacy_body), style = Kit.body)
            Column {
              HorizontalDivider(color = Kit.line)
              WebRow(
                  stringResource(R.string.privacy_policy),
                  "github.com/xqus/locationr",
                  "https://github.com/xqus/locationr/blob/main/PRIVACY.md",
              )
            }
          }
      AboutPage.License -> LicensePage(pages::add, back)
      AboutPage.Libraries -> LibrariesPage(pages::add, back)
      AboutPage.Data -> DataPage(pages::add, back)
      AboutPage.MapStyle -> MapStylePage(back)
      AboutPage.Export ->
          ExportPage(
              onBackup = { pages += AboutPage.MakeBackup },
              onGpx = { pages += AboutPage.MakeGpx },
              onRestore = { pages += AboutPage.Restore },
              back,
          )
      AboutPage.MakeBackup -> MakeBackupPage(onReady = { pages[pages.lastIndex] = AboutPage.Ready }, back)
      AboutPage.MakeGpx -> MakeGpxPage(onReady = { pages[pages.lastIndex] = AboutPage.Ready }, back)
      AboutPage.Ready -> ReadyPage(back)
      AboutPage.Restore -> RestorePage(back)
      is AboutPage.Text -> LicenseTextPage(page, back)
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
            StorageRow()
            val app = LocalContext.current.applicationContext as LocationrApp
            LinkRow(
                stringResource(R.string.export),
                stringResource(R.string.export_hint),
                mark = if (app.exports.needsBackup()) stringResource(R.string.no_backup, BACKUP_DAYS) else null,
            ) {
              onOpen(AboutPage.Export)
            }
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

/** What the history takes on the phone, apart from the app itself. */
@Composable
private fun StorageRow() {
  val context = LocalContext.current
  val sizes by
      produceState<Pair<Long, Long>?>(null) {
        value =
            withContext(Dispatchers.IO) {
              val app = context.applicationContext as LocationrApp
              app.vault.sizeOnDisk to File(context.applicationInfo.sourceDir).length()
            }
      }
  val (history, app) = sizes ?: return
  Row(
      Modifier.fillMaxWidth()
          .heightIn(min = 56.dp)
          .padding(vertical = 10.dp)
          .semantics(mergeDescendants = true) {},
      Arrangement.spacedBy(12.dp),
      Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      Text(stringResource(R.string.storage), style = Kit.label)
      Text(stringResource(R.string.storage_app, Formatter.formatShortFileSize(context, app)), style = Kit.caption)
    }
    Text(Formatter.formatShortFileSize(context, history), style = Kit.data)
  }
  HorizontalDivider(color = Kit.line)
}

@Composable
fun Hero(modifier: Modifier = Modifier) =
    Image(
        painterResource(R.drawable.about_hero),
        null,
        modifier.fillMaxWidth().aspectRatio(390f / 214f),
        contentScale = ContentScale.Crop,
    )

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
        WebRow(stringResource(R.string.source_code), "github.com/xqus/locationr", "https://github.com/xqus/locationr")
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
private fun DataPage(onOpen: (AboutPage) -> Unit, onBack: () -> Unit) =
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
            stringResource(R.string.data_overture),
            stringResource(R.string.data_overture_hint),
            "https://docs.overturemaps.org/attribution/",
        )
        WebRow(
            stringResource(R.string.data_natural_earth),
            stringResource(R.string.data_natural_earth_hint),
            "https://www.naturalearthdata.com",
        )
        WebRow("CC BY 4.0", "creativecommons.org", "https://creativecommons.org/licenses/by/4.0/")
        LinkRow(stringResource(R.string.map_style), stringResource(R.string.map_style_hint)) { onOpen(AboutPage.MapStyle) }
      }
    }

@Composable
private fun MapStylePage(onBack: () -> Unit) {
  val settings = (LocalContext.current.applicationContext as LocationrApp).settings
  AddressPage(
      stringResource(R.string.map_style),
      stringResource(R.string.map_style_note),
      settings.mapStyle,
      canBeEmpty = true,
      onSave = {
        settings.mapStyle = it
        onBack()
      },
      onBack,
  )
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
private fun TextRow(title: String, hint: String, text: LicenseText, onOpen: (AboutPage) -> Unit) =
    LinkRow(title, hint) { onOpen(AboutPage.Text(title, text)) }

@Composable
private fun WebRow(title: String, hint: String, url: String) {
  val context = LocalContext.current
  LinkRow(title, hint) { context.openWeb(url) }
}

internal fun Context.openWeb(url: String) {
  try {
    startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
  } catch (_: ActivityNotFoundException) {
    // A phone without a browser. The name of the source is on the screen already.
  }
}
