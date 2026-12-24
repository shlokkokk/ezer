package com.shlok.ezer.chat.ui

import androidx.compose.foundation.clickable
import com.shlok.ezer.ui.components.EzerSheet
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.settings.ModelChoice
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat

@Composable
fun MainModelChip(ui: MainModelUi, onClick: () -> Unit, onReset: () -> Unit, modifier: Modifier = Modifier) {
    if (!ui.available || (ui.override == null && !ui.fallback)) return
    val label = ui.label ?: return
    val c = EzerTheme.colors
    val tint = if (ui.fallback) c.warn else c.ink2
    Row(
        modifier.heightIn(min = 32.dp).clip(CircleShape).background(c.neutralSoft)
            .clickable(onClickLabel = S.chat.modelSwitch, onClick = onClick)
            .padding(start = 9.dp).testTag("main-model-chip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(EzerIcons.Cube, null, Modifier.size(13.dp), tint = tint)
        Text(label, Modifier.weight(1f, fill = false).widthIn(max = 120.dp), style = EzerType.Hint, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(
            Modifier.size(28.dp).clip(CircleShape).clickable(onClickLabel = S.chat.modelReset, onClick = onReset)
                .testTag("main-model-chip-reset"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(EzerIcons.Close, S.chat.modelReset, Modifier.size(12.dp), tint = c.ink3)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainModelSheet(
    ui: MainModelUi,
    onPick: (ModelChoice?) -> Unit,
    onMore: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = EzerTheme.colors
    EzerSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("main-model-sheet")) {
            Text(S.chat.modelSheetTitle, Modifier.padding(horizontal = EzerTheme.rowInset), style = EzerType.BodyStrong, color = c.ink)
            Text(S.chat.modelSheetNote, Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 4.dp), style = EzerType.Caption, color = c.ink3)
            if (ui.fallback) {
                Text(S.chat.modelUnavailable, Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 4.dp), style = EzerType.Caption, color = c.warn)
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
                item(key = "follow") {
                    RadioRow(
                        title = S.chat.modelChipFollow,
                        subtitle = ui.globalLabel?.let { S.chat.modelFollowNote(model = it) }
                            ?: S.chat.modelFollowNone,
                        selected = ui.override == null,
                        first = true,
                        onClick = { onPick(null); onDismiss() },
                    )
                }
                items(ui.options, key = { it.choice.toString() }) { option ->
                    RadioRow(
                        title = option.title,
                        subtitle = listOfNotNull(
                            option.subtitle,
                            if (option.group) S.chat.modelGroupMembers(count = option.memberCount) else null,
                        ).joinToString(" · ").ifEmpty { null },
                        selected = option.choice == ui.override,
                        onClick = { onPick(option.choice); onDismiss() },
                    )
                }
                item(key = "more") {
                    RadioRow(title = S.chat.modelMore, selected = false, onClick = { onMore(); onDismiss() })
                }
            }
        }
    }
}
