package com.shlok.ezer.proactive

import com.shlok.ezer.ui.components.SubPages
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.shlok.ezer.proactive.ui.ProactiveAppsScreen
import com.shlok.ezer.cap.phone.PhoneServices
import com.shlok.ezer.cap.phone.a11y.launchableApps
import com.shlok.ezer.core.engine.proactive.GrantResult
import com.shlok.ezer.core.engine.proactive.NoticeFilter
import com.shlok.ezer.core.engine.proactive.TriageConsent
import com.shlok.ezer.core.engine.proactive.TriageGate
import com.shlok.ezer.core.engine.proactive.TriageTarget
import com.shlok.ezer.core.engine.model.ProactiveBudget
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.RowChevron
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.proactive
import com.shlok.ezer.strings.design

@Composable
fun ProactiveScreen(
    onBack: () -> Unit,
    
    onOpenPermission: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val runtime = ProactiveRuntime.of(context)
    val enabled by runtime.enabled.collectAsStateWithLifecycle()
    val connected by runtime.isConnected.collectAsStateWithLifecycle()
    val allowed by runtime.allowed.state.collectAsStateWithLifecycle()
    val appsAuto by runtime.appsAuto.collectAsStateWithLifecycle()
    val inbox by runtime.inbox.state.collectAsStateWithLifecycle()
    val triage by runtime.triageState.collectAsStateWithLifecycle()
    val learnState by runtime.learnState.collectAsStateWithLifecycle()
    val limit by runtime.triageLimit.collectAsStateWithLifecycle()
    var target by remember { mutableStateOf<TriageTarget?>(null) }
    var targetRead by remember { mutableStateOf(0) }
    LaunchedEffect(enabled, targetRead) { target = if (enabled) runtime.triageTarget() else null }
    val toggle: (Boolean) -> Unit = { on -> runtime.setEnabled(on) }
    var authorized by remember { mutableStateOf(runtime.authorized()) }
    var apps by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var unsaved by remember { mutableStateOf(runtime.allowed.dirty) }
    val setReading: (String, Boolean) -> Unit = { pkg, read ->
        unsaved = !runtime.setAppReading(pkg, read) || runtime.allowed.dirty
    }
    val phone = remember { PhoneServices.of(context) }
    val shellStatus by phone.shellControl.status.collectAsStateWithLifecycle()
    val helperShell by phone.hub.shell.collectAsStateWithLifecycle()
    val helperUsable = helperShell != null || shellStatus != BuiltinShellStatus.NotPaired
    var granting by remember { mutableStateOf(false) }
    val uiScope = rememberCoroutineScope()
    val openSystemAccess = {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        Unit
    }
    val grant: () -> Unit = {
        if (onOpenPermission != null) onOpenPermission(com.shlok.ezer.contracts.SettingsFocusKey.PERM_NOTIFICATION_ACCESS)
        else if (!helperUsable) openSystemAccess()
        else {
            granting = true
            uiScope.launch {
                val r = runtime.grantViaHelper()
                authorized = runtime.authorized()
                granting = false
                if (r != GrantResult.Granted && !authorized) openSystemAccess()
            }
        }
    }
    LaunchedEffect(connected) { authorized = runtime.authorized() }
    LifecycleResumeEffect(Unit) {
        authorized = runtime.authorized()
        targetRead++
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            runCatching { launchableApps(context.packageManager, context.packageName) }.getOrDefault(emptyList())
                .filterNot { NoticeFilter.isSelf(it.first) }
        }
    }
    var usageTick by remember { mutableStateOf(0) }
    if (enabled) {
        val version by remember { runtime.usageVersion() }.collectAsStateWithLifecycle()
        LaunchedEffect(version) { usageTick++ }
    }
    val (tokens, calls) = remember(enabled, usageTick, triage, learnState) { if (enabled) runtime.triageUsage() else 0L to 0L }
    val budgetOut = enabled && ProactiveBudget.exhausted(tokens, calls, limit) != null
    var appsOpen by rememberSaveable { mutableStateOf(false) }
    val gate = TriageGate.of(true, target?.let(TriageConsent::of), target)

    SubPages("apps".takeIf { appsOpen }, onClose = { appsOpen = false }, page = {
        ProactiveAppsScreen(
            apps, allowed, auto = appsAuto, unreadable = !runtime.allowed.readable, unsaved = unsaved,
            onReading = setReading, onBack = { appsOpen = false },
        )
    }) {
        PageScaffold(S.design.proactiveTitle, onBack) {
            GroupCard {
                ListRow(null, S.proactive.switch, first = true) {
                    EzerSwitch(enabled, toggle, Modifier.testTag("proactive-switch"))
                }
                if (enabled) when {
                    !authorized -> ListRow(null, S.proactive.unauthorized, onClick = if (granting) null else grant) {
                        if (granting) CircularProgressIndicator(Modifier.size(20.dp).testTag("proactive-helper-grant-busy"), strokeWidth = 2.dp)
                        else EzerButton(
                            if (onOpenPermission != null) S.design.permGo else S.proactive.grant, onClick = grant,
                            kind = ButtonKind.Tonal, size = ButtonSize.Small, modifier = Modifier.testTag("proactive-grant"),
                        )
                    }
                    gate == TriageGate.NoModel -> ListRow(null, S.proactive.triageNoModel)
                    budgetOut -> ListRow(null, S.proactive.learnStateBudget)
                    triage.status == TriageStatus.Unreachable -> ListRow(null, S.proactive.triageStateUnreachable)
                    !connected -> ListRow(null, S.proactive.listener(state = S.proactive.stateUnbound))
                    else -> ListRow(null, S.proactive.statusWorking(received = inbox.received))
                }
            }
            val hints by runtime.hints.collectAsStateWithLifecycle()
            if (enabled && hints.unseen > 0) NoticeHintEntry(hints)

            val reading = allowed.filterNot(NoticeFilter::isSelf)
            Spacer(Modifier.height(12.dp))
            GroupCard {
                ListRow(
                    null, S.design.proactiveAppsTitle,
                    first = true, onClick = { appsOpen = true }, modifier = Modifier.testTag("proactive-apps"),
                ) {
                    RowValue(S.proactive.appsCount(count = reading.size))
                    RowChevron()
                }
            }
            if (!runtime.allowed.readable || unsaved) FooterNote(if (unsaved) S.proactive.appsUnsaved else S.proactive.appsUnreadable)

            FooterNote(S.proactive.footer)
        }
    }
}
