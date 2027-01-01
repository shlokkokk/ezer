package com.shlok.ezer.wake

import android.Manifest
import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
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
import com.shlok.ezer.core.voice.VoicePrint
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
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.FieldClearButton
import com.shlok.ezer.ui.components.Unfold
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
import com.shlok.ezer.voice.wake.LessonStep
import com.shlok.ezer.voice.wake.WakeLessons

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
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { held = AssistantRole.held(context); WakeService.sync(context) }
    GroupCard {
        ListRow(EzerIcons.Wave, S.voice.wakeTitle, S.voice.wakeSub, first = true, onClick = { open = true }, modifier = Modifier.testTag("wake-phrase")) {
            if (now.choice != WakeWhen.Off && !(held && micAllowed(context))) RowValue(S.voice.wakeBlocked, ValueTone.Warn)
            else RowValue(if (now.choice == WakeWhen.Off) S.voice.wakeOff else now.phrase)
            RowChevron()
        }
    }
    if (open) EzerSheet(onDismissRequest = { open = false }) {
        val problem = if (!held) WakeState.NotAssistant else if (now.choice != WakeWhen.Off && !micAllowed(context)) WakeState.NoMic else null
        val lesson = rememberLesson(now.phrase, prefs::setVoice)
        // Turning it on leads straight to the voice: with it the phrase is heard far better.
        var before by remember { mutableStateOf(now.choice) }
        LaunchedEffect(now.choice) {
            if (before == WakeWhen.Off && now.choice != WakeWhen.Off && now.voice == null && held && micAllowed(context)) lesson.start()
            before = now.choice
        }
        val askToTeach = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) lesson.toggle() }
        WakeContent(
            choice = now.choice, phrase = now.phrase, own = prefs.ownPhrase() != null, state = problem ?: state,
            onChoice = { choice -> if (choice == WakeWhen.Off || micAllowed(context)) choose(choice) else { wanted = choice; askMic.launch(Manifest.permission.RECORD_AUDIO) } },
            onPhrase = prefs::setPhrase,
            onAssistant = { runCatching { context.startActivity(AssistantRole.settingsIntent(context)) } },
            known = now.voice != null, step = lesson.step, level = { lesson.level },
            onTeach = { if (micAllowed(context)) lesson.toggle() else askToTeach.launch(Manifest.permission.RECORD_AUDIO) },
            shortIsFine = now.shortIsFine, onShortIsFine = prefs::setShortIsFine,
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
internal fun WakeContent(
    choice: WakeWhen, phrase: String, own: Boolean, state: WakeState, onChoice: (WakeWhen) -> Unit, onPhrase: (String?) -> Unit, onAssistant: () -> Unit = {},
    known: Boolean = false, step: LessonStep? = null, level: () -> Float = { 0f }, onTeach: () -> Unit = {},
    shortIsFine: Boolean = false, onShortIsFine: () -> Unit = {}, locked: @Composable () -> Unit = {},
) {
    val c = EzerTheme.colors
    var text by rememberSaveable { mutableStateOf(phrase) }
    val quality = WakePhrase.quality(text)
    val on = choice != WakeWhen.Off
    // Off and on again keeps what was chosen.
    var last by rememberSaveable { mutableStateOf(if (on) choice else WakeWhen.Always) }
    if (on) last = choice
    val focus = LocalFocusManager.current
    Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp).testTag("wake-sheet")) {
        Text(
            S.voice.wakeTitle, Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 6.dp).semantics { heading() },
            style = EzerType.Heading, color = c.ink,
        )
        Text(S.voice.wakeAbout, Modifier.padding(horizontal = EzerTheme.rowInset).padding(bottom = 4.dp), style = EzerType.Caption, color = c.ink3)
        WakeStage(phrase, known, on && state != WakeState.NotAssistant, step, level, { focus.clearFocus(); onTeach() })
        Box(Modifier.padding(horizontal = EzerTheme.rowInset).padding(top = 8.dp)) {
            EzerTextField(
                text, { new -> text = new.take(WakePhrase.MAX_LENGTH + 1); if (WakePhrase.usable(text)) onPhrase(text) },
                Modifier.fillMaxWidth().testTag("wake-text"), label = { Text(S.voice.wakeField) }, singleLine = true,
            )
        }
        val short = quality == WakePhrase.Quality.Short
        val note = WakeCopy.quality(quality)?.takeUnless { short && shortIsFine }
        Unfold(note != null) {
            Row(Modifier.fillMaxWidth().padding(start = EzerTheme.rowInset, end = if (short) 4.dp else EzerTheme.rowInset), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    note.orEmpty(), Modifier.weight(1f).padding(vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    style = EzerType.Caption, color = if (short) c.ink3 else c.warn,
                )
                if (short) FieldClearButton(S.voice.wakeShortFine, onShortIsFine, Modifier.testTag("wake-short-ok"))
            }
        }
        if (own) ListRow(EzerIcons.Undo, S.voice.wakeReset, onClick = { onPhrase(null); text = WakePrefs.phraseFor(com.shlok.ezer.strings.Strings.assistant) }, modifier = Modifier.testTag("wake-reset"))
        ListRow(EzerIcons.Wave, S.voice.wakeSwitch(phrase = phrase), if (!on || state == WakeState.NotAssistant) null else if (step is LessonStep.Say || step == LessonStep.Starting) S.voice.wakeLearning else WakeCopy.state(state), first = !own) {
            EzerSwitch(on, { onChoice(if (it) last else WakeWhen.Off) }, Modifier.testTag("wake-switch"))
        }
        if (state == WakeState.NotAssistant) ListRow(
            EzerIcons.Mic, S.voice.assistantRoleTitle, detail = S.voice.wakeNotAssistant, detailColor = c.warn, onClick = onAssistant,
            modifier = Modifier.testTag("wake-assistant"),
        ) { RowChevron() }
        Unfold(on) {
            WHEN.forEach { w ->
                RadioRow(
                    WakeCopy.choice(w), selected = w == choice, onClick = { onChoice(w) }, modifier = Modifier.testTag("wake-${w.name.lowercase()}"),
                    subtitle = if (w == WakeWhen.Always) S.voice.wakeWhenAlwaysSub else null,
                )
            }
            // While the app is open the phone is not locked.
            if (choice != WakeWhen.AppOpen && state != WakeState.NotAssistant) locked()
        }
        FooterNote(S.voice.wakePrivacy)
    }
}

