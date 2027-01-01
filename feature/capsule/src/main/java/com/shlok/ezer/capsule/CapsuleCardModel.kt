package com.shlok.ezer.capsule

import com.shlok.ezer.cap.web.KeptPage
import com.shlok.ezer.task.ConfirmationCopy
import com.shlok.ezer.task.ConfirmationNotifier
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.i18n.TaskStatusCopy
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.Strings
import com.shlok.ezer.strings.capsule
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.taskEngine

data class CardRun(
    val run: CapsuleRun,
    val kind: CapsuleKind,
    val line: String,
    val startedAt: Long? = null,
    val ahead: Int = 0,
    val behind: Int = 0,
)

sealed interface CardView {
    
    data class Detail(val run: CardRun, val content: CardContent) : CardView

    
    data class Chat(
        val conversationId: String?,
        val run: CardRun? = null,
        val content: CardContent? = null,
        val title: String? = null,
        val fresh: Boolean = false,
        
        val current: Boolean = false,
    ) : CardView {
        
        val target: String? get() = if (fresh) null else conversationId
    }

    
    data class Kept(val page: KeptPage) : CardView
}

enum class CardInputKind { Steer, Answer, Continue, Start }

data class CardInput(val hint: String, val kind: CardInputKind)

sealed interface CardContent {
    
    data class Working(val steps: List<String>) : CardContent

    
    data class Takeover(val need: String, val body: String, val queueLine: String?, val canTakeOver: Boolean) : CardContent

    
    
    data class Confirm(val title: String, val body: String, val key: Int, val taskWide: Boolean = false, val spends: Boolean = false) : CardContent

    
    data class Question(val prompt: String, val options: List<String>) : CardContent

    
    data class Held(val why: String, val resumable: Boolean) : CardContent

    
    data class Result(val kind: CapsuleKind) : CardContent
}

object CapsuleCards {
    
    const val STEPS = 50

    val QUEUED_AHEAD: String get() = S.capsule.cardQueuedAhead

    
    fun of(runs: List<CardRun>, follow: String? = null, idle: CardView.Chat? = null, kept: KeptPage? = null): CardView? {
        val pick = follow?.let { f ->
            runs.firstOrNull { it.run.conversationId == f && it.kind.active } ?: runs.firstOrNull { it.run.conversationId == f }
        } ?: runs.firstOrNull()
        val elsewhere = idle?.current == true && pick != null && !pick.kind.active && pick.run.conversationId != idle.conversationId &&
            pick.run.conversationId != follow
        if (elsewhere) return idle
        pick ?: return kept?.let(CardView::Kept) ?: idle
        return if (taskCard(pick)) CardView.Detail(pick, content(pick))
            else CardView.Chat(pick.run.conversationId, pick, content(pick))
    }

    
    /** The task of [card] as it is now, never another one. What was said to a task belongs to it, whatever asks meanwhile. */
    fun again(card: CardView, runs: List<CardRun>): CardView {
        val id = conversationOf(card) ?: return card
        val same = runs.filter { it.run.conversationId == id }
        return if (same.isEmpty()) CardView.Chat(id) else of(same, follow = id) ?: card
    }

    /** What the card shows while the user writes on it: the same conversation as before, also when another task asks something. */
    fun held(shown: CardView, runs: List<CardRun>): CardView {
        val id = conversationOf(shown)
        return if (shown is CardView.Chat && shown.run == null && runs.none { it.run.conversationId == id && it.kind.active }) shown
            else if (runs.none { it.run.conversationId == id }) CardView.Chat(id)
            else of(runs, follow = id) ?: shown
    }

    fun taskCard(r: CardRun): Boolean = r.kind.active && r.run.onScreen

    val HINT_STEER: String get() = S.design.chatPlaceholderBusy
    val HINT_ANSWER: String get() = S.capsule.cardHintAnswer
    val HINT_CONTINUE: String get() = S.capsule.cardHintContinue
    val HINT_START: String get() = S.design.chatEmptyPrompt

    
    fun input(card: CardView): CardInput? = when (card) {
        is CardView.Chat -> card.content?.let(::inputFor) ?: CardInput(HINT_START, CardInputKind.Start).takeIf { card.run == null }
        is CardView.Detail -> inputFor(card.content)
        is CardView.Kept -> null
    }

