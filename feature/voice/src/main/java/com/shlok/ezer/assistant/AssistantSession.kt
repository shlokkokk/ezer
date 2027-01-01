package com.shlok.ezer.assistant

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.service.voice.VoiceInteractionSession
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.shlok.ezer.assistant.ui.AssistantPanel
import com.shlok.ezer.cap.phone.a11y.OverlayOwners
import com.shlok.ezer.cap.phone.a11y.applyShareChoice
import com.shlok.ezer.core.engine.screen.user.CapturedScreen
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.voice
import com.shlok.ezer.ui.components.screenThumbnail
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.voice.HoldTalk
import com.shlok.ezer.voice.HoldToTalk
import com.shlok.ezer.voice.SpeechFailure
import com.shlok.ezer.voice.TalkDrop
import com.shlok.ezer.voice.ui.VoiceCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class AssistantUi {
    
    class Screen(val shot: CapturedScreen, val thumb: ImageBitmap?)

    var draft by mutableStateOf("")
    
    var collecting by mutableStateOf(false)
    var screen by mutableStateOf<Screen?>(null)
    
    var attach by mutableStateOf(true)
    
    var shareBlocked by mutableStateOf<Pair<String, String>?>(null)
    
    var note by mutableStateOf<String?>(null)
    var noteOpensEzer by mutableStateOf(false)

    /** The words go out by themselves in a moment. */
    var sending by mutableStateOf(false)

    /** How often it came up, and how often because of the phrase. */
    var opened by mutableIntStateOf(0)
    var woken by mutableIntStateOf(0)

    fun reset(collecting: Boolean) {
        draft = ""
        this.collecting = collecting
        screen = null
        attach = true
        shareBlocked = null
        note = null
        noteOpensEzer = false
        sending = false
        opened++
    }
}

class AssistantSession(context: Context) : VoiceInteractionSession(context) {
    private val owners = OverlayOwners()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val ui = AssistantUi()
    internal val talk by lazy { HoldTalk(context, { com.shlok.ezer.voice.VoiceInput.of(context) }, scope, ::spoken) }
    
    private var tapMode = false

    /** Called up by the wake-up phrase and not touched since. */
    private var woken = false
    private var sending: Job? = null

    /** Where the words go. Settled before they are said, so that they never answer a task that asks in between. */
    private var task: String? = null

    
    private var round = 0
    private val states = ArrayList<AssistState>()
    private var expected = -1
    private var screenshot: Bitmap? = null
    private var screenshotArrived = false
    private var wantsAssist = false
    private var wantsScreenshot = false
    private var waiting: Job? = null
    private var building: Deferred<Unit>? = null

