package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.context.ScreenElementTable
import com.shlok.ezer.core.engine.agent.loop.KnowledgeLookup
import com.shlok.ezer.core.engine.agent.loop.Notice
import com.shlok.ezer.core.engine.agent.loop.NoticePolicy
import com.shlok.ezer.core.engine.agent.loop.ReplyCalls
import com.shlok.ezer.core.engine.agent.model.StepTrack
import com.shlok.ezer.core.engine.agent.model.ask
import com.shlok.ezer.core.engine.agent.progress.CompletionPlanBlock
import com.shlok.ezer.core.engine.agent.say.LeakedToolCall
import com.shlok.ezer.core.engine.agent.talk.UserWords
import com.shlok.ezer.core.engine.general.answer
import com.shlok.ezer.core.engine.knowledge.KnowledgeEntry
import com.shlok.ezer.core.engine.knowledge.toolsNote
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.engine.screen.map.ScreenMapRender
import com.shlok.ezer.core.engine.screen.session.interfaces
import com.shlok.ezer.core.learn.replay.RouteAnchors
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.PlaceKind
import com.shlok.ezer.core.screen.observation.tag
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.JsonObject

/** What is said in a task: between the user, the app and the model. [history] is what the model gets to read. */
internal class TaskTalk(private val loop: AgentLoop, private val inbox: RunInbox?, private val offer: ToolOffer, private val opening: TaskOpening) {
    private val tools = loop.tools
    private val ctx = opening.ctx
    val task: String get() = opening.task
    val history: MutableList<Message> = opening.history

    /** What the user wrote last, in their own words. */
    var latestWords = opening.words
        private set

    /** Where the last step was. */
    var place: Place? = null

    /** The answer to this step was cut off by the user, so nothing more of it is shown. */
    @Volatile private var interruptedStep = 0
    private val visited = HashSet<String>()
    val steered: Boolean get() = inbox?.hasSteers() == true

    fun tell(source: String, text: String) { history += ctx.notice(source, text) }
    fun tell(notice: Notice) = tell(notice.source, notice.text)

    /** False when the user wrote something in the last moment: then the task is not over yet. */
    fun close(): Boolean = inbox?.closeUnlessSteered() != false

    suspend fun takeSteers(): Boolean = add(inbox?.takeSteers().orEmpty())

    private suspend fun add(steers: List<RunInbox.UserSteer>): Boolean {
        for (steer in steers) {
            val shown = opening.screens.render(steer.text)
            UserWords.typed(shown?.words ?: steer.text, tools).let { if (it.isNotBlank()) latestWords = it }
            history += Message(Role.User, listOf(Part.Text("${AgentLoop.STEER_MARKER}\n${shown?.said ?: steer.text}")) + shown?.images.orEmpty(), Author.User)
            shown?.details?.forEach { (source, body) -> history += ctx.userScreen(source, body) }
            tools.utterances?.add(UserWords.said(shown?.words ?: steer.text, tools))
            loop.emit(RunEvent.State(loop.now(), RunEvent.State.STEER_RECEIVED, loop.detail(steer.messageId)))
        }
        return steers.isNotEmpty()
    }

    /** An answer was complete when the user wrote again: it stays as said, and the task goes on with the new words. */
    suspend fun goOnAfterAnswer(): Boolean {
        val steers = inbox?.takeSteers().orEmpty()
        if (steers.isEmpty()) return false
        hidePreview()?.let { loop.emit(RunEvent.State(loop.now(), RunEvent.State.REPLY_FINISHED_BEFORE_STEER, Redactor.text(it))) }
        return add(steers)
    }

    /** An answer was cut off by the user. The model has to know how far it came. */
    private suspend fun keepInterrupted(step: Int) {
        val steers = inbox?.takeSteers().orEmpty()
        interruptedStep = step
        val said = hidePreview(step)
        if (said != null && steers.isNotEmpty()) {
            history += Message(Role.Assistant, listOf(Part.Text(said)), Author.Ezer)
            loop.emit(RunEvent.State(loop.now(), RunEvent.State.REPLY_INTERRUPTED, loop.detail(said)))
        }
        add(steers)
    }

