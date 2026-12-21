package com.shlok.ezer.chat.ui

import com.shlok.ezer.R
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.chat.SharedDraft
import com.shlok.ezer.cap.sandbox.SharedFile
import com.shlok.ezer.cap.sandbox.AttachmentFailure
import com.shlok.ezer.core.agent.QuoteMessage
import com.shlok.ezer.core.agent.NoticeTurn
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.learn.memory.MemoryNote
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.learn.skills.SkillNote
import com.shlok.ezer.settings.Problem
import com.shlok.ezer.takeover.Takeover
import com.shlok.ezer.contracts.SteerNote
import com.shlok.ezer.contracts.SteerState
import com.shlok.ezer.contracts.QueuedFollowUp
import com.shlok.ezer.core.agent.AttachedPage
import com.shlok.ezer.core.screen.user.UserScreenMessage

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
    
    
    data class NeedsConfirmation(val title: String, val body: String, val key: Int, val taskWide: Boolean = false) : ExchangeStatus
    
    data class Paused(val why: String, val resumable: Boolean = true) : ExchangeStatus
    
    data class Queued(val why: String) : ExchangeStatus
    
    data class Done(
        val answer: String, val evidence: String?, val verified: Boolean = true, val note: String? = null,
        val unconfirmed: List<String> = emptyList(), val reviewed: Boolean = true,
    ) : ExchangeStatus {
        val unverifiedLine: String? get() = when {
            unconfirmed.isNotEmpty() -> tr(R.string.chat_unconfirmed, unconfirmed.joinToString(tr(R.string.list_sep)))
            verified || !reviewed -> null
            else -> note?.let { tr(R.string.chat_unverified_because, it) } ?: tr(R.string.chat_unverified)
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
)

val Exchange.recordedRun: String? get() = runId?.takeUnless { it.startsWith(NoticeTurn.RUN_PREFIX) || it.startsWith(DeskChatOps.RUN_PREFIX) }

val Exchange.deskCards: List<String> get() = if (goal.isEmpty()) deskTasks.drop(1) else deskTasks

val Exchange.deskRef: String? get() = if (goal.isEmpty()) deskTasks.firstOrNull() else null

internal fun deskReplyShown(ex: Exchange): Boolean =
    ex.deskReply != null && (ex.status == ExchangeStatus.Working || ex.deskReply.isNotBlank() || ex.status is ExchangeStatus.Failed)

fun steerLabel(state: SteerState, paused: Boolean = false): String? = when (state) {
    SteerState.Pending, SteerState.Withdrawn -> null
    SteerState.Received -> tr(if (paused) R.string.steer_received_paused else R.string.steer_received)
    SteerState.Joined -> tr(R.string.steer_joined)
    SteerState.Next -> tr(R.string.steer_next)
    SteerState.Cancelled -> tr(R.string.steer_cancelled)
}

internal fun editableSteer(text: String): Boolean = !UserScreenMessage.has(text) && AttachedPage.parse(text).page == null

data class PendingAttachment(
    val uri: String,
    val name: String,
    val size: Long,
    val photo: Boolean = AttachmentMessage.isPhoto(name),
    val workspaceConversationId: String? = null,
    val workspacePath: String? = null,
)

enum class PipMode { Running, NeedsYou, Done }

data class PipUi(
    val visible: Boolean = false,
    val mode: PipMode = PipMode.Running,
    val expanded: Boolean = false,
    val closed: Boolean = false,
)

enum class ComposerMode {
    
    Idle,
    
    Busy,
    
    Answer,
}

enum class FollowUpMode { Steer, Queue }

data class ChatUi(
    val conversationId: String? = null,
    val exchanges: List<Exchange> = emptyList(),
    
    val projectId: String? = null,
    
    val mainModel: MainModelUi = MainModelUi(),
    
    val blocked: List<Problem>? = null,
    val pip: PipUi = PipUi(),
    val composer: ComposerMode = ComposerMode.Idle,
    
    val queued: List<QueuedFollowUp> = emptyList(),
    
    val deskTasks: List<com.shlok.ezer.core.frontdesk.DeskTaskView> = emptyList(),
    val takeoverStage: Takeover.Stage = Takeover.Stage.None,
    
    val attachEnabled: Boolean = false,
    val input: String = "",
    val attachments: List<PendingAttachment> = emptyList(),
    
    val importing: Boolean = false,
    
    val rejectedAttachments: List<AttachmentFailure> = emptyList(),
    
    val overLimit: Int = 0,
    
    val sharedDraft: SharedDraft? = null,
    
    val pendingSharedDraft: SharedDraft? = null,
    
    val quote: QuoteMessage.Quote? = null,
    /** Active in-place edit session for a previously sent user message (`u<turn>`). */
    val editing: EditingMessage? = null,
)

data class ComposerDraft(
    val input: String = "",
    val attachments: List<PendingAttachment> = emptyList(),
    val quote: QuoteMessage.Quote? = null,
    val sharedDraft: SharedDraft? = null,
    val importing: Boolean = false,
    val rejected: List<AttachmentFailure> = emptyList(),
    val overLimit: Int = 0,
    val projectId: String? = null,
) {
    val hasContent: Boolean get() = input.isNotEmpty() || attachments.isNotEmpty() || quote != null || importing || rejected.isNotEmpty()
    fun applyTo(ui: ChatUi) = ui.copy(input = input, attachments = attachments, quote = quote,
        sharedDraft = sharedDraft, importing = importing,
        rejectedAttachments = rejected, overLimit = overLimit, projectId = projectId ?: ui.projectId)
}

internal fun ChatUi.draft() = ComposerDraft(input, attachments, quote, sharedDraft,
    importing, rejectedAttachments, overLimit, projectId)

data class EditingMessage(
    val turnIndex: Int,
    val originalGoal: String,
    val previewText: String,
    val hasLaterTurns: Boolean,
    val hasReply: Boolean,
    val hasNonTextPayload: Boolean,
    val stashedDraft: ComposerDraft,
)

internal fun ChatUi.rebuildForConversation(
    conversationId: String?,
    exchanges: List<Exchange> = emptyList(),
    takeoverStage: Takeover.Stage = Takeover.Stage.None,
    input: String = "",
    sharedDraft: SharedDraft? = null,
    attachments: List<PendingAttachment> = emptyList(),
    projectId: String? = null,
) = copy(
    conversationId = conversationId,
    exchanges = exchanges,
    projectId = projectId,
    blocked = null,
    pip = PipUi(),
    composer = ComposerMode.Idle,
    input = input,
    queued = emptyList(),
    deskTasks = emptyList(),
    takeoverStage = takeoverStage,
    attachments = attachments,
    importing = false,
    rejectedAttachments = emptyList(),
    overLimit = 0,
    sharedDraft = sharedDraft,
    pendingSharedDraft = null,
    quote = null,
    editing = null,
)
