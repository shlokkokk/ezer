package com.shlok.ezer.capsule

import com.shlok.ezer.design.R as DesignR
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.voice.ui.VoiceCopy
import com.shlok.ezer.voice.HoldToTalk
import com.shlok.ezer.voice.SpeechChoice
import com.shlok.ezer.voice.SpeechFailure
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.shlok.ezer.capsule.CapsuleController.Companion.NOTE_SENT_MS
import com.shlok.ezer.capsule.CapsuleController.Companion.NOTE_SHORT_MS
import com.shlok.ezer.capsule.CapsuleController.Companion.NOTE_LONG_MS
import com.shlok.ezer.voice.HoldTalk
import com.shlok.ezer.voice.TalkDrop

internal fun CapsuleController.canTalk(): Boolean = panelWindow != null && !isBar() && !edgeHidden &&
    com.shlok.ezer.voice.SpeechSettings.of(context).choice.value != SpeechChoice.Off

internal fun CapsuleController.talkCancellable(): Boolean = talk.active && !talk.byTouch && !talk.released && talkInto != null

internal fun CapsuleController.cancelTalk() {
    if (!talkCancellable()) return
    talk.finish(TalkDrop.Cancel)
    talkIdle?.cancel()
    talkIdle = null
    talkInto = null
}

internal fun CapsuleController.toggleTalk() {
    if (talk.active && !talk.byTouch && !talk.released) talk.finish(TalkDrop.Send)
    else beginTalk(byTouch = false)
}

internal fun CapsuleController.beginTalk(byTouch: Boolean, into: CardView.Chat? = null) {
    val v = view ?: return
    if (capturing || (talk.active && !talk.released) || !canTalk()) return
    wake()
    clearNote()
    val loading = if (into == null && (v.kind == CapsuleKind.Idle || v.kind == CapsuleKind.Notice)) scope.async { loadIdle() } else null
    when (val b = talk.begin(CapsuleVoice.title(into ?: CapsuleCards.of(model.cardRuns(), follow, idle)), byTouch)) {
        HoldTalk.Begin.Started -> {
            talkInto = into
            talkIdle?.cancel()
            talkIdle = loading
            loading?.let {
                scope.launch {
                    val chat = it.await()
                    if (talk.active && talkIdle === it) talk.title = CapsuleVoice.title(CapsuleCards.of(model.cardRuns(), follow, chat))
                }
            }
        }
        HoldTalk.Begin.NoPermission -> {
            loading?.cancel()
            showNote(tr(DesignR.string.capsule_voice_need_mic), CapsuleKind.Failed, opensEzer = true, NOTE_LONG_MS)
        }
        is HoldTalk.Begin.Unavailable -> {
            loading?.cancel()
            showNote(tr(DesignR.string.capsule_voice_not_ready), CapsuleKind.Failed, opensEzer = true, NOTE_LONG_MS)
        }
    }
}

internal fun CapsuleController.spoken(drop: TalkDrop, state: HoldToTalk.State) {
    val idleJob = talkIdle
    talkIdle = null
    val into = talkInto
    talkInto = null
    when (state) {
        is HoldToTalk.State.Done -> scope.launch {
            idleJob?.let { idle = it.await() }
            if (drop == TalkDrop.Edit) editSpoken(state.text, into) else sendSpoken(state.text, into)
        }
        is HoldToTalk.State.Problem -> {
            idleJob?.cancel()
            when (val why = state.why) {
                null -> showNote(VoiceCopy.NO_MATCH, CapsuleKind.Failed, opensEzer = false, NOTE_SHORT_MS)
                SpeechFailure.NoPermission -> showNote(tr(DesignR.string.capsule_voice_need_mic), CapsuleKind.Failed, opensEzer = true, NOTE_LONG_MS)
                is SpeechFailure.ServiceNoPermission ->
                    showNote(tr(DesignR.string.capsule_voice_service_need_mic), CapsuleKind.Failed, opensEzer = true, NOTE_LONG_MS)
                is SpeechFailure.Unavailable -> showNote(tr(DesignR.string.capsule_voice_not_ready), CapsuleKind.Failed, opensEzer = true, NOTE_LONG_MS)
                else -> showNote(VoiceCopy.failure(why), CapsuleKind.Failed, opensEzer = false, NOTE_LONG_MS)
            }
        }
        else -> idleJob?.cancel()
    }
}

internal fun CapsuleController.sendSpoken(text: String, into: CardView.Chat? = null) {
    val target = into ?: CapsuleCards.of(model.cardRuns(), follow, idle)
    val kind = target?.let(CapsuleCards::input)?.kind
    if (target == null || kind == null) {
        open()
        inputUi = inputUi.withSpoken(text)
        refresh()
        return
    }
    submit(target, kind, text, CapsuleCards.conversationOf(target), inputUi.followUpMode)
    showNote(CapsuleVoice.sent(kind, text), CapsuleKind.Done, opensEzer = false, NOTE_SENT_MS)
    refresh()
}

internal fun CapsuleController.editSpoken(text: String, into: CardView.Chat? = null) {
    if (into != null) pinned = into
    open()
    inputUi = inputUi.withSpoken(text)
    refresh()
    if (card?.let(CapsuleCards::input) != null) openInput()
}

internal fun CapsuleController.showNote(text: String, kind: CapsuleKind, opensEzer: Boolean, ms: Long) {
    note = CapsuleNote(text, kind, opensEzer, ++noteCount)
    wake()
    noteJob?.cancel()
    noteJob = scope.launch {
        delay(ms)
        note = null
        fade()
    }
}

internal fun CapsuleController.clearNote() {
    noteJob?.cancel()
    note = null
}
