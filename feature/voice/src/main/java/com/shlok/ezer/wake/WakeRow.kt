package com.shlok.ezer.wake

import android.Manifest
import android.app.KeyguardManager
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shlok.ezer.assistant.AssistantRole
import com.shlok.ezer.assistant.LockedWords
import com.shlok.ezer.core.voice.WakePhrase
import com.shlok.ezer.core.voice.WakeState
import com.shlok.ezer.core.voice.WakeWhen
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.settings.WakePrefs
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.voice
import com.shlok.ezer.ui.components.EzerSheet
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voice.wake.WakeEar
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** The wake-up phrase among the settings of the assistant. Only the app that is the assistant may listen all the time. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun WakeRow() {
    val context = LocalContext.current
    val prefs = remember(context) { WakePrefs.get(context) }
    val now by remember(prefs) { prefs.changes() }.collectAsStateWithLifecycle(prefs.saved())
    val state by WakeService.state.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    var wanted by rememberSaveable { mutableStateOf<WakeWhen?>(null) }
    fun choose(choice: WakeWhen) {
        prefs.setChoice(choice)
        WakeService.sync(context)
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) wanted?.let(::choose)
        wanted = null
    }
    // Back from the system settings, where the assistant is chosen.
    var held by remember { mutableStateOf(AssistantRole.held(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { held = AssistantRole.held(context) }
    GroupCard {
        ListRow(EzerIcons.Wave, S.voice.wakeTitle, S.voice.wakeSub, first = true, onClick = { open = true }, modifier = Modifier.testTag("wake-phrase")) {
            if (now.choice != WakeWhen.Off && !(held && micAllowed(context))) RowValue(S.voice.wakeBlocked, ValueTone.Warn)
            else RowValue(if (now.choice == WakeWhen.Off) S.voice.wakeOff else now.phrase)
            RowChevron()
        }
    }
    if (open) EzerSheet(onDismissRequest = { open = false }) {
        val problem = if (!held) WakeState.NotAssistant else if (now.choice != WakeWhen.Off && !micAllowed(context)) WakeState.NoMic else null
        WakeContent(
            choice = now.choice, phrase = now.phrase, own = prefs.ownPhrase() != null, state = problem ?: state,
            onChoice = { choice ->
                if (choice == WakeWhen.Off || context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) choose(choice)
                else { wanted = choice; askMic.launch(Manifest.permission.RECORD_AUDIO) }
            },
            onPhrase = prefs::setPhrase,
            onAssistant = { runCatching { context.startActivity(AssistantRole.settingsIntent(context)) } },
            learn = {
                val heard = listenOnce(WakeEar(context.applicationContext))
                heard?.let { WakePhrase.taught(prefs.phrase(), it) }?.also(prefs::teach) != null
            },
        ) {
            val key = LockedWords.unlockKey(context)
            val secure = remember(context) { context.getSystemService(KeyguardManager::class.java).isDeviceSecure }
            WakeLocked(
                now = if (!now.whileLocked) WhileLocked.Rest else if (prefs.mayUnlock(key)) WhileLocked.Unlock else WhileLocked.Wait,
                can = if (!secure) CanUnlock.NoLock else if (key == null) CanUnlock.NotReady else CanUnlock.Yes,
            ) { picked ->
                prefs.setWhileLocked(picked != WhileLocked.Rest)
                prefs.setMayUnlock(key.takeIf { picked == WhileLocked.Unlock })
            }
        }
    }
}

private fun micAllowed(context: android.content.Context) =
    context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/** The phrase is chosen, but Ezer is not the assistant any more or may not use the microphone. */
fun wakeBlocked(context: android.content.Context): Boolean =
    WakePrefs.get(context).choice() != WakeWhen.Off && !(AssistantRole.held(context) && micAllowed(context))

@Composable
internal fun WakeContent(choice: WakeWhen, phrase: String, own: Boolean, state: WakeState, onChoice: (WakeWhen) -> Unit, onPhrase: (String?) -> Unit, learn: suspend () -> Boolean = { false }, onAssistant: () -> Unit = {}, locked: @Composable () -> Unit = {}) {
    val c = EzerTheme.colors
    var text by rememberSaveable { mutableStateOf(phrase) }
    val quality = WakePhrase.quality(text)
    val on = choice != WakeWhen.Off && state != WakeState.NotAssistant
    Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp).testTag("wake-sheet")) {
        Text(
            S.voice.wakeTitle, Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 6.dp).semantics { heading() },
            style = EzerType.Heading, color = c.ink,
        )
        Text(S.voice.wakeAbout, Modifier.padding(horizontal = EzerTheme.rowInset).padding(bottom = 8.dp), style = EzerType.Caption, color = c.ink3)
        Box(Modifier.padding(horizontal = EzerTheme.rowInset)) {
            EzerTextField(
                text, { new -> text = new.take(WakePhrase.MAX_LENGTH + 1); if (WakePhrase.usable(text)) onPhrase(text) },
                Modifier.fillMaxWidth().testTag("wake-text"), label = { Text(S.voice.wakeField) }, singleLine = true,
            )
        }
        Text(
            WakeCopy.quality(quality),
            Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = EzerType.Caption, color = if (quality == WakePhrase.Quality.Good) c.ink3 else c.warn,
        )
        if (own) ListRow(EzerIcons.Undo, S.voice.wakeReset, onClick = { onPhrase(null); text = WakePrefs.phraseFor(com.shlok.ezer.strings.Strings.assistant) }, modifier = Modifier.testTag("wake-reset"))
        WakeWhen.entries.forEachIndexed { i, w ->
            RadioRow(WakeCopy.choice(w), selected = w == choice, onClick = { onChoice(w) }, first = i == 0, modifier = Modifier.testTag("wake-${w.name.lowercase()}"))
        }
        if (state == WakeState.NotAssistant) ListRow(
            EzerIcons.Mic, S.voice.assistantRoleTitle, detail = S.voice.wakeNotAssistant, detailColor = c.warn, onClick = onAssistant,
            modifier = Modifier.testTag("wake-assistant"),
        ) { RowChevron() }
        else if (on) {
            WakeLearn(phrase, learn)
            WakeTest(phrase)
            FooterNote(WakeCopy.state(state))
            // While the app is open the phone is not locked.
            if (choice != WakeWhen.AppOpen) locked()
        }
        if (choice == WakeWhen.Off || choice == WakeWhen.AppOpen) FooterNote(S.voice.wakeLockedWhere)
        FooterNote(S.voice.wakePrivacy)
    }
}

