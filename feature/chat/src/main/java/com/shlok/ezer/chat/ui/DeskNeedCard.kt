package com.shlok.ezer.chat.ui

import com.shlok.ezer.ui.components.rememberAsk
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import com.shlok.ezer.chat.ChatReduce
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.frontdesk.ActionKind
import com.shlok.ezer.core.engine.frontdesk.DeskTaskView
import com.shlok.ezer.takeover.Takeover
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.flow.MutableStateFlow
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat

internal fun LazyListScope.deskNeedRows(
    tasks: List<DeskTaskView>, highlightKey: String?, reduceMotion: Boolean,
    answer: (taskId: String, words: String) -> Unit, cancel: (taskId: String) -> Unit, vm: ChatViewModel,
) {
    tasks.filter { it.need != null }.forEach { view ->
        val key = needCardKey(view.taskId)
        item(key) {
            JumpHighlight(highlightKey == key, reduceMotion) {
                DeskNeedCard(view, key, { answer(view.taskId, it) }, { cancel(view.taskId) }, vm)
            }
        }
    }
}

@Composable
internal fun DeskNeedCard(view: DeskTaskView, key: String, onAnswer: (String) -> Unit, onCancel: () -> Unit, vm: ChatViewModel) {
    val need = view.need ?: return
    if (need.action != null) {
        val idle = remember { MutableStateFlow<TaskState>(TaskState.Idle) }
        val none = remember { MutableStateFlow(Takeover.Stage.None) }
        val state by remember(view.taskId) { vm.runState(view.taskId) ?: idle }.collectAsState()
        val stage by remember(view.taskId) { vm.runStage(view.taskId) ?: none }.collectAsState()
        val status = ChatReduce.needStatus(state, vm.appLabel)
        if (status != null) {
            val heading = when (status) {
                is ExchangeStatus.NeedsConfirmation -> null
                is ExchangeStatus.NeedsTakeover -> S.chat.deskNeedTakeover(title = view.title)
                else -> S.chat.deskNeedHandle(title = view.title)
            }
            Box(Modifier.testTag(key)) { NeedStatusCard(status, stage, vm.deskNeedOps(view.taskId), view.title, heading) }
            return
        }
    }
    val ask = rememberAsk()
    val options = need.options.orEmpty()
    val asking = need.action == null
    val title = when {
        asking && options.isNotEmpty() -> S.chat.deskNeedChoose(question = view.title)
        asking -> S.chat.deskNeedAnswer(question = view.title)
        need.action == ActionKind.Takeover -> S.chat.deskNeedTakeover(title = view.title)
        else -> S.chat.deskNeedHandle(title = view.title)
    }
    val foot = when {
        asking && options.isNotEmpty() -> S.chat.deskNeedChooseFoot
        asking -> S.chat.deskNeedAnswerFoot
        need.action == ActionKind.Takeover -> S.chat.deskNeedTakeoverFoot
        else -> null
    }
    val body = need.prompt ?: view.line.orEmpty()
    // Inside the task's own card its name is already there: the question is the heading.
    val asked = LocalNeedInline.current && asking && body.isNotBlank()
    Box(Modifier.testTag(key)) {
        NeedCard(
            if (asked) body else title, if (asked) "" else body,
            footer = foot?.let { res ->
                {
                    Text(
                        res, Modifier.fillMaxWidth(), style = EzerType.Hint, color = EzerTheme.colors.ink3,
                        textAlign = TextAlign.Center,
                    )
                }
            },
            options = if (asking && options.isNotEmpty()) ({
                options.forEach { o -> EzerButton(o, { onAnswer(o) }, Modifier.fillMaxWidth(), kind = ButtonKind.Tonal, size = ButtonSize.Medium) }
            }) else null,
            buttons = if (asking) null else ({
                CardButton(S.chat.deskNeedStop, onClick = { ask(stopTaskQuestion(view.title), onCancel) })
            }),
        )
    }
}
