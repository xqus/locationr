package com.xqus.locationr.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    Button(
        onClick,
        modifier.heightIn(min = 52.dp),
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(Kit.trail, Kit.onTrail),
    ) {
      Text(text, style = Kit.label, color = if (enabled) Kit.onTrail else Kit.inkMuted)
    }

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    OutlinedButton(
        onClick,
        modifier.heightIn(min = 52.dp),
        enabled = enabled,
        shape = CircleShape,
        border = BorderStroke(1.dp, Kit.lineStrong),
    ) {
      Text(text, style = Kit.label)
    }

/** For what can't be undone. */
@Composable
fun DangerButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) =
    Button(
        onClick,
        modifier.heightIn(min = 52.dp),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(Kit.danger, Color.White),
    ) {
      Text(text, style = Kit.label, color = Color.White)
    }

@Composable
fun RoundButton(@DrawableRes icon: Int, description: String, dot: Color? = null, onClick: () -> Unit) =
    Box {
      Surface(
          onClick,
          Modifier.size(48.dp),
          shape = CircleShape,
          color = Kit.surfaceRaised,
          border = BorderStroke(1.dp, Kit.line),
          shadowElevation = 4.dp,
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(painterResource(icon), description, Modifier.size(24.dp), Kit.ink)
        }
      }
      // Above the button and its shadow.
      if (dot != null) Dot(dot, Modifier.align(Alignment.TopEnd).zIndex(1f))
    }

/** Only the picture. The row around it can be toggled. */
@Composable
fun LakeSwitch(isOn: Boolean) =
    Switch(
        isOn,
        onCheckedChange = null,
        colors =
            SwitchDefaults.colors(
                checkedThumbColor = Kit.surfaceRaised,
                checkedTrackColor = Kit.lake,
                uncheckedThumbColor = Kit.lineStrong,
                uncheckedTrackColor = Kit.surfaceSunken,
                uncheckedBorderColor = Kit.lineStrong,
            ),
    )

@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) =
    Row(
        Modifier.fillMaxWidth()
            .clip(CircleShape)
            .background(Kit.surfaceSunken)
            .padding(4.dp)
            .selectableGroup(),
        Arrangement.spacedBy(4.dp),
    ) {
      for ((value, text) in options) {
        val isSelected = value == selected
        Box(
            Modifier.weight(1f)
                .clip(CircleShape)
                .then(
                    if (isSelected)
                        Modifier.background(Kit.surfaceRaised).border(1.dp, Kit.lineStrong, CircleShape)
                    else Modifier,
                )
                .selectable(isSelected, role = Role.RadioButton) { onSelect(value) }
                .heightIn(min = 48.dp),
            Alignment.Center,
        ) {
          Text(
              text,
              style = Kit.label,
              color = if (isSelected) Kit.ink else Kit.inkMuted,
              textAlign = TextAlign.Center,
          )
        }
      }
    }

@Composable
fun PrivacyBadge(text: String, @DrawableRes icon: Int, modifier: Modifier = Modifier) =
    Row(
        modifier.clip(RoundedCornerShape(8.dp)).background(Kit.lakeSoft).padding(8.dp, 4.dp),
        Arrangement.spacedBy(4.dp),
        Alignment.CenterVertically,
    ) {
      Icon(painterResource(icon), null, Modifier.size(16.dp), Kit.ink)
      Text(text, style = Kit.caption, color = Kit.ink)
    }

/** The two worlds of the kit, nature and travel, and what was reached. */
enum class Tone(val main: Color, val soft: Color, val ink: Color) {
  Trail(Kit.trail, Kit.trailSoft, Kit.trail),
  Voyage(Kit.voyage, Kit.voyageSoft, Kit.voyageInk),
  Summit(Kit.summit, Kit.summitSoft, Kit.summitInk),
  Lake(Kit.lake, Kit.lakeSoft, Kit.ink),
  Neutral(Kit.ink, Kit.surfaceSunken, Kit.inkMuted),
}

/** A scrolling page that leaves room for the bottom navigation. */
@Composable
fun Page(content: @Composable ColumnScope.() -> Unit) =
    Column(
        Modifier.fillMaxSize()
            .background(Kit.surface)
            // Outside the scroll, so that the page does not run under the clock.
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            .padding(16.dp, 16.dp, 16.dp, NAV_SPACE),
        Arrangement.spacedBy(16.dp),
        content = content,
    )

/** The height of the floating navigation and the gap below it, plus some air. */
val NAV_SPACE = 104.dp