    override fun onCreate() {
        super.onCreate()
        owners.start()
        window?.window?.let {
            WindowCompat.setDecorFitsSystemWindows(it, false)
            it.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    override fun onCreateContentView(): View = ComposeView(AppLanguage.wrap(context)).apply {
        setViewTreeLifecycleOwner(owners)
        setViewTreeSavedStateRegistryOwner(owners)
        setViewTreeViewModelStoreOwner(owners)
        setContent {
            EzerTheme(
                appearance = com.shlok.ezer.ui.theme.rememberConfiguredAppearance(),
                reduceMotion = com.shlok.ezer.ui.theme.animationsOff(context),
            ) {
                AssistantPanel(
                    ui, talk, sendsInMs = READ_MS.toInt(),
                    onSend = { send(null) },
                    onDismiss = ::hide,
                    onMicTap = ::micTap,
                    onHoldStart = { begin(byTouch = true) },
                    onHoldEnd = { talk.finish(TalkDrop.Send) },
                    onShareChoice = ::allowShare,
                    onOpenEzer = ::openEzer,
                    onEdit = ::keep,
                )
            }
        }
    }

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        round++
        states.clear()
        expected = -1
        screenshot = null
        screenshotArrived = false
        building = null
        wantsAssist = showFlags and SHOW_WITH_ASSIST != 0
        wantsScreenshot = showFlags and SHOW_WITH_SCREENSHOT != 0
        ui.reset(collecting = wantsAssist || wantsScreenshot)
        sending?.cancel()
        woken = args?.getBoolean(EXTRA_LISTEN) == true
        // The phrase may have been heard by mistake: then the screen is only sent after a tap.
        ui.attach = !woken && args?.getString(EXTRA_WORDS) == null
        waiting?.cancel()
        if (ui.collecting) waiting = scope.launch {
            delay(WAIT_MS)
            build()
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        shownAt = SystemClock.elapsedRealtime()
        task = capsule()?.taskForWords()
        if (woken) {
            ui.woken++
            // Felt before it is seen: the phone may be in a hand or on a table.
            window?.window?.decorView?.performHapticFeedback(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
            begin(byTouch = false)
            // Hands-free: no second tap is needed after the last word.
            tapMode = false
        }
        args?.getString(EXTRA_WORDS)?.let(::sendSoon)
    }

    override fun onHandleAssist(state: AssistState) {
        states += state
        expected = state.count
        collected()
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        this.screenshot = screenshot
        screenshotArrived = true
        collected()
    }

    private fun collected() {
        val assistDone = !wantsAssist || (expected >= 0 && states.size >= expected)
        val shotDone = !wantsScreenshot || screenshotArrived
        if (assistDone && shotDone) build()
    }

    
    private fun build() {
        if (building != null || !ui.collecting) return
        waiting?.cancel()
        val r = round
        val st = states.toList()
        val bmp = screenshot
        building = scope.async {
            val shot = runCatching { AssistScreen.build(context, st, bmp) }
                .onFailure { EzerLog.w(TAG, "could not read the screen", it) }.getOrNull()
            if (r != round) return@async
            ui.collecting = false
            shot ?: return@async
            val thumb = withContext(Dispatchers.Default) { shot.jpeg?.let(::screenThumbnail) }
            ui.screen = AssistantUi.Screen(shot, thumb)
            val access = com.shlok.ezer.settings.AppAccessStore.of(context).current()
            shot.sourcePackages.firstOrNull { !access.canShare(it) }?.let { pkg ->
                ui.shareBlocked = pkg to (shot.screen.appLabel ?: pkg)
            }
        }
    }

    
    private fun allowShare(choice: Int) {
        val (pkg, _) = ui.shareBlocked ?: return
        if (runCatching { applyShareChoice(choice, pkg, com.shlok.ezer.settings.AppAccessStore.of(context)) }.getOrDefault(false)) ui.shareBlocked = null
    }

    
    private fun send(spoken: String?) {
        val words = (spoken ?: ui.draft).trim()
        val to = task
        scope.launch {
            if (ui.collecting) build()
            building?.await()
            val shot = ui.screen?.shot?.takeIf { ui.attach && ui.shareBlocked == null }
            if (words.isEmpty() && shot == null) return@launch
            if (!LockedWords.maySend(context)) {
                LockedWords.hold(words)
                hide()
                return@launch
            }
            val label = words.ifEmpty { S.voice.assistantThisScreen }
            val ok = capsule()?.handInToCapsule(shot, words, to) { line ->
                Toast.makeText(context, line(label), Toast.LENGTH_SHORT).show()
            } == true
            if (ok) {
                ui.draft = ""
                hide()
            }
        }
    }

    /** The user took over: nothing is sent until they send it. */
    private fun keep() {
        if (sending?.isActive == true) ui.note = null
        sending?.cancel()
        ui.sending = false
        if (!woken) return
        woken = false
        // Still talking: the words land in the field like after a tap on the microphone.
        tapMode = true
    }

    private fun micTap() {
        val stops = ui.sending || talk.active && talk.released
        keep()
        if (stops) {
            // Only the sending stops. Words that are still being written down land in the field.
            tapMode = talk.active
            return
        }
        if (talk.active && !talk.released) {
            talk.finish(TalkDrop.Edit)
            return
        }
        begin(byTouch = false)
        tapMode = true
    }

    private fun capsule() = com.shlok.ezer.contracts.CapsuleControlOwner.ofOrNull(context)

    private fun begin(byTouch: Boolean) {
        tapMode = false
        ui.note = null
        if (ui.draft.isBlank()) task = capsule()?.taskForWords()
        when (talk.begin("", byTouch)) {
            HoldTalk.Begin.Started -> Unit
            HoldTalk.Begin.NoPermission -> note(S.design.capsuleVoiceNeedMic, opensEzer = true)
            is HoldTalk.Begin.Unavailable -> note(S.design.capsuleVoiceNotReady, opensEzer = true)
        }
    }

    
    private fun spoken(drop: TalkDrop, state: HoldToTalk.State) {
        val tapped = tapMode
        tapMode = false
        when (state) {
            is HoldToTalk.State.Done -> {
                val text = HoldToTalk.join(ui.draft.trim(), state.text)
                if (tapped || drop == TalkDrop.Edit) ui.draft = text else if (woken) sendSoon(text) else send(text)
            }
            is HoldToTalk.State.Problem -> when (val why = state.why) {
                null -> { note(VoiceCopy.NO_MATCH, opensEzer = false); if (woken) closeSoon() }
                SpeechFailure.NoPermission -> note(S.design.capsuleVoiceNeedMic, opensEzer = true)
                is SpeechFailure.ServiceNoPermission -> note(S.design.capsuleVoiceServiceNeedMic, opensEzer = true)
                is SpeechFailure.Unavailable -> note(S.design.capsuleVoiceNotReady, opensEzer = true)
                else -> note(VoiceCopy.failure(why), opensEzer = false)
            }
            else -> Unit
        }
    }

    /** Nobody touched the phone, so the words stay readable for a moment. Typing, talking again or closing the panel stops it. */
    private fun sendSoon(text: String) {
        woken = false
        ui.draft = text
        ui.sending = true
        note(if (LockedWords.maySend(context)) S.voice.wakeSending else S.voice.wakeSendingLocked, opensEzer = false)
        sending = scope.launch {
            delay(READ_MS)
            ui.note = null
            ui.sending = false
            if (ui.draft == text && !talk.active) {
                wordsAt = SystemClock.elapsedRealtime()
                send(null)
            }
        }
    }

    /** Nobody said anything after the phrase, so it was a mistake: the panel does not stay over what the user is doing. */
    private fun closeSoon() {
        sending = scope.launch {
            delay(READ_MS)
            if (ui.draft.isBlank() && !talk.active) hide()
        }
    }

    private fun note(text: String, opensEzer: Boolean) {
        ui.note = text
        ui.noteOpensEzer = opensEzer
    }

    
    private fun openEzer() {
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        hide()
    }

    override fun onHide() {
        sending?.cancel()
        talk.abort()
        waiting?.cancel()
        super.onHide()
    }

    override fun onDestroy() {
        talk.abort()
        scope.cancel()
        owners.destroy()
        super.onDestroy()
    }

    companion object {
        /** When the panel last came up, on the clock of [SystemClock.elapsedRealtime]. */
        @Volatile var shownAt = 0L
            private set

        /** When words said after the phrase were last sent, on the same clock. Then the phrase was meant. */
        @Volatile var wordsAt = 0L
            private set

        /** In the arguments of the session: the phrase was heard, so it listens at once. */
        const val EXTRA_LISTEN = "com.shlok.ezer.assist.LISTEN"

        /** In the arguments of the session: words that are shown and then sent. */
        const val EXTRA_WORDS = "com.shlok.ezer.assist.WORDS"

        private const val TAG = "EzerAssistant"
        private const val WAIT_MS = 2_500L
        private const val READ_MS = 2_500L
    }
}
