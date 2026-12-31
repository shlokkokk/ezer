package com.shlok.ezer.task.ui

import com.shlok.ezer.core.engine.device.PhoneAccessEngine
import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.components.Question
import android.app.KeyguardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.shlok.ezer.core.device.CredentialKind
import com.shlok.ezer.core.device.DeviceCredential
import com.shlok.ezer.settings.DeviceAccessSettings
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.RowActions
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.contracts.SettingsFocusKey
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.components.focusHighlightTarget
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.task

@Composable
fun DeviceAccessSection(settings: DeviceAccessSettings, unlockSupported: Boolean = true) {
    val config by settings.config.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf(CredentialKind.Pin) }
    var value by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val context = LocalContext.current
    fun change(action: () -> Unit, done: () -> Unit = {}) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try { withContext(Dispatchers.IO) { action() }; done() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
    }
    fun closeEditor() { value = ""; repeat = ""; editing = false }

    val on = config.enabled
    val deviceSecure = runCatching { context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure }.getOrNull() ?: true
    val unsupported = deviceSecure && !unlockSupported
    val blocked = config.localBlocked || config.blocked
    val missingRequiredCredential = on && deviceSecure && config.kind == null && !blocked && !unsupported
    fun openEditor() { if (!busy) { kind = config.kind ?: CredentialKind.Pin; editing = true } }
    val ask = rememberAsk()
    val sub = when {
        !on -> null
        unsupported -> S.task.deviceAccessUnlockUnsupported
        blocked -> S.task.deviceAccessBlocked
        config.kind == CredentialKind.Pin -> S.task.deviceAccessPinSaved
        config.kind == CredentialKind.Password -> S.task.deviceAccessPasswordSaved
        missingRequiredCredential -> S.task.deviceLocalCredentialMissing
        else -> null
    }
    ListRow(
        EzerIcons.Lock, S.design.deviceLocalTitle,
        subtitle = (sub ?: S.task.deviceLocalSub),
        first = true,
        tone = when {
            sub == null -> TileTone.Neutral
            blocked && !unsupported -> TileTone.Bad
            missingRequiredCredential || unsupported -> TileTone.Warn
            else -> TileTone.Neutral
        },
        onClick = if (on) { if (unsupported) null else ({ openEditor() }) } else ({ if (!busy) change({ settings.setEnabled(true) }) }),
        modifier = Modifier.focusHighlightTarget(SettingsFocusKey.LOCK_SCREEN_TASKS)
            .focusHighlightTarget(SettingsFocusKey.LOCK_SCREEN_CREDENTIAL),
    ) {
        EzerSwitch(on, { v -> change({ settings.setEnabled(v) }) }, Modifier.testTag("device-access-enabled"), enabled = !busy)
    }
    ListRow(
        EzerIcons.Screens, S.task.deviceVirtualDisplayTitle,
        subtitle = S.task.deviceVirtualDisplaySub,
        tone = TileTone.Neutral,
        modifier = Modifier.testTag("device-virtual-display-locked"),
    ) {
        EzerSwitch(config.virtualDisplayWhileLocked, { v -> change({ settings.setVirtualDisplayWhileLocked(v) }) },
            Modifier.testTag("device-access-virtual-display-enabled"), enabled = !busy)
    }
    if (on && config.kind != null) RowActions {
        EzerButton(S.task.deviceAccessClear, {
            ask(Question(S.task.deviceAccessClearTitle, S.task.deviceAccessClearBody, S.task.deviceAccessClearYes)) { change({ settings.clearCredential() }) }
        }, kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = !busy)
    }
    if (failed && !editing) FooterNote(S.task.deviceAccessSaveFailed)
    if (editing) {
        val keyboard = if (kind == CredentialKind.Pin) KeyboardType.NumberPassword else KeyboardType.Password
        val mismatch = repeat.isNotEmpty() && value != repeat
        EzerDialog(
            onDismissRequest = { if (!busy) closeEditor() },
            title = { Text(S.design.deviceAccessCredential) },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SegmentedControl(
                        listOf(S.task.deviceAccessPin, S.task.deviceAccessPassword),
                        if (kind == CredentialKind.Pin) 0 else 1,
                        onSelect = { idx ->
                            val next = if (idx == 0) CredentialKind.Pin else CredentialKind.Password
                            if (!busy && next != kind) { kind = next; value = ""; repeat = "" }
                        },
                        Modifier.fillMaxWidth(),
                    )
                    EzerTextField(
                        value = value,
                        onValueChange = { if (!busy) value = it.take(64) },
                        modifier = Modifier.fillMaxWidth().testTag("device-access-credential"),
                        enabled = !busy,
                        label = { Text(S.task.deviceAccessValue) },
                        placeholder = { Text(S.task.deviceAccessValueHint) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
                        singleLine = true,
                    )
                    EzerTextField(
                        value = repeat,
                        onValueChange = { if (!busy) repeat = it.take(64) },
                        modifier = Modifier.fillMaxWidth().testTag("device-access-repeat"),
                        enabled = !busy,
                        label = { Text(S.task.deviceAccessRepeat) },
                        placeholder = { Text(S.task.deviceAccessRepeatHint) },
                        isError = mismatch,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
                        singleLine = true,
                    )
                    Text(
                        if (kind == CredentialKind.Pin) S.task.deviceAccessPinHint else S.task.deviceAccessPasswordHint,
                        style = EzerType.Hint,
                        color = EzerTheme.colors.ink3,
                    )
                    if (failed) {
                        Text(
                            S.task.deviceAccessSaveFailed,
                            style = EzerType.Hint,
                            color = EzerTheme.colors.bad,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val k = kind; val v = value
                        change({ settings.setCredential(k, v) }, ::closeEditor)
                    },
                    enabled = !busy && value == repeat && PhoneAccessEngine.isValidCredential(kind, value.toCharArray()),
                ) { Text(S.design.save, maxLines = 1) }
            },
            dismissButton = {
                TextButton(onClick = ::closeEditor, enabled = !busy) { Text(S.design.cancel, maxLines = 1) }
            },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        )
    }
}
