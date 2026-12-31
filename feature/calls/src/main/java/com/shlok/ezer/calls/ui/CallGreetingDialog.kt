package com.shlok.ezer.calls.ui

import com.shlok.ezer.ui.components.fieldName
import com.shlok.ezer.voice.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.shlok.ezer.calls.*
import com.shlok.ezer.ui.components.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.calls
import com.shlok.ezer.ui.components.rememberLeave
import kotlinx.coroutines.launch

@Composable
internal fun greetingText(config: CallConfig): String =
    if (CallPolicy.migrateDefaultGreeting(config.greeting) == CallPolicy.DEFAULT_GREETING) S.calls.defaultGreeting
    else config.greeting

@Composable
internal fun CallGreetingDialog(config: CallConfig, onDismiss: () -> Unit, onSave: suspend (String) -> Boolean) {
    val localizedDefaultGreeting = S.calls.defaultGreeting
    val initial = greetingText(config)
    var greeting by rememberSaveable { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val leave = rememberLeave(!busy && greeting != initial, onLeave = onDismiss)
    val scope = rememberCoroutineScope()
    EzerDialog(
        onDismissRequest = { if (!busy) leave() },
        title = { Text(S.calls.greeting) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EzerTextField(greeting, { greeting = it }, modifier = Modifier.fillMaxWidth().fieldName(S.calls.greeting).testTag("call-greeting-input"),
                    maxLines = 3, enabled = !busy,
                    supportingText = { Text(S.calls.greetingHint) })
                if (error) Text(S.calls.actionFailed, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        val saved = if (greeting.trim() == localizedDefaultGreeting.trim()) CallPolicy.DEFAULT_GREETING else greeting
                        if (onSave(saved)) onDismiss() else error = true
                    } finally { busy = false }
                }
            }) { Text(S.calls.save) }
        },
        dismissButton = { TextButton(onClick = leave, enabled = !busy) { Text(S.calls.cancel) } },
    )
}
