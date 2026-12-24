package com.shlok.ezer.chat.ui

import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.Column
import com.shlok.ezer.ui.theme.EzerShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design

@Composable
internal fun DrawerBottomBar(
    entries: List<DrawerEntry>,
    onHeight: (Dp) -> Unit,
    searching: Boolean,
    canSearch: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    onCancel: () -> Unit,
    settingsDot: Boolean,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = EzerTheme.colors
    val density = LocalDensity.current
    var closed by remember { mutableIntStateOf(0) }
    Column(
        modifier.fillMaxWidth()
            .background(c.bg)
            .drawBehind { drawLine(c.hair, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
            .onSizeChanged {
                // The smallest height is the closed one: opening the dock must not push the chats.
                if (closed == 0 || it.height < closed) { closed = it.height; onHeight(with(density) { it.height.toDp() }) }
            },
    ) {
    if (!searching) DrawerDock(entries, Modifier.padding(top = 2.dp))
    Row(
        Modifier.fillMaxWidth()
            .padding(start = DrawerRowOuter, end = DrawerRowOuter, top = 8.dp, bottom = 8.dp)
            .testTag("drawer-bottom"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        if (canSearch) {
            val source = remember { MutableInteractionSource() }
            DrawerSearchField(
                query, onQueryChange,
                Modifier.weight(1f).clip(EzerShapes.Button).background(c.fill),
                onFocusChange = onFocusChange,
                interactionSource = source,
            )
        }
        if (searching) {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("drawer-search-cancel")) {
                Text(S.design.cancel, style = EzerType.Body, color = c.ink)
            }
        } else {
            SettingsButton(dot = settingsDot, onClick = onSettings)
        }
    }
    }
}
