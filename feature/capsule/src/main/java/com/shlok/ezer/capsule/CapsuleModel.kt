package com.shlok.ezer.capsule

import com.shlok.ezer.cap.web.KeptPage
import com.shlok.ezer.task.ConfirmationCopy
import com.shlok.ezer.i18n.TaskStatusCopy
import com.shlok.ezer.core.agent.RunProgress
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.takeover.Takeover
import com.shlok.ezer.contracts.SteerNote
import com.shlok.ezer.chat.Exchange
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.capsule
import com.shlok.ezer.strings.platform

enum class CapsuleMode {
    Off, DuringTasks, Always;

    companion object {
        val DEFAULT = Always
        fun parse(name: String?): CapsuleMode = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

enum class CapsuleStyle {
    Classic, DynamicIsland;

    companion object {
        val DEFAULT = Classic
        fun parse(name: String?): CapsuleStyle = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

enum class CapsuleIdleOpacity(val percent: Int) {
    P20(20), P40(40), P70(70), P100(100);

    val alpha: Float get() = percent / 100f

    companion object {
        val DEFAULT = P40
        fun snap(percent: Int): CapsuleIdleOpacity = entries.minBy { kotlin.math.abs(it.percent - percent) }
        fun parse(percent: Int): CapsuleIdleOpacity = entries.firstOrNull { it.percent == percent } ?: DEFAULT
    }
}

enum class CapsuleCardScale(val percent: Int) {
    Small(85), Normal(100), Large(115), XLarge(130);

    val factor: Float get() = percent / 100f

    
    fun width(screenWidthDp: Int): Dp = minOf(CardWidth, ((screenWidthDp - 24) / factor).coerceAtLeast(240f / factor).dp)

    companion object {
        val DEFAULT = Normal
        fun parse(percent: Int): CapsuleCardScale = entries.firstOrNull { it.percent == percent } ?: DEFAULT
    }
}

val CardWidth = 322.dp

data class CapsuleRun(
    val key: String,
    val conversationId: String,
    val state: TaskState,
    val stage: Takeover.Stage = Takeover.Stage.None,
    val goal: String = "",
    val exchange: Exchange? = null,
    val queueAhead: Int = -1,
    val queueBehind: Int = 0,
    val runId: String? = null,
    val onScreen: Boolean = false,
    val steers: List<SteerNote> = emptyList(),
)

data class CapsuleInputs(
    val runs: List<CapsuleRun>,
    val mode: CapsuleMode,
    val ezerInForeground: Boolean,
    val screenInteractive: Boolean,
    val serviceAvailable: Boolean,
    val cardOpen: Boolean = false,
    val kept: KeptPage? = null,
    val fullscreen: Boolean = false,
    
    val notices: Int = 0,
    
    val viewing: String? = null,
)

enum class CapsuleKind {
    HandedOver, NeedTakeover, NeedConfirm, NeedAnswer,
    
    NeedStep,
    Held, Running, Done, Failed, Cancelled,
    
    KeptPage,
    
    Notice,
    Idle;

    
    val needsYou: Boolean get() = this == NeedTakeover || this == NeedConfirm || this == NeedAnswer || this == NeedStep

    
    val active: Boolean get() = this != Done && this != Failed && this != Cancelled && this != KeptPage && this != Notice && this != Idle
}

sealed interface CapsuleView {
    data object Hidden : CapsuleView

    
    data class Shown(
        val kind: CapsuleKind,
        val text: String,
        val detail: String? = null,
        val count: Int = 0,
        val needCount: Int = 0,
        val runKey: String? = null,
        val conversationId: String? = null,
        val pill: Boolean = false,
        val widthEpoch: Int = 0,
        /** Using a tool or an app right now, not thinking about the next step. */
        val acting: Boolean = false,
        /** How much is done, 0 to 1, when that is really known. */
        val progress: Float? = null,
    ) : CapsuleView
}

class CapsuleModel(private val reasonLabel: (String) -> String? = { null }) {
    private class Ended(val run: CapsuleRun, val at: Long)

    
    private data class Mark(val key: String, val state: TaskState, val stage: Takeover.Stage)

    
    private val firstSeen = HashMap<String, Long>()
    private val ended = HashMap<String, Ended>()
    
    private val dropped = HashSet<String>()
    
    private val takeoverSince = LinkedHashMap<String, Long>()
    
    private val seen = HashSet<Mark>()
    
    private val unseenRuns = ArrayList<CapsuleRun>()
    
    private var frozenSince: Long? = null
    private var lastRuns: List<CapsuleRun> = emptyList()

    private var shownIdentity: Triple<CapsuleKind, String?, Boolean>? = null
    private var shownText: String? = null
    private var shownAt = 0L
    private var epoch = 0

    
    var nextChangeAt: Long? = null
        private set

    fun update(inputs: CapsuleInputs, now: Long): CapsuleView {
        nextChangeAt = null
        lastRuns = inputs.runs
        val keys = inputs.runs.map { it.key }.toSet()
        inputs.runs.forEach { firstSeen.getOrPut(it.key) { now } }
        if (inputs.cardOpen) {
            if (frozenSince == null) frozenSince = now
        } else frozenSince?.let { since ->
            val paused = now - since
            ended.replaceAll { _, e -> Ended(e.run, e.at + paused) }
            frozenSince = null
        }
        dropped.retainAll(keys)
        inputs.runs.filter { it.state.ended() && it.key !in dropped && it.key !in ended }.forEach {
            ended[it.key] = Ended(it, frozenSince ?: now)
            unseenRuns.removeAll { u -> u.key == it.key }
            unseenRuns.add(0, it)
            while (unseenRuns.size > UNSEEN_KEEP) unseenRuns.removeAt(unseenRuns.lastIndex)
        }
        if (inputs.mode == CapsuleMode.Off) unseenRuns.clear()
        if (inputs.ezerInForeground) inputs.viewing?.let(::viewed)
        if (frozenSince == null) drop(ended.filterValues { now - it.at >= LINGER_MS }.keys)
        firstSeen.keys.retainAll(keys + ended.keys)
        val waiting = inputs.runs.filter { it.state is TaskState.WaitingTakeover && it.stage != Takeover.Stage.None }.map { it.key }
        takeoverSince.keys.retainAll(waiting.toSet())
        waiting.forEach { takeoverSince.getOrPut(it) { now } }
        val marks = needMarks(inputs.runs) + ended.values.map { it.run.mark() }
        seen.retainAll(marks)
        if (inputs.cardOpen) seen += marks

        if (inputs.mode == CapsuleMode.Off || !inputs.serviceAvailable || inputs.fullscreen || inputs.ezerInForeground || !inputs.screenInteractive) {
            shownIdentity = null
            shownText = null
            return CapsuleView.Hidden
        }
        val candidate = activeView(inputs.runs) ?: endedView(now) ?: keptView(inputs.kept) ?: noticeView(inputs) ?: idleView(inputs.mode) ?: run {
            shownIdentity = null
            shownText = null
            return CapsuleView.Hidden
        }
        return throttle(candidate, now)
    }

    
    fun forget(conversationId: String) {
        drop(ended.filterValues { it.run.conversationId == conversationId }.keys)
        viewed(conversationId)
    }

    
    fun viewed(conversationId: String) {
        unseenRuns.removeAll { it.conversationId == conversationId }
    }

    
    fun unseen(): List<CardRun> = unseenRuns.map { r ->
        val (kind, text) = endedLine(r.state)
        CardRun(r, kind, text)
    }

    private fun drop(keys: Set<String>) {
        ended.keys.removeAll(keys)
        dropped += keys
    }

    private fun needMarks(runs: List<CapsuleRun>): Set<Mark> =
        runs.filter { it.state != TaskState.Idle && !it.state.ended() && describe(it).kind.needsYou }.map { it.mark() }.toSet()

    private fun CapsuleRun.mark() = Mark(key, state, stage)

    private fun activeView(runs: List<CapsuleRun>): CapsuleView.Shown? {
        val active = runs.filter { it.state != TaskState.Idle && !it.state.ended() }
        if (active.isEmpty()) return null
        val described = active.map { it to describe(it) }
        val (top, line) = described.minWith(order)
        val count = active.size
        val needCount = described.count { it.second.kind.needsYou }
        var detail: String? = null
        val text = when {
            line.kind == CapsuleKind.HandedOver -> {
                val behind = spot(top)?.second ?: described.count { it.first !== top && it.second.kind == CapsuleKind.NeedTakeover }
                detail = if (behind > 0) S.capsule.behind(behind = behind)
                    else listOfNotNull(line.reason, S.capsule.thenTapRight).joinToString(" · ")
                line.text
            }
            count >= 2 && needCount > 0 -> S.capsule.needOfTotal(waiting = needCount, total = count)
            count >= 2 -> S.capsule.ofTotal(state = line.text, total = count)
            else -> line.text
        }
        val pill = line.kind.needsYou && described.any { (r, l) -> l.kind.needsYou && r.mark() !in seen }
        val running = top.state as? TaskState.Running
        return CapsuleView.Shown(
            line.kind, text, detail, count, needCount, top.key, top.conversationId, pill = pill,
            acting = running?.tool != null || running?.mcpConnector != null, progress = running?.progress?.let(::share),
        )
    }

    
    private fun endedView(now: Long): CapsuleView.Shown? {
        val last = ended.values.maxByOrNull { it.at } ?: return null
        val age = (frozenSince ?: now) - last.at
        val pill = age < PILL_MS && last.run.mark() !in seen
        if (frozenSince == null) later(last.at + if (pill) PILL_MS else LINGER_MS)
        val (kind, text) = endedLine(last.run.state)
        return CapsuleView.Shown(kind, text, runKey = last.run.key, conversationId = last.run.conversationId, pill = pill)
    }

    private fun endedLine(s: TaskState): Pair<CapsuleKind, String> = when (s) {
        is TaskState.Succeeded -> CapsuleKind.Done to S.capsule.doneTap
        is TaskState.Failed -> CapsuleKind.Failed to S.capsule.failedTap
        else -> CapsuleKind.Cancelled to S.capsule.stopped
    }

    
    fun cardRuns(): List<CardRun> {
        val active = lastRuns.filter { it.state != TaskState.Idle && !it.state.ended() }
            .map { it to describe(it) }
            .sortedWith(order)
        val activeKeys = active.map { it.first.key }.toSet()
        return active.map { (r, line) ->
            val (ahead, behind) = spot(r) ?: (0 to 0)
            val timed = line.kind == CapsuleKind.Running || line.kind == CapsuleKind.Held
            CardRun(r, line.kind, line.text, startedAt = if (timed) firstSeen[r.key] else null, ahead = ahead, behind = behind)
        } + ended.values.filter { it.run.key !in activeKeys }.sortedByDescending { it.at }.map { e ->
            val (kind, text) = endedLine(e.run.state)
            CardRun(e.run, kind, text)
        }
    }

    
    fun cardRunOf(r: CapsuleRun): CardRun {
        if (r.state.ended()) {
            val (kind, text) = endedLine(r.state)
            return CardRun(r, kind, text)
        }
        val line = describe(r)
        return CardRun(r, line.kind, line.text, ahead = r.queueAhead.coerceAtLeast(0), behind = r.queueBehind)
    }

    
    private val order = compareBy<Pair<CapsuleRun, Line>>(
        { it.second.kind.ordinal }, { spot(it.first)?.first ?: Int.MAX_VALUE }, { firstSeen[it.first.key] ?: 0L },
    )

    
    private fun spot(r: CapsuleRun): Pair<Int, Int>? {
        if (r.queueAhead >= 0) return r.queueAhead to r.queueBehind
        val queue = takeoverSince.keys.toList()
        val i = queue.indexOf(r.key)
        return if (i < 0) null else i to queue.size - 1 - i
    }

    
    private fun keptView(kept: KeptPage?): CapsuleView.Shown? =
        kept?.let { CapsuleView.Shown(CapsuleKind.KeptPage, KEPT, conversationId = it.conversationId, pill = true) }

    
    private fun noticeView(inputs: CapsuleInputs): CapsuleView.Shown? =
        if (inputs.mode == CapsuleMode.Always && inputs.notices > 0) CapsuleView.Shown(CapsuleKind.Notice, "", count = inputs.notices) else null

    private fun idleView(mode: CapsuleMode): CapsuleView.Shown? =
        if (mode == CapsuleMode.Always) CapsuleView.Shown(CapsuleKind.Idle, "") else null

    
    private fun throttle(v: CapsuleView.Shown, now: Long): CapsuleView.Shown {
        val identity = Triple(v.kind, v.runKey, v.pill)
        if (identity != shownIdentity) {
            shownIdentity = identity
            shownText = v.text
            shownAt = now
            epoch++
            return v.copy(widthEpoch = epoch)
        }
        if (v.text != shownText) {
            if (now - shownAt >= MIN_SENTENCE_MS) {
                shownText = v.text
                shownAt = now
            } else {
                later(shownAt + MIN_SENTENCE_MS)
            }
        }
        return v.copy(text = shownText ?: v.text, widthEpoch = epoch)
    }

    private fun later(at: Long) {
        nextChangeAt = nextChangeAt?.coerceAtMost(at) ?: at
    }

    private class Line(val kind: CapsuleKind, val text: String, val reason: String? = null)

    private fun describe(r: CapsuleRun): Line = when (val s = r.state) {
        is TaskState.WaitingTakeover -> when (r.stage) {
            Takeover.Stage.HandedOver -> Line(CapsuleKind.HandedOver, HANDED_OVER, reasonLabel(s.reason))
            Takeover.Stage.Waiting -> Line(
                CapsuleKind.NeedTakeover,
                S.capsule.needsYou(reason = reasonLabel(s.reason) ?: oneLine(s.message).ifEmpty { S.capsule.handleIt }),
            )
            Takeover.Stage.None -> Line(CapsuleKind.Running, CONTINUING)
        }
        is TaskState.WaitingConfirmation -> Line(CapsuleKind.NeedConfirm, S.capsule.needsOk(action = ConfirmationCopy.actionLabel(s.request.action)))
        is TaskState.WaitingInput -> Line(CapsuleKind.NeedAnswer, S.capsule.asks(question = oneLine(s.prompt)))
        is TaskState.Held -> if (s.reason.needsYou) Line(CapsuleKind.NeedStep, S.capsule.needsYou(reason = oneLine(s.reason.why).ifEmpty { S.capsule.handleIt }))
        else Line(CapsuleKind.Held, oneLine(s.reason.why).let { if (it.isEmpty()) S.capsule.hold else S.capsule.holdWhy(reason = it) })
        is TaskState.Running -> Line(CapsuleKind.Running, runningText(s))
        else -> Line(CapsuleKind.Running, THINKING)
    }

    companion object {
        const val MIN_SENTENCE_MS = 1_500L
        
        const val PILL_MS = 4_000L
        
        const val LINGER_MS = 10_000L
        
        const val UNSEEN_KEEP = 1
        val HANDED_OVER: String get() = S.capsule.youHandle
        val THINKING: String get() = S.capsule.thinking
        val PREPARING: String get() = S.platform.runtimePreparing
        val CONTINUING: String get() = S.capsule.continuing
        val KEPT: String get() = S.capsule.keptCapsule

        
        fun runningText(s: TaskState.Running): String {
            s.mcpConnector?.let { return TaskStatusCopy.callingMcp(it) }
            s.progress?.let { return progressText(it) }
            val said = listOfNotNull(s.narration, s.reason).map(::oneLine).firstOrNull { it.isNotEmpty() }
            return said ?: if (s.step == 0) PREPARING else THINKING
        }

        /** Only a real count makes a share. Steps without a total say nothing about the end. */
        fun share(p: RunProgress): Float? {
            val (done, total) = when (p) {
                is RunProgress.Replay -> p.step to p.total
                is RunProgress.Task -> (p.done ?: return null) to (p.total ?: return null)
                is RunProgress.Batch, is RunProgress.WaitingForApp -> return null
            }
            return if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
        }

        fun progressText(p: RunProgress): String = when (p) {
            is RunProgress.Replay -> S.capsule.replay(step = p.step, total = p.total)
            is RunProgress.Batch -> S.capsule.batch(steps = p.steps)
            is RunProgress.Task -> TaskStatusCopy.progress(p)
            is RunProgress.WaitingForApp -> S.platform.progressWaitingApp(app = p.app)
        }

        
        private fun oneLine(s: String) = s.replace(Regex("\\s+"), " ").trim()

        private fun TaskState.ended() = this is TaskState.Succeeded || this is TaskState.Failed || this == TaskState.Cancelled
    }
}

object CapsuleFade {
    const val IDLE_MS = 3_000L
    const val BALL = 0.4f

    
    fun alpha(kind: CapsuleKind, needCount: Int, pill: Boolean, idleFor: Long, idleAlpha: Float = BALL): Float = when {
        pill || kind.needsYou || needCount > 0 || kind == CapsuleKind.HandedOver -> 1f
        idleFor < IDLE_MS -> 1f
        else -> idleAlpha
    }
}
