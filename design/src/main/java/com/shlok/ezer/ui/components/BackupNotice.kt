package com.shlok.ezer.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

/** Says that a model failed and which backup is running now. [names] is the failed and the next model, or null to put it away. */
@Composable
fun BackupNotice(names: Pair<String, String>?, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    // The text stays while the notice folds away.
    var last by remember { mutableStateOf(names) }
    if (names != null) last = names
    AnimatedVisibility(
        names != null, modifier,
        enter = if (reduce) EnterTransition.None else expandVertically(EzerMotion.standard(false)) + fadeIn(),
        exit = if (reduce) ExitTransition.None else shrinkVertically(EzerMotion.standard(false)) + fadeOut(),
    ) {
        val (failed, next) = last ?: return@AnimatedVisibility
        Row(
            Modifier.fillMaxWidth().clip(EzerShapes.Card).background(c.fill).padding(start = 16.dp).testTag("backup-notice"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f).padding(vertical = 10.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Text(S.design.backupNoticeFailed(model = failed), style = EzerType.Caption, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(S.design.backupNoticeTrying(model = next), style = EzerType.BodyStrong, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(EzerShapes.Pill)
                    .clickable(role = Role.Button, enabled = names != null, onClick = onCancel).testTag("backup-cancel").padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) { Text(S.design.cancel, style = EzerType.Label, color = c.accent) }
        }
    }
}
