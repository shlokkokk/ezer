package com.shlok.ezer.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.chat.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.settings.reasoningLabel
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

@Composable
internal fun thinkingLevelText(ui: MainModelUi): String = when (val effort = ui.effort) {
    null -> stringResource(R.string.chat_model_chip_follow) + (ui.globalEffort?.let { " · " + reasoningLabel(it) } ?: "")
    else -> reasoningLabel(effort)
}

@Composable
internal fun ThinkingLevelDialog(ui: MainModelUi, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_thinking_title)) },
        text = {
            val c = EzerTheme.colors
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.fillMaxWidth().clip(EzerShapes.Button).background(c.fill)) {
                    val follow = stringResource(R.string.chat_model_chip_follow) +
                        (ui.globalEffort?.let { " · " + reasoningLabel(it) } ?: "")
                    (listOf<String?>(null) + ui.efforts).forEachIndexed { i, effort ->
                        RadioRow(effort?.let { reasoningLabel(it) } ?: follow, ui.effort == effort, {
                            onPick(effort)
                            onDismiss()
                        }, first = i == 0, modifier = Modifier.testTag("thinking-option-${effort ?: "default"}"))
                    }
                }
                if (ui.effort != null && ui.effort !in ui.efforts) {
                    Text(stringResource(DesignR.string.model_reasoning_unavailable), style = EzerType.Hint, color = c.warn)
                }
                Text(stringResource(R.string.chat_thinking_note), style = EzerType.Hint, color = c.ink3)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(DesignR.string.cancel)) } },
    )
}
