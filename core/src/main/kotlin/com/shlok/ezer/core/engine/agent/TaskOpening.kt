package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.batch.BatchRunner
import com.shlok.ezer.core.engine.agent.context.ContextBudget
import com.shlok.ezer.core.engine.agent.context.ContextBuilder
import com.shlok.ezer.core.engine.agent.context.Conversation
import com.shlok.ezer.core.engine.agent.context.GuideRecommender
import com.shlok.ezer.core.engine.agent.context.SystemPrompt
import com.shlok.ezer.core.engine.agent.context.UserScreenTurns
import com.shlok.ezer.core.engine.agent.talk.NoticeTurn
import com.shlok.ezer.core.engine.agent.talk.UserWords
import com.shlok.ezer.core.engine.knowledge.AppCandidates
import com.shlok.ezer.core.engine.knowledge.ChannelAdvisor
import com.shlok.ezer.core.engine.knowledge.KnowledgeEntry
import com.shlok.ezer.core.engine.knowledge.toolsNote
import com.shlok.ezer.core.engine.memory.MemoryContext
import com.shlok.ezer.core.engine.memory.ProfileContext
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.proactive.ObservedContext
import com.shlok.ezer.core.general.HISTORY_READ
import com.shlok.ezer.core.general.VIEW_USER_SCREEN
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.engine.prompt.PromptVersion
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/** How long each part of the start of a task took. */
internal class StartClock(private val now: () -> Long) {
    private var marks: MutableList<Pair<String, Long>>? = mutableListOf("start" to now())
    fun mark(name: String) { marks?.add(name to now()) }

    /** Once, before the model is asked for the first time. */
    fun report(): String? {
        mark("ask")
        return marks?.zipWithNext { (_, from), (name, to) -> "$name=${to - from}" }?.joinToString(",").also { marks = null }
    }
}

/** Which tools the model may use. That can grow while the task goes on, but only then does the system prompt change. */
internal class ToolOffer(private val loop: AgentLoop) {
    private val tools = loop.tools
    private val batch = listOfNotNull(BatchRunner.spec(tools.batchable()).takeIf { loop.flags.batchSteps })
    private var open = tools.expanded
    var current: List<ToolSpec> = emptyList()
        private set

    private fun has(use: ToolSpec): Boolean = when (tools.verb(use.name)) {
        Verb.RequestConfirmation -> loop.confirmations != null
        Verb.AskForList -> loop.confirmations != null && SystemPrompt.asksFirst(loop.approvals.mode(), loop.provenance)
        Verb.MemorySearch, Verb.MemorySave, Verb.MemoryEdit -> loop.memory != null
        else -> true
    }

    /** Notes which prompt this task runs with. Returns the names of all tools there could be. */
    fun recordPromptVersion(): List<String> {
        val all = tools.offeredNow(batch, all = true).filter(::has)
        loop.emit(RunEvent.PromptVersion(loop.now(), PromptVersion.of(loop.systemPrompt(all, all = true), all)))
        return all.map { it.name }
    }

    fun refresh() {
        val offer = tools.offeredNow(batch).filter(::has)
        if (offer == current) return
        current = offer
        loop.caller.systemPrompt = loop.systemPrompt(offer)
        (tools.expanded - open).forEach { loop.emit(RunEvent.State(loop.now(), "tools_opened", it)) }
        open = tools.expanded
    }
}

/** Gathers what a model has to know before its first step. */
internal class TaskOpening private constructor(private val loop: AgentLoop, private val clock: StartClock, val screens: UserScreenTurns) {
    private val tools = loop.tools
    val ctx = ContextBuilder(ContextBudget.forWindow(loop.model.capabilities.contextTokens), zone = loop.zone)

    /** The user's message as the model reads it. */
    lateinit var task: String private set

    /** What of it the user wrote themselves. */
    lateinit var words: String private set
    lateinit var priorTurns: List<Turn> private set
    private var shown: UserScreenTurns.Rendered? = null
    private var memory: String? = null

    /** By package. */
    var appNames: Map<String, String> = emptyMap()
        private set
    val history = mutableListOf<Message>()

    /** What the user asked for earlier. An answer may well refer to it. */
    val earlierGoals: List<String> get() = priorTurns.filterNot(NoticeTurn::isNotice).map { it.userText }

    private suspend fun read(raw: String, earlier: List<Turn>) {
        val shown = screens.render(raw).also { shown = it }
        task = shown?.said ?: raw
        loop.taskText = task
        words = UserWords.typed(shown?.words ?: raw, tools)
        priorTurns = screens.collapse(earlier).map { t -> t.copy(outcome = tools.secrets.hide(t.outcome), result = t.result?.let(tools.secrets::hide)) }
        noteWords(shown?.words ?: raw, earlier)
        remember()
    }

