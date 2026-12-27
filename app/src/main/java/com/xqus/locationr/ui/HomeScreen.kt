package com.xqus.locationr.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.xqus.locationr.R
import com.xqus.locationr.geo.Poi
import com.xqus.locationr.vault.Vault
import java.time.LocalDate

private enum class Tab(@param:DrawableRes val icon: Int, @param:StringRes val label: Int) {
  Map(R.drawable.ic_map, R.string.tab_map),
  Timeline(R.drawable.ic_clock, R.string.tab_timeline),
  Places(R.drawable.ic_peak, R.string.tab_places),
  Scan(R.drawable.ic_scan, R.string.tab_scan),
  Share(R.drawable.ic_image, R.string.tab_share),
}

/** Everything behind the lock. */
@Composable
fun HomeScreen(
    vault: Vault,
    /** True to show the friends over the map. */
    wantsFriends: Boolean,
    onFriendsShown: () -> Unit,
    onLock: () -> Unit,
    onDeleteEverything: () -> Unit,
) {
  val history = rememberHistory(vault)
  val access = rememberLocationAccess()
  val friends = rememberFriends(vault)
  var tab by remember { mutableStateOf(Tab.Map) }
  var section by remember { mutableStateOf(Section.Explore) }
  /** What the section with the place lists shows. */
  var explore by remember { mutableStateOf<Explore>(Explore.Start) }
  /** Picked in a place list, until the user goes elsewhere. */
  var place by remember { mutableStateOf<Poi?>(null) }
  /** Picked on the map, until the user goes elsewhere. */
  var day by remember { mutableStateOf<LocalDate?>(null) }
  var showsZones by remember { mutableStateOf(false) }
  val wizard = remember { ShareWizard() }
  LaunchedEffect(wantsFriends) {
    if (wantsFriends) {
      place = null
      tab = Tab.Map
    }
  }
  BackHandler(tab != Tab.Map || place != null) {
    // From a place back to the list it was picked in.
    tab = if (place != null) Tab.Places else Tab.Map
    place = null
  }

  Box(Modifier.fillMaxSize().background(Kit.surface)) {
    when (tab) {
      Tab.Map ->
          MapScreen(
              history,
              access,
              friends,
              place,
              wantsFriends,
              onFriendsShown,
              onList = {
                place = null
                section = Section.Explore
                explore = Explore.One(it)
                tab = Tab.Places
              },
              onDay = {
                place = null
                day = it
                tab = Tab.Timeline
              },
              onLock,
              onDeleteEverything,
          )
      Tab.Timeline -> TimelineScreen(history, day)
      Tab.Places -> PlacesScreen(history, access, section, onSection = { section = it }, explore, onExplore = { explore = it }) {
            place = it
            tab = Tab.Map
          }
      Tab.Scan -> ScanScreen(history, vault, access) {
            day = null
            tab = Tab.Timeline
          }
      Tab.Share ->
          if (showsZones) ZonesScreen(history) { showsZones = false }
          else ShareScreen(history, wizard) { showsZones = true }
    }
    BottomNav(tab, Modifier.align(Alignment.BottomCenter)) {
      place = null
      day = null
      showsZones = false
      explore = Explore.Start
      tab = it
    }
  }
}

@Composable
private fun BottomNav(current: Tab, modifier: Modifier, onSelect: (Tab) -> Unit) =
    Surface(
        modifier.navigationBarsPadding().padding(16.dp).fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = Kit.surfaceRaised,
        border = BorderStroke(1.dp, Kit.line),
        shadowElevation = 6.dp,
    ) {
      Row(Modifier.height(72.dp).padding(horizontal = 8.dp).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        for (tab in Tab.entries) {
          val isSelected = tab == current
          Column(
              Modifier.weight(1f)
                  .clip(RoundedCornerShape(12.dp))
                  .selectable(isSelected, role = Role.Tab) { onSelect(tab) }
                  .padding(vertical = 6.dp),
              Arrangement.spacedBy(2.dp),
              Alignment.CenterHorizontally,
          ) {
            Box(
                Modifier.size(56.dp, 30.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) Kit.trailSoft else Kit.surfaceRaised),
                Alignment.Center,
            ) {
              Icon(painterResource(tab.icon), null, Modifier.size(24.dp), if (isSelected) Kit.trail else Kit.inkMuted)
            }
            Text(
                stringResource(tab.label),
                style = Kit.caption,
                color = if (isSelected) Kit.ink else Kit.inkMuted,
                maxLines = 1,
            )
          }
        }
      }
    }
