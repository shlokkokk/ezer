package com.shlok.ezer.chat.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shlok.ezer.core.engine.model.ModelSwitch
import com.shlok.ezer.ui.components.BackupNotice
import kotlinx.coroutines.flow.StateFlow

/** The newest job of this chat or of its tasks that runs on a backup model. An earlier one shows again when it ends. */
internal fun switchIn(all: Map<String, List<ModelSwitch>>, ui: ChatUi): ModelSwitch? =
    (listOf(ui.conversationId) + ui.deskTasks.map { it.taskId }).flatMap { all[it].orEmpty() }.lastOrNull()

/** Says which model failed and which one is trying now, and lets the user stop the job there. */
@Composable
internal fun ModelSwitchNotice(switches: StateFlow<Map<String, List<ModelSwitch>>>, ui: ChatUi) {
    val all by switches.collectAsStateWithLifecycle()
    val now = switchIn(all, ui)
    BackupNotice(now?.let { it.failed to it.next }, onCancel = { now?.stop() }, Modifier.padding(bottom = 6.dp))
}