/** The most useful first. */
private val WHEN = listOf(WakeWhen.Always, WakeWhen.Charging, WakeWhen.AppOpen)

/** The lesson on the page. It ends with the page, with another phrase, and when the user leaves the app. */
private class Lesson(private val onVoice: (VoicePrint) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var running by mutableStateOf<WakeLessons?>(null)
    private var over by mutableStateOf<LessonStep?>(null)
    val step: LessonStep? @Composable get() = running?.step?.collectAsStateWithLifecycle()?.value ?: over
    val level: Float get() = running?.level ?: 0f

    fun toggle() = if (running != null) stop() else start()

    fun start() {
        if (running != null) return
        val mine = WakeLessons()
        over = null
        running = mine
        Thread({
            val voice = runCatching { mine.run() }.onFailure { EzerLog.w("WakeRow", "the lesson failed", it) }.getOrNull()
            main.post {
                if (running === mine) {
                    voice?.let(onVoice)
                    over = mine.step.value.takeUnless { it is LessonStep.Say || it == LessonStep.Starting }
                    running = null
                }
            }
        }, "ezer-wake-lesson").start()
    }

    fun stop() {
        running?.stop()
        running = null
        over = null
    }
}

@Composable
private fun rememberLesson(phrase: String, onVoice: (VoicePrint) -> Unit): Lesson {
    val lesson = remember(phrase) { Lesson(onVoice) }
    DisposableEffect(lesson) { onDispose { lesson.stop() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { lesson.stop() }
    return lesson
}
