package com.xqus.locationr.ui

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xqus.locationr.R

/** What is known about something on the map, over the bottom of it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MapSheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = Kit.surfaceRaised,
        dragHandle = null,
    ) {
      Column(
          Modifier.navigationBarsPadding().padding(16.dp, 20.dp, 16.dp, 16.dp),
          Arrangement.spacedBy(12.dp),
          content = content,
      )
    }

@Composable
internal fun CloseButton(onClose: () -> Unit) =
    IconButton(onClose, Modifier.size(48.dp)) {
      Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close), tint = Kit.ink)
    }

@Composable
internal fun Fact(
    label: String,
    value: String,
    modifier: Modifier,
    note: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
) =
    Column(
        modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(14.dp))
            .background(Kit.surfaceSunken)
            .padding(12.dp, 8.dp)
            .semantics(mergeDescendants = true) {},
    ) {
      Text(label, style = Kit.caption)
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        leading?.invoke()
        Text(value, style = Kit.data.copy(fontSize = 16.sp, lineHeight = 24.sp))
        trailing?.invoke()
      }
      if (note != null) Text(note, style = Kit.caption.copy(fontSize = 11.sp, lineHeight = 14.sp))
    }

/** The newest position that Android has. While the map is open it asks for new ones by itself. */
@SuppressLint("MissingPermission")
internal fun Context.lastPosition(now: Long): Location? {
  val manager = getSystemService(LocationManager::class.java)
  return manager.allProviders
      .mapNotNull { manager.getLastKnownLocation(it) }
      .maxByOrNull { it.time }
      ?.takeIf { now - it.time < OLD_MILLIS }
}
