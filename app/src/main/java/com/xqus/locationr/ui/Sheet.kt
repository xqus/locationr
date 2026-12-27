package com.xqus.locationr.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.xqus.locationr.R
import com.xqus.locationr.live.Settings

/** A page that slides over the screen, with a strip of the screen left above it. */
@Composable
fun Sheet(onBack: () -> Unit, content: @Composable () -> Unit) =
    Dialog(onBack, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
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
        Box(Modifier.imePadding()) { content() }
      }
    }

@Composable
fun SubPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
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
fun SubPageTitle(title: String, onBack: () -> Unit) =
    Row(
        Modifier.fillMaxWidth().padding(16.dp, 16.dp, 20.dp, 12.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
      RoundButton(R.drawable.ic_back, stringResource(R.string.back), onClick = onBack)
      Text(title, Modifier.semantics { heading() }, style = Kit.title)
    }

@Composable
fun LinkRow(
    title: String,
    hint: String,
    dot: Color? = null,
    /** What needs attention, after the title. */
    mark: String? = null,
    onClick: () -> Unit,
) {
  Row(
      Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(vertical = 10.dp),
      Arrangement.spacedBy(12.dp),
      Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      // Below each other where large letters leave no room for both.
      FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(2.dp),
          itemVerticalAlignment = Alignment.CenterVertically,
      ) {
        Text(title, style = Kit.label)
        if (mark != null) Badge(mark, Tone.Summit)
      }
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (dot != null) Dot(dot)
        Text(hint, style = Kit.caption)
      }
    }
    Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(20.dp), Kit.inkMuted)
  }
  HorizontalDivider(color = Kit.line)
}

/** Lets the user type a web address. It must be https. */
@Composable
fun AddressPage(
    title: String,
    note: String,
    current: String,
    canBeEmpty: Boolean,
    onSave: (String) -> Unit,
    onBack: () -> Unit,
) =
    SubPage(title, onBack) {
      var text by remember { mutableStateOf(current) }
      var isRefused by remember { mutableStateOf(false) }
      Text(note, style = Kit.body)
      OutlinedTextField(
          text,
          {
            text = it
            isRefused = false
          },
          Modifier.fillMaxWidth(),
          label = { Text(stringResource(R.string.address), style = Kit.caption) },
          placeholder = { Text("https://", style = Kit.body) },
          supportingText = { if (isRefused) Text(stringResource(R.string.address_refused), style = Kit.caption, color = Kit.danger) },
          isError = isRefused,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
          singleLine = true,
      )
      PrimaryButton(
          stringResource(R.string.save),
          {
            val address = text.trim()
            if (Settings.isAddress(address) || (canBeEmpty && address.isEmpty())) onSave(address) else isRefused = true
          },
          Modifier.fillMaxWidth(),
      )
    }
