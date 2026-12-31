package com.shlok.ezer.settings.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shlok.ezer.core.engine.model.TaskLimit
import com.shlok.ezer.i18n.TokenFormat
import com.shlok.ezer.record.RunRecordStore
import com.shlok.ezer.settings.TaskLimitPrefs
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.EzerSheet
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The limit for one task, on top of the page that shows what was used. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun TaskLimitCard() {
    val context = LocalContext.current
    val prefs = remember(context) { TaskLimitPrefs.get(context) }
    val limit by remember(prefs) { prefs.changes() }.collectAsStateWithLifecycle(prefs.limit())
    val usual by produceState<TaskLimit.Usual?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { TaskLimit.usual(RunRecordStore.of(context).metrics.all()) }.getOrNull() }
    }
    var open by rememberSaveable { mutableStateOf(false) }
    TaskLimitRow(limit) { open = true }
    if (open) EzerSheet(onDismissRequest = { open = false }) {
        TaskLimitChoices(limit, usual) { prefs.set(it); open = false }
    }
}

@Composable
internal fun TaskLimitRow(limit: Long?, onOpen: () -> Unit) {
    GroupCard {
        ListRow(EzerIcons.Chart, S.settings.taskLimit, first = true, onClick = onOpen, modifier = Modifier.testTag("task-limit")) {
            RowValue(limitText(limit))
            RowChevron()
        }
    }
    FooterNote(S.settings.taskLimitNote)
}

@Composable
internal fun TaskLimitChoices(limit: Long?, usual: TaskLimit.Usual?, onPick: (Long?) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp)) {
        Text(
            S.settings.taskLimit, Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 6.dp).semantics { heading() },
            style = EzerType.Heading, color = EzerTheme.colors.ink,
        )
        Text(
            usual?.let { S.settings.taskLimitUsual(tasks = it.tasks, middle = TokenFormat.tokens(it.middle), most = TokenFormat.tokens(it.most)) } ?: S.settings.taskLimitNoTasks,
            Modifier.padding(horizontal = EzerTheme.rowInset).padding(bottom = 8.dp).testTag("task-limit-usual"), style = EzerType.Caption, color = EzerTheme.colors.ink2,
        )
        // A number from another version of the app stays in the list, so the choice is always visible.
        (listOf<Long?>(null) + (TaskLimit.CHOICES + listOfNotNull(limit)).distinct().sorted()).forEachIndexed { i, choice ->
            RadioRow(limitText(choice), selected = choice == limit, first = i == 0, onClick = { onPick(choice) }, modifier = Modifier.testTag("task-limit-${choice ?: "none"}"))
        }
    }
}

private fun limitText(limit: Long?): String = limit?.let { S.settings.taskLimitTokens(tokens = TokenFormat.tokens(it)) } ?: S.settings.taskLimitNone
