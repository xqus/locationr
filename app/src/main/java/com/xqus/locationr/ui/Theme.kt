@file:OptIn(ExperimentalTextApi::class)

package com.xqus.locationr.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.xqus.locationr.R

/** The Daylight theme of the Locationr design kit. */
object Kit {
  val surface = Color(0xFFF3EEE2)
  val surfaceRaised = Color(0xFFFBF8F0)
  val surfaceSunken = Color(0xFFE8E1D0)
  val ink = Color(0xFF18261F)
  val inkMuted = Color(0xFF4F5C53)
  val line = Color(0xFFD8CFBB)
  val lineStrong = Color(0xFF857F6B)
  val trail = Color(0xFF1E5A41)
  val trailSoft = Color(0xFFD7E6D6)
  val onTrail = Color.White
  val voyage = Color(0xFFBD4A24)
  val voyageSoft = Color(0xFFF6DDCF)
  val voyageInk = Color(0xFF9A3A18)
  val summit = Color(0xFFE3A21A)
  val summitSoft = Color(0xFFF8E7BD)
  val summitInk = Color(0xFF734D00)
  val onSummit = Color(0xFF2A1E00)
  /** How much of a place is covered, from never visited to a lot. */
  /** The time spent in a place, from little to much. Warm, because the map itself is green and grey. */
  val heat = listOf(Color(0xFFF0B429), Color(0xFFE07B1A), Color(0xFFBD4A24), Color(0xFF7A1F0E))
  val cover =
      listOf(Color(0xFFE1D9C6), Color(0xFFBFD6BB), Color(0xFF86B892), Color(0xFF45906A), Color(0xFF1E5A41))
  val lake = Color(0xFF2C6E8A)
  val lakeSoft = Color(0xFFCFE1E4)
  /** The sky of the hero graphic. */
  val sky = Color(0xFFCFE1E4)
  val danger = Color(0xFFB42318)
  val dangerSoft = Color(0xFFF9DAD5)
  val contour = Color(0xFFC9BFA6)

  private fun variable(id: Int, weight: Int) =
      Font(id, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

  private val display =
      FontFamily(variable(R.font.bricolage, 600), variable(R.font.bricolage, 700), variable(R.font.bricolage, 800))
  private val sans =
      FontFamily(variable(R.font.figtree, 400), variable(R.font.figtree, 500), variable(R.font.figtree, 600))
  private val mono = FontFamily(Font(R.font.dm_mono))

  val displayXl = TextStyle(ink, 52.sp, FontWeight(800), fontFamily = display, letterSpacing = (-0.02).em)
  val displayLg = TextStyle(ink, 44.sp, FontWeight(700), fontFamily = display, lineHeight = 44.sp, letterSpacing = (-0.02).em)
  val title = TextStyle(ink, 22.sp, FontWeight(600), fontFamily = display, lineHeight = 28.sp, letterSpacing = (-0.01).em)
  val headline = TextStyle(ink, 30.sp, FontWeight(700), fontFamily = display, lineHeight = 34.sp, letterSpacing = (-0.02).em)
  val overline = TextStyle(inkMuted, 12.sp, FontWeight(600), fontFamily = sans, lineHeight = 16.sp, letterSpacing = 0.06.em)
  val bodyLg = TextStyle(ink, 17.sp, FontWeight(400), fontFamily = sans, lineHeight = 26.sp)
  val body = TextStyle(ink, 15.sp, FontWeight(400), fontFamily = sans, lineHeight = 22.sp)
  val label = TextStyle(ink, 14.sp, FontWeight(600), fontFamily = sans, lineHeight = 20.sp)
  val rowTitle = TextStyle(ink, 17.sp, FontWeight(600), fontFamily = sans, lineHeight = 24.sp)
  val caption = TextStyle(inkMuted, 12.sp, FontWeight(500), fontFamily = sans, lineHeight = 16.sp)
  val data = TextStyle(ink, 13.sp, FontWeight(400), fontFamily = mono, lineHeight = 18.sp)
}

@Composable
fun LocationrTheme(content: @Composable () -> Unit) {
  MaterialTheme(
      colorScheme =
          lightColorScheme(
              primary = Kit.trail,
              onPrimary = Kit.onTrail,
              background = Kit.surface,
              onBackground = Kit.ink,
              surface = Kit.surfaceRaised,
              onSurface = Kit.ink,
              surfaceContainerHigh = Kit.surfaceRaised,
              onSurfaceVariant = Kit.inkMuted,
              outline = Kit.lineStrong,
              error = Kit.danger,
          ),
      content = content,
  )
}