    /**
     * Words from the assistant panel belong to a task that is at work or asks something. Everything else is a new request with a
     * chat of its own: nobody sees the last chat while they speak, and what was asked there must not be done again.
     */
    fun handedIn(runs: List<CardRun>, follow: String?): Pair<CardView, CardInputKind> {
        val card = of(runs.filter { it.kind.active }, follow)
        val kind = card?.let(::input)?.kind
        return if (card != null && (kind == CardInputKind.Steer || kind == CardInputKind.Answer)) card to kind else CardView.Chat(null, fresh = true) to CardInputKind.Start
    }

    private fun inputFor(content: CardContent): CardInput? = when (content) {
        is CardContent.Working, is CardContent.Held -> CardInput(HINT_STEER, CardInputKind.Steer)
        is CardContent.Question -> CardInput(HINT_ANSWER, CardInputKind.Answer)
        is CardContent.Result -> CardInput(HINT_CONTINUE, CardInputKind.Continue)
        is CardContent.Takeover, is CardContent.Confirm -> null
    }

    
    fun conversationOf(card: CardView): String? = when (card) {
        is CardView.Detail -> card.run.run.conversationId
        is CardView.Chat -> card.run?.run?.conversationId ?: card.target
        is CardView.Kept -> card.page.conversationId
    }

    
    fun stopKey(card: CardView): String? {
        val (run, content) = when (card) {
            is CardView.Detail -> card.run to card.content
            is CardView.Chat -> (card.run ?: return null) to (card.content ?: return null)
            is CardView.Kept -> return null
        }
        val live = content is CardContent.Working || content is CardContent.Question || content is CardContent.Held
        return run.run.key.takeIf { live }
    }

    fun content(r: CardRun): CardContent {
        val ex = r.run.exchange
        return when (val s = r.run.state) {
            is TaskState.WaitingTakeover -> CardContent.Takeover(
                need = r.line,
                body = listOfNotNull(s.message.trim().ifEmpty { null }, TaskStatusCopy.paymentLines(s.item, s.amount, s.address)).joinToString("\n"),
                queueLine = when {
                    r.ahead > 0 -> QUEUED_AHEAD
                    r.behind > 0 -> S.capsule.behind(behind = r.behind)
                    else -> null
                },
                canTakeOver = r.ahead == 0 && r.kind == CapsuleKind.NeedTakeover,
            )
            is TaskState.WaitingConfirmation -> (ex?.status as? ExchangeStatus.NeedsConfirmation)
                ?.let { CardContent.Confirm(it.title, it.body, it.key, it.taskWide, it.spends) }
                ?: CardContent.Confirm(
                    ConfirmationCopy.title(s.request), ConfirmationCopy.detail(s.request, s.copyName ?: s.request.app),
                    ConfirmationNotifier.requestKey(s), s.taskWide, s.request.spends,
                )
            is TaskState.WaitingInput -> CardContent.Question(s.prompt.trim(), s.options.orEmpty().filter(String::isNotBlank))
            is TaskState.Held -> CardContent.Held(s.reason.why.trim().ifEmpty { S.capsule.hold }, s.reason.resumable)
            is TaskState.Succeeded -> CardContent.Result(CapsuleKind.Done)
            is TaskState.Failed -> CardContent.Result(CapsuleKind.Failed)
            TaskState.Cancelled -> CardContent.Result(CapsuleKind.Cancelled)
            else -> CardContent.Working(steps(ex, r.line))
        }
    }

    
    fun steps(ex: Exchange?, line: String): List<String> {
        val done = ex?.steps.orEmpty().map { it.text }
        val all = if (line.isNotBlank() && done.lastOrNull() != line) done + line else done
        return all.takeLast(STEPS)
    }

    
    fun status(kind: CapsuleKind): String = when (kind) {
        CapsuleKind.HandedOver -> S.capsule.handedOver
        CapsuleKind.NeedTakeover -> S.device.takeoverTitle
        CapsuleKind.NeedConfirm -> S.taskEngine.chatWaitApproval
        CapsuleKind.NeedAnswer -> S.taskEngine.chatWaitAnswer
        CapsuleKind.NeedStep -> S.device.takeoverTitle
        CapsuleKind.Held -> S.capsule.hold
        CapsuleKind.Running -> S.capsule.running
        CapsuleKind.Done -> S.capsule.done
        CapsuleKind.Failed -> S.design.capsuleFailed
        CapsuleKind.Cancelled -> S.capsule.stopped
        CapsuleKind.KeptPage -> S.capsule.keptCapsule
        CapsuleKind.Notice -> S.capsule.noticeHintTitle
        CapsuleKind.Idle -> Strings.assistant
    }

    
    fun showsScreen(content: CardContent): Boolean =
        content is CardContent.Working || content is CardContent.Takeover || content is CardContent.Held
}