    /** What the user said counts when it has to be known whether they wanted something. What others wrote does not. */
    private fun noteWords(said: String, earlier: List<Turn>) {
        val heard = tools.utterances ?: return
        (earlierGoals + loop.deskWords).forEach { heard.addEarlier(UserWords.said(it, tools)) }
        val (proposal, yes) = earlier.takeLast(2).takeIf { it.size == 2 } ?: listOf(null, null)
        if (proposal != null && yes != null && !NoticeTurn.tainted(earlier) && loop.observed == null) {
            heard.addPreviousConfirmation(UserWords.said(yes.userText, tools), proposal.outcome, proposal.status)
        }
        heard.add(UserWords.said(said, tools))
    }

    private suspend fun remember() {
        loop.usedMemory = emptyList()
        val store = loop.memory?.takeIf { it.reloadIfNeeded() } ?: return
        val block = MemoryContext.build(
            store.items.value, PageValues.plain(task), priorTurns.lastOrNull()?.userText?.let(PageValues::plain), tools.legacy::rewrite,
            mode = MemoryContext.Mode.Auto, contextTokens = loop.model.capabilities.contextTokens,
        )
        memory = block.message ?: return
        loop.usedMemory = block.usedIds
        store.markUsed(block.usedIds)
        loop.emit(RunEvent.MemoryUsed(loop.now(), block.usedIds))
    }

    private suspend fun write() {
        val apps = orElse(emptyList()) { loop.installedApps() }
        appNames = apps.toMap()
        clock.mark("apps")
        val about = PageValues.plain(task)
        val known = loop.knowledge?.matchTask(about, Int.MAX_VALUE, apps).orEmpty()
        clock.mark("knowledge")
        loop.stages?.prepare(words, apps, known)
        clock.mark("stages")
        val candidates = AppCandidates.resolve(
            about, apps, loop.appKinds, covered = known.flatMap { it.packages }.toSet(), otherNames = known.flatMap { listOf(it.display, it.name) + it.aliases },
        )
        if (candidates.isNotEmpty()) loop.emit(RunEvent.State(loop.now(), AgentLoop.APP_CANDIDATES_STATE, candidates.joinToString(",") { it.pkg }))
        clock.mark("candidates")
        val start = ctx.start(
            task,
            priorTurns = Conversation.context(priorTurns)?.let { (it.parts.single() as Part.Text).text }
                ?.let { if (offers(HISTORY_READ)) Feedback.format("history_hint", "turns" to it) else it },
            memory = listOfNotNull(ProfileContext.render(loop.profileSnapshot), memory).joinToString("\n\n").ifEmpty { null },
            observed = loop.observed,
            deskNote = loop.deskNote,
            taskSource = taskSourceNote(loop.provenance.origin),
            channel = listOfNotNull(channels(known), AppCandidates.line(candidates)).joinToString("\n").ifEmpty { null },
            knowledge = known, knowledgeNote = toolsNote(tools.scriptsOffered()), withLinks = loop.flags.deepLinks,
            miniapps = loop.miniapps,
            skillsIndex = loop.skills?.takeIf { loop.recommendSkills }?.let { GuideRecommender.index(it, about, loop.model.capabilities.contextTokens) },
            taskImages = shown?.images.orEmpty(), screens = shown?.details.orEmpty(),
        )
        history += start.messages
        clock.mark("context")
        loop.observed?.let { loop.emit(RunEvent.State(loop.now(), ObservedContext.RUN_STATE, it.length.toString())) }
        start.knowledge.forEach(::used)
    }

    /** Whether there is an app for the task, or a website will do. */
    private suspend fun channels(known: List<KnowledgeEntry>): String? {
        val facts = loop.channelFacts?.takeIf { loop.knowledge != null } ?: return null
        return orElse(null) { facts() }?.let { ChannelAdvisor.line(known, tools.skillCatalog, it) }
    }

    /** The model got to read [e]. */
    fun used(e: KnowledgeEntry) {
        if (e.trial) loop.emit(RunEvent.State(loop.now(), "knowledge_trial_used", e.name))
        if (loop.flags.deepLinks) tools.allowLinks(e)
    }

    private fun offers(tool: String) = tools.definitions().any { it.name == tool }
    private inline fun <T> orElse(other: T, read: () -> T): T = try { read() } catch (e: CancellationException) { throw e } catch (_: Exception) { other }

    companion object {
        suspend fun read(loop: AgentLoop, raw: String, earlier: List<Turn>, clock: StartClock): TaskOpening {
            val tools = loop.tools
            val canAsk = !tools.seesImages && tools.vision != null && tools.definitions().any { it.name == VIEW_USER_SCREEN }
            val screens = UserScreenTurns(loop.userScreens, loop.zone, tools.seesImages, canAsk, { tools.modelImage(it, null) }, tools::noteUserScreen, tools.secrets::hide)
            loop.user.answerText = screens::asText
            return TaskOpening(loop, clock, screens).also { it.read(raw, earlier); clock.mark("opening") }
        }

        /** After the tools are known: what the model reads depends on them. */
        suspend fun write(opening: TaskOpening) = opening.write()
    }
}

internal fun taskSourceNote(origin: RunOrigin): String? = when (origin) {
    RunOrigin.Mcp -> Feedback["task_source.mcp"]
    RunOrigin.Trigger -> Feedback["task_source.trigger"]
    RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Child -> null
}
