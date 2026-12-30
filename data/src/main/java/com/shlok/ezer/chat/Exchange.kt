package com.shlok.ezer.chat

import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.core.engine.memory.MemoryNote
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.engine.skills.SkillNote
import com.shlok.ezer.contracts.SteerNote
import com.shlok.ezer.contracts.SteerState
import com.shlok.ezer.contracts.unconsumed
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data

enum class StepState { Ok, Run, Wait, Dim }

data class StepRow(val step: Int, val title: String, val subtitle: String, val state: StepState, val reason: String = "") {
    
    val text: String get() = if (shouldHideRawReason(reason)) title else reason.ifEmpty { title }

    companion object {
        
        internal fun shouldHideRawReason(reason: String): Boolean {
            if (reason.isEmpty()) return false
            return reason.any { it in '\u4e00'..'\u9fa5' } && reason.none { it in '\u3040'..'\u30ff' }
        }
    }
}

sealed interface ExchangeStatus {
    data object Working : ExchangeStatus
    data object WaitingUnlock : ExchangeStatus
    
    data class NeedsTakeover(
        val reason: String, val message: String,
        val item: String? = null, val amount: String? = null, val address: String? = null,
    ) : ExchangeStatus
    data class NeedsInput(val prompt: String, val options: List<String>?) : ExchangeStatus
    
    
    data class NeedsConfirmation(val title: String, val body: String, val key: Int, val taskWide: Boolean = false, val spends: Boolean = false) : ExchangeStatus
    
    data class Paused(val why: String, val resumable: Boolean = true) : ExchangeStatus
    
    data class Queued(val why: String) : ExchangeStatus
    
    data class Done(
        val answer: String, val evidence: String?, val verified: Boolean = true, val note: String? = null,
        val unconfirmed: List<String> = emptyList(), val reviewed: Boolean = true,
    ) : ExchangeStatus {
        val unverifiedLine: String? get() = when {
            unconfirmed.isNotEmpty() -> S.data.chatUnconfirmed(parts = unconfirmed.joinToString(S.data.listSep))
            verified || !reviewed -> null
            else -> note?.let { S.data.chatUnverifiedBecause(reason = it) } ?: S.data.chatUnverified
        }
    }
    data class Failed(val reason: String) : ExchangeStatus
    
    data class Cancelled(val summary: String? = null, val summarizing: Boolean = false) : ExchangeStatus
}

data class Exchange(
    val goal: String,
    val steps: List<StepRow>,
    val status: ExchangeStatus,
    val live: Boolean,
    val runId: String? = null,
    
    val waitingForModel: Boolean = false,
    
    val draft: String? = null,
    
    val memoryNotes: List<MemoryNote> = emptyList(),
    
    val usedMemory: List<String> = emptyList(),
    
    val skillNotes: List<SkillNote> = emptyList(),
    
    val files: List<SharedFile> = emptyList(),
    
    val audios: List<com.shlok.ezer.core.agent.GeneratedAudio> = emptyList(),
    
    val photos: List<com.shlok.ezer.core.agent.GeneratedPhoto> = emptyList(),
    
    val videos: List<com.shlok.ezer.core.agent.GeneratedVideo> = emptyList(),
    
    val miniapps: List<com.shlok.ezer.core.miniapp.MiniAppMark> = emptyList(),
    
    val startedAt: Long = 0L,
    
    val elapsedMs: Long? = null,
    
    val activities: List<RunEvent.Activity> = emptyList(),
    
    val notes: Map<Int, String> = emptyMap(),
    
    val line: String = "",
    
    val seatHolder: String? = null,
    
    val steers: List<SteerNote> = emptyList(),
    
    val keptPage: String? = null,
    
    val keptPageClosed: String? = null,
    val edited: Boolean = false,
    val editHistory: List<String> = emptyList(),
    
    val deskReply: String? = null,
    
    val deskTasks: List<String> = emptyList(),
    
    val deskTool: String? = null,
    
    val callId: String? = null,
    
    val atMs: Long? = null,
    
    val via: String? = null,

    /** Only looks whether a scheduled task may start. It is shown while it runs and is never part of the chat. */
    val checking: Boolean = false,
)

enum class FollowUpMode { Steer, Queue }

fun steerLabel(state: SteerState, paused: Boolean = false): String? = when (state) {
    SteerState.Pending, SteerState.Withdrawn -> null
    SteerState.Received -> (if (paused) S.data.steerReceivedPaused else S.data.steerReceived)
    SteerState.Joined -> S.data.steerJoined
    SteerState.Next -> S.data.steerNext
    SteerState.Cancelled -> S.data.steerCancelled
}

fun steersAroundDraft(steers: List<SteerNote>): Pair<List<SteerNote>, List<SteerNote>> {
    val visible = steers.filterNot { it.state == SteerState.Withdrawn }
    val first = visible.indexOfFirst { it.state.unconsumed }.let { if (it < 0) visible.size else it }
    return visible.take(first) to visible.drop(first)
}