    /** What was shown of an answer until now. With [step] only if it belongs to that one. */
    private fun hidePreview(step: Int? = null): String? {
        val now = loop.state.value as? TaskState.Running ?: return null
        if (now.preview != null) loop.show(now.copy(preview = null))
        return now.preview?.trim()?.takeIf { it.isNotEmpty() && (step == null || now.step == step) }
    }

    /** Shows an answer while it is written, without what is only for the app. */
    fun preview(step: Int): ((String) -> Unit)? = if (!loop.streamReplies) null else { raw ->
        val shown = tools.secrets.fill(LeakedToolCall.beforeCall(CompletionPlanBlock.visible(raw)))
        val now = loop.state.value as? TaskState.Running
        if (now?.step == step && interruptedStep != step) loop.show(now.copy(preview = shown.ifEmpty { null }))
    }

    /** Null when the user wrote something meanwhile: then the question is no longer the right one. [restarted]: see [ModelCaller.routed]. */
    suspend fun ask(track: StepTrack, step: Int, restarted: (Long) -> Unit): Pair<ModelReply, ChatModel>? {
        suspend fun answer() = loop.caller.routed(history, offer.current, track, step, restarted, preview(step))
        if (inbox == null) return answer()
        val reply = coroutineScope {
            val pending = async { answer() }
            select {
                pending.onAwait { it }
                inbox.redirects.onReceive { pending.cancelAndJoin(); null }
            }
        }
        if (reply == null) keepInterrupted(step)
        return reply
    }

    /** Adds what the model has to know about this very moment. It goes to the end, so that all before it stays as it was. */
    suspend fun addState(step: Int, pending: String?) {
        val at = place
        val state = ctx.runtimeState(
            at, at?.name?.let(opening.appNames::get), if (at?.kind == PlaceKind.Site) tools.placeMode() else null, step, loop.maxSteps, loop.now(), latestWords,
            listOfNotNull(pending, loop.stages?.hint()).joinToString("\n").ifEmpty { null },
        )
        val last = history.lastOrNull()
        if (last == null || last.role == Role.Assistant) history += Message(Role.User, listOf(state), Author.Ezer)
        else history[history.lastIndex] = last.copy(parts = last.parts + state)
    }

    fun addAnswer(reply: ModelReply, used: ChatModel, text: String) {
        val said = Message(Role.Assistant, cleanReplyParts(reply.parts, text), Author.Ezer)
        history += said
        loop.caller.noteReply(said, used, reply.usage)
    }

    fun addResult(calls: ReplyCalls, call: Part.ToolCall, content: JsonObject, isError: Boolean, seen: List<Observation> = emptyList()) {
        history += calls.results(Part.ToolResult(call.id, ScreenElementTable.text(content, loop.flags.tablesAtBirth && !isError), isError, seen.map { it.tag }))
    }

    /** What is known about an app or a site, when the task gets there for the first time. */
    suspend fun lookUp(verb: Verb?, at: Place?, ok: Boolean) {
        for (lookup in NoticePolicy.knowledgeAfter(verb, at, ok)) when (lookup) {
            is KnowledgeLookup.App -> { addKnowledge(loop.knowledge?.byPackage(lookup.pkg)); addScreenMap(lookup.pkg) }
            is KnowledgeLookup.Site -> if (visited.add(lookup.host)) addKnowledge(loop.knowledge?.byDomain(lookup.host))
        }
    }

    private fun addKnowledge(e: KnowledgeEntry?) {
        history += ctx.knowledge(e, toolsNote(tools.scriptsOffered()), loop.flags.deepLinks) ?: return
        opening.used(e!!)
    }

    private suspend fun addScreenMap(app: String) {
        if (loop.screenMaps == null || !ctx.firstScreenMapAttempt(app)) return
        val graph = loop.screenMaps.load(app)?.takeIf { it.nodes.isNotEmpty() } ?: return
        val now = tools.interfaces.peek()?.let { RouteAnchors.texts(it).toSet() }
        ScreenMapRender.renderMapFor(graph, now)?.let { history += ctx.screenMap(app, it) }
    }
}

/** The text of an answer as one piece where it began, without what was only for the app. */
internal fun cleanReplyParts(parts: List<Part>, text: String): List<Part> {
    val first = parts.indexOfFirst { it is Part.Text }
    return parts.mapIndexedNotNull { i, part -> if (part !is Part.Text) part else if (i == first && text.isNotEmpty()) Part.Text(text) else null }
}