@Composable
fun Headline(text: String, overline: String? = null) =
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      if (overline != null) Text(overline.uppercase(), style = Kit.overline)
      Text(text, Modifier.semantics { heading() }, style = Kit.headline)
    }

@Composable
fun Badge(text: String, tone: Tone, @DrawableRes icon: Int? = null) =
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).background(tone.soft).padding(8.dp, 4.dp),
        Arrangement.spacedBy(4.dp),
        Alignment.CenterVertically,
    ) {
      if (icon != null) Icon(painterResource(icon), null, Modifier.size(16.dp), tone.ink)
      Text(text, style = Kit.caption, color = tone.ink)
    }

@Composable
fun KitCard(modifier: Modifier = Modifier, line: Color = Kit.line, content: @Composable ColumnScope.() -> Unit) =
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = Kit.surfaceRaised,
        border = BorderStroke(1.dp, line),
    ) {
      Column(content = content)
    }

@Composable
fun StatTile(
    label: String,
    value: String,
    @DrawableRes icon: Int,
    tone: Tone,
    modifier: Modifier = Modifier,
    detail: String? = null,
) =
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Kit.surfaceRaised)
            .border(1.dp, Kit.line, RoundedCornerShape(12.dp))
            .padding(16.dp)
            .semantics(mergeDescendants = true) {},
        Arrangement.spacedBy(4.dp),
    ) {
      Row(Modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(tone.soft), Alignment.Center) {
          Icon(painterResource(icon), null, Modifier.size(18.dp), tone.ink)
        }
        Text(label.uppercase(), style = Kit.overline)
      }
      Text(value, style = Kit.headline, maxLines = 1)
      if (detail != null) Text(detail, style = Kit.caption)
    }

/** One line in a [KitCard]. The value on the right must be short. */
@Composable
fun PlaceRow(
    title: String,
    @DrawableRes icon: Int,
    tone: Tone,
    meta: String? = null,
    value: String? = null,
    isReached: Boolean = true,
    onClick: (() -> Unit)? = null,
) =
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 64.dp)
            .padding(16.dp, 8.dp)
            .semantics(mergeDescendants = true) {},
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
      Box(
          Modifier.size(40.dp)
              .clip(CircleShape)
              .then(
                  if (isReached) Modifier.background(tone.soft)
                  else Modifier.border(1.5.dp, Kit.lineStrong, CircleShape),
              ),
          Alignment.Center,
      ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), if (isReached) tone.ink else Kit.inkMuted)
      }
      Column(Modifier.weight(1f)) {
        Text(title, style = Kit.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (meta != null) Text(meta, style = Kit.caption)
      }
      if (value != null) Text(value, style = Kit.data)
    }

@Composable
fun RowDivider() = HorizontalDivider(color = Kit.line)

@Composable
fun CoverageBar(label: String, percent: Double, detail: String, tone: Tone, modifier: Modifier = Modifier) =
    Column(modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(8.dp)) {
      Row {
        Text(label, Modifier.weight(1f), style = Kit.label)
        Text(Format.percent(percent), style = Kit.data)
      }
      Box(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(Kit.surfaceSunken)) {
        if (percent > 0) {
          Box(
              Modifier.fillMaxWidth((percent / 100).toFloat().coerceIn(0.015f, 1f))
                  .fillMaxHeight()
                  .clip(CircleShape)
                  .background(tone.main),
          )
        }
      }
      Text(detail, style = Kit.caption)
    }

@Composable
fun CoverageRing(percent: Double, label: String, tone: Tone) =
    Column(Modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
      Box(Modifier.size(168.dp), Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(8.dp)) {
          val stroke = Stroke(16.dp.toPx(), cap = StrokeCap.Round)
          drawArc(Kit.surfaceSunken, 0f, 360f, false, style = stroke)
          if (percent > 0) {
            drawArc(tone.main, -90f, (percent * 3.6).toFloat().coerceIn(3f, 360f), false, style = stroke)
          }
        }
        Text(Format.percent(percent), style = Kit.headline)
      }
      Text(label, style = Kit.label)
    }

@Composable
fun CoverageScale(from: String, to: String, colors: List<Color> = Kit.cover) =
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(from, Modifier.padding(end = 3.dp), style = Kit.caption)
      for (color in colors) Box(Modifier.size(14.dp, 10.dp).clip(RoundedCornerShape(2.dp)).background(color))
      Text(to, Modifier.padding(start = 3.dp), style = Kit.caption)
    }

/** Shown where a list would be, while there is nothing in it. */
@Composable
fun EmptyNote(text: String) = KitCard { Text(text, Modifier.padding(16.dp), style = Kit.body) }