private suspend fun listenOnce(ear: WakeEar): List<String>? = suspendCancellableCoroutine { waiting ->
    waiting.invokeOnCancellation { ear.stop() }
    Thread({ waiting.resume(runCatching { ear.learn() }.onFailure { EzerLog.w("WakeRow", "listening once failed", it) }.getOrNull()) }, "ezer-wake-learn").start()
}

/** The user says the phrase three times, and Ezer keeps how it sounds. */
@Composable
private fun WakeLearn(phrase: String, learn: suspend () -> Boolean) {
    var done by remember(phrase) { mutableIntStateOf(0) }
    var hears by remember(phrase) { mutableStateOf(false) }
    var missed by remember(phrase) { mutableStateOf(false) }
    // Ends with the page and with another phrase, and the microphone with it.
    LaunchedEffect(phrase, hears) {
        if (!hears) return@LaunchedEffect
        while (done < TESTS && !missed) if (learn()) done++ else missed = true
        hears = false
    }
    ListRow(
        EzerIcons.Wave, if (hears) S.voice.wakeLearnNow(phrase = phrase) else if (done >= TESTS) S.voice.wakeLearnDone else S.voice.wakeLearn,
        subtitle = if (missed) S.voice.wakeLearnAgain else if (hears || done in 1 until TESTS) S.voice.wakeLearnCount(times = done, of = TESTS) else S.voice.wakeLearnSub,
        onClick = {
            if (!hears) {
                if (done >= TESTS) done = 0
                missed = false
                hears = true
            }
        },
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("wake-learn"),
    )
}

/** Counts how often the phrase is heard. While this is on the screen the phrase opens nothing. */
@Composable
private fun WakeTest(phrase: String) {
    var times by remember(phrase) { mutableIntStateOf(0) }
    LaunchedEffect(phrase) { WakeService.heard.collect { times++ } }
    ListRow(
        EzerIcons.Mic, if (times >= TESTS) S.voice.wakeTestDone else S.voice.wakeTest(phrase = phrase),
        subtitle = S.voice.wakeTestCount(times = times.coerceAtMost(TESTS), of = TESTS),
        modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.testTag("wake-test"),
    )
}

private const val TESTS = 3
