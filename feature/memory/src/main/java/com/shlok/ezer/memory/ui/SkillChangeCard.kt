package com.shlok.ezer.memory.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.memory
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.Link
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RowActions
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

private const val FIRST_LINES = 12

/** What Ezer would change in a skill. All of it can be read before anything is replaced. */
@Composable
internal fun SkillChangeCard(change: SkillChange, onUse: () -> Unit, onKeep: () -> Unit) {
    var all by rememberSaveable(change.id) { mutableStateOf(false) }
    val c = EzerTheme.colors
    GroupCard(Modifier.testTag("skill-change")) {
        ListRow(EzerIcons.Refresh, change.display, subtitle = S.memory.skillChangeWhy, first = true)
        Column(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            (if (all) change.lines else change.lines.take(FIRST_LINES)).forEach { line ->
                val new = line.startsWith("+")
                Text(if (new) S.memory.skillChangeNew(line = line.drop(2)) else S.memory.skillChangeOld(line = line.drop(2)), style = EzerType.Caption, color = if (new) c.ok else c.bad)
            }
            if (!all && change.lines.size > FIRST_LINES) Link(S.memory.skillChangeAll(count = change.lines.size), { all = true })
        }
        RowActions {
            EzerButton(S.memory.skillChangeUse, onUse, Modifier.testTag("skill-change-use"), size = ButtonSize.Small)
            EzerButton(S.memory.skillChangeKeep, onKeep, Modifier.testTag("skill-change-keep"), kind = ButtonKind.Tonal, size = ButtonSize.Small)
        }
    }
}
