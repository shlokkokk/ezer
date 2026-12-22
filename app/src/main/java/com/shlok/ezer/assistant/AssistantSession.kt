package com.shlok.ezer.assistant

import com.shlok.ezer.diag.EzerLog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.shlok.ezer.EzerApp
import com.shlok.ezer.R
import com.shlok.ezer.assistant.ui.AssistantPanel
import com.shlok.ezer.cap.phone.a11y.OverlayOwners
import com.shlok.ezer.cap.phone.a11y.applyShareChoice
import com.shlok.ezer.capsule.CapsuleTalk
import com.shlok.ezer.capsule.CapsuleVoice
import com.shlok.ezer.capsule.handIn
import com.shlok.ezer.chat.ui.screenThumbnail
import com.shlok.ezer.core.screen.user.CapturedScreen
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.voice.HoldToTalk
import com.shlok.ezer.voice.SpeechFailure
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

    fun reset(collecting: Boolean) {
        draft = ""
        this.collecting = collecting
        screen = null
        attach = true
        shareBlocked = null
        note = null
        noteOpensEzer = false
    }
}

class AssistantSession(context: Context) : VoiceInteractionSession(context) {
    private val owners = OverlayOwners()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val ui = AssistantUi()
    internal val talk by lazy { CapsuleTalk(context, { com.shlok.ezer.voice.VoiceInput.of(context) }, scope, ::spoken) }
    
    private var tapMode = false

    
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
                    ui, talk,
                    onSend = { send(null) },
                    onDismiss = ::hide,
                    onMicTap = ::micTap,
                    onHoldStart = { begin(byTouch = true) },
                    onHoldEnd = { talk.finish(CapsuleVoice.Drop.Send) },
                    onShareChoice = ::allowShare,
                    onOpenEzer = ::openEzer,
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
        waiting?.cancel()
        if (ui.collecting) waiting = scope.launch {
            delay(WAIT_MS)
            build()
        }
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
        scope.launch {
            if (ui.collecting) build()
            building?.await()
            val shot = ui.screen?.shot?.takeIf { ui.attach && ui.shareBlocked == null }
            if (words.isEmpty() && shot == null) return@launch
            val label = words.ifEmpty { tr(R.string.assistant_this_screen) }
            val ok = com.shlok.ezer.contracts.CapsuleControlOwner.ofOrNull(context)?.handInToCapsule(shot, words) { kind ->
                Toast.makeText(context, CapsuleVoice.sent(com.shlok.ezer.capsule.CardInputKind.valueOf(kind), label), Toast.LENGTH_SHORT).show()
            } == true
            if (ok) {
                ui.draft = ""
                hide()
            }
        }
    }

    private fun micTap() {
        if (talk.active && !talk.released) {
            talk.finish(CapsuleVoice.Drop.Edit)
            return
        }
        begin(byTouch = false)
        tapMode = true
    }

    private fun begin(byTouch: Boolean) {
        tapMode = false
        ui.note = null
        when (talk.begin("", byTouch)) {
            CapsuleTalk.Begin.Started -> Unit
            CapsuleTalk.Begin.NoPermission -> note(tr(R.string.capsule_voice_need_mic), opensEzer = true)
            is CapsuleTalk.Begin.Unavailable -> note(tr(R.string.capsule_voice_not_ready), opensEzer = true)
        }
    }

    
    private fun spoken(drop: CapsuleVoice.Drop, state: HoldToTalk.State) {
        val tapped = tapMode
        tapMode = false
        when (state) {
            is HoldToTalk.State.Done -> {
                val text = HoldToTalk.join(ui.draft.trim(), state.text)
                if (tapped || drop == CapsuleVoice.Drop.Edit) ui.draft = text else send(text)
            }
            is HoldToTalk.State.Problem -> when (val why = state.why) {
                null -> note(VoiceCopy.NO_MATCH, opensEzer = false)
                SpeechFailure.NoPermission -> note(tr(R.string.capsule_voice_need_mic), opensEzer = true)
                is SpeechFailure.ServiceNoPermission -> note(tr(R.string.capsule_voice_service_need_mic), opensEzer = true)
                is SpeechFailure.Unavailable -> note(tr(R.string.capsule_voice_not_ready), opensEzer = true)
                else -> note(VoiceCopy.failure(why), opensEzer = false)
            }
            else -> Unit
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

    private companion object {
        const val TAG = "EzerAssistant"
        
        const val WAIT_MS = 2_500L
    }
}
