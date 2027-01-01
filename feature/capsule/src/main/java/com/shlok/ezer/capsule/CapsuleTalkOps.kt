package com.shlok.ezer.capsule

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design

internal fun CapsuleController.canTalk(): Boolean = panelWindow != null && !isBar() && !edgeHidden &&
    com.shlok.ezer.voice.SpeechSettings.of(context).choice.value != SpeechChoice.Off

internal fun CapsuleController.talkCancellable(): Boolean = talk.active && !talk.byTouch && !talk.released && talkInto != null

internal fun CapsuleController.cancelTalk() {
    if (!talkCancellable()) return
    talk.finish(TalkDrop.Cancel)
    talkIdle?.cancel()
    talkIdle = null
    talkInto = null
    talkFor = null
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
    val runs = model.cardRuns()
    val followed = follow
    val target = { chat: CardView.Chat? -> into ?: CapsuleCards.of(runs, followed, chat) }
    when (val b = talk.begin(CapsuleVoice.title(target(idle)), byTouch)) {
        HoldTalk.Begin.Started -> {
            talkFor = target
            talkInto = into
            talkIdle?.cancel()
            talkIdle = loading
            loading?.let {
                scope.launch {
                    val chat = it.await()
                    if (talk.active && talkIdle === it) talk.title = CapsuleVoice.title(target(chat))
                }
            }
        }
        HoldTalk.Begin.NoPermission -> {
            loading?.cancel()
            showNote(S.design.capsuleVoiceNeedMic, CapsuleKind.Failed, opensEzer = true, NOTE_LONG_MS)
        }
        is HoldTalk.Begin.Unavailable -> {
            loading?.cancel()
            showNote(S.design.capsuleVoiceNotReady, CapsuleKind.Failed, opensEzer = true, NOTE_LONG_MS)
        }
    }
}

internal fun CapsuleController.spoken(drop: TalkDrop, state: HoldToTalk.State) {
    val idleJob = talkIdle
    talkIdle = null
    val into = talkInto
    val target = talkFor
    talkInto = null
    talkFor = null
    when (state) {
        is HoldToTalk.State.Done -> scope.launch {
            idleJob?.let { idle = it.await() }
            val card = target?.invoke(idle)?.let { CapsuleCards.again(it, model.cardRuns()) }
            if (drop == TalkDrop.Edit) editSpoken(state.text, into, card) else sendSpoken(state.text, card)
        }
        is HoldToTalk.State.Problem -> {
            idleJob?.cancel()
            when (val why = state.why) {
                null -> showNote(VoiceCopy.NO_MATCH, CapsuleKind.Failed, opensEzer = false, NOTE_SHORT_MS)
                SpeechFailure.NoPermission -> showNote(S.design.capsuleVoiceNeedMic, CapsuleKind.Failed, opensEzer = true, NOTE_LONG_MS)
                is SpeechFailure.ServiceNoPermission ->
                    showNote(S.design.capsuleVoiceServiceNeedMic, CapsuleKind.Failed, opensEzer = true, NOTE_LONG_MS)
                is SpeechFailure.Unavailable -> showNote(S.design.capsuleVoiceNotReady, CapsuleKind.Failed, opensEzer = true, NOTE_LONG_MS)
                else -> showNote(VoiceCopy.failure(why), CapsuleKind.Failed, opensEzer = false, NOTE_LONG_MS)
            }
        }
        else -> idleJob?.cancel()
    }
}

internal fun CapsuleController.sendSpoken(text: String, target: CardView?) {
    val kind = target?.let(CapsuleCards::input)?.kind
    if (target == null || kind == null) {
        target?.let(CapsuleCards::conversationOf)?.let { follow = it }
        open()
        refresh()
        inputUi = inputUi.withSpoken(text)
        return
    }
    submit(target, kind, text, CapsuleCards.conversationOf(target), inputUi.followUpMode)
    showNote(CapsuleVoice.sent(kind, text), CapsuleKind.Done, opensEzer = false, NOTE_SENT_MS)
    refresh()
}

internal fun CapsuleController.editSpoken(text: String, into: CardView.Chat?, target: CardView?) {
    if (into != null) pinned = into else target?.let(CapsuleCards::conversationOf)?.let { follow = it }
    open()
    refresh()
    inputUi = inputUi.withSpoken(text)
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
