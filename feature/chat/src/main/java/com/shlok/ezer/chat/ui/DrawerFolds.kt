package com.shlok.ezer.chat.ui

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

internal const val PINNED_FOLD = "Pinned"

/** Which groups of the chat list are folded. Until someone chooses, only the newest day is open. */
@Stable
internal class DrawerFolds(saved: Set<String>, private val save: (Set<String>) -> Unit) {
    private var choices by mutableStateOf(saved)

    fun closed(group: String, first: Boolean): Boolean = when {
        "$group:closed" in choices -> true
        "$group:open" in choices -> false
        else -> !first
    }

    fun toggle(group: String, first: Boolean) {
        val next = if (closed(group, first)) "open" else "closed"
        choices = choices - "$group:open" - "$group:closed" + "$group:$next"
        save(choices)
    }
}

@Composable
internal fun rememberDrawerFolds(): DrawerFolds {
    val context = LocalContext.current
    return remember {
        val prefs = context.getSharedPreferences("drawer_folds", Context.MODE_PRIVATE)
        DrawerFolds(prefs.getStringSet("groups", null)?.toSet().orEmpty()) { prefs.edit().putStringSet("groups", it).apply() }
    }
}

/** The name of a group. A tap folds it, and a folded one says how many chats it holds. */
@Composable
internal fun FoldHeader(text: String, count: Int, folded: Boolean, onToggle: () -> Unit, enabled: Boolean, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    val open by animateFloatAsState(if (folded) 0f else 1f, EzerMotion.standard(EzerTheme.reduceMotion), label = "fold")
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val state = if (folded) S.chat.drawerDockClosed else S.chat.drawerDockOpen
    Row(
        modifier.drawerArrives().padding(horizontal = DrawerRowOuter).fillMaxWidth().padding(top = 8.dp).clip(NavShape)
            .then(if (enabled) Modifier.clickable(role = Role.Button, onClick = onToggle).semantics { stateDescription = state } else Modifier)
            .semantics { heading() }
            .heightIn(min = 48.dp).padding(horizontal = DrawerRowInner).testTag("drawer-group"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text, style = SectionText, color = c.ink3, maxLines = 1)
        if (enabled) Icon(
            EzerIcons.Chevron, null,
            Modifier.size(12.dp).graphicsLayer { rotationZ = if (rtl) 180f - 90f * open else 90f * open }, tint = c.ink3,
        )
        if (folded) Text("$count", style = EzerType.Hint, color = c.ink3)
    }
}
