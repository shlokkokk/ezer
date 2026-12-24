package com.shlok.ezer.assistant.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.shlok.ezer.feature.voice.R
import com.shlok.ezer.assistant.AssistantRole
import com.shlok.ezer.cap.phone.PhoneServices
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerIcons
import kotlinx.coroutines.launch

@Composable
fun AssistantRoleRow() {
    val context = LocalContext.current
    var held by remember { mutableStateOf(AssistantRole.held(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { held = AssistantRole.held(context) }
    val shell by remember { PhoneServices.of(context).shellControl.status }.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    GroupCard {
        ListRow(
            EzerIcons.Mic, stringResource(R.string.assistant_role_title),
            subtitle = stringResource(if (held) R.string.assistant_role_on else R.string.assistant_role_off),
            first = true,
            onClick = { runCatching { context.startActivity(AssistantRole.settingsIntent(context)) } },
            modifier = Modifier.testTag("assistant-role"),
        ) { RowValue(stringResource(if (held) R.string.assistant_role_held else R.string.assistant_role_not_held)) }
        if (!held && shell == BuiltinShellStatus.Running) {
            ListRow(
                EzerIcons.Link, stringResource(R.string.assistant_role_set_now),
                onClick = {
                    if (busy) return@ListRow
                    busy = true
                    scope.launch {
                        held = AssistantRole.setByShell(context)
                        busy = false
                        if (!held) context.showNotice(tr(R.string.assistant_role_set_failed), long = true)
                    }
                },
                modifier = Modifier.testTag("assistant-role-shell"),
            )
        }
    }
}
