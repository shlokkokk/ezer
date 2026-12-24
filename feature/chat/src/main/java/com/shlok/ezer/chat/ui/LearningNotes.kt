package com.shlok.ezer.chat.ui

import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.feature.chat.R
import com.shlok.ezer.platform.R as PlatformR
import com.shlok.ezer.chat.Exchange
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.components.Link

internal fun LazyListScope.learningNotes(index: Int, ex: Exchange, vm: ChatViewModel) {
    val runId = ex.runId ?: return
    if (ex.memoryNotes.isEmpty() && ex.skillNotes.isEmpty()) return
    item("m$index") {
        Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 8.dp).testTag("learning-notes")) {
            ex.memoryNotes.forEach { n ->
                NoteLine(vm.noteText(n)) {
                    if (n.undoToken != null) Link(stringResource(DesignR.string.undo)) { vm.undoNote(runId, n) }
                }
            }
            ex.skillNotes.forEach { n ->
                NoteLine(n.text) {
                    if (n.draftId != null) Link(stringResource(R.string.take_a_look)) { vm.viewSkill(n) }
                    if (n.suspended != null) {
                        Link(stringResource(R.string.restore)) { vm.restoreSkill(runId, n) }
                        Link(stringResource(PlatformR.string.confirm_delete)) { vm.deleteSkill(runId, n) }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoteLine(text: String, buttons: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = EzerType.Hint, color = EzerTheme.colors.ink3)
        buttons()
    }
}

