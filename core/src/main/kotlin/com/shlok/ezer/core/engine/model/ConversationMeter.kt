package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.agent.context.Trust
import com.shlok.ezer.core.engine.agent.context.ContextBuilder
import com.shlok.ezer.core.engine.agent.context.ContextKind
import com.shlok.ezer.core.engine.frontdesk.DeskBackground
import com.shlok.ezer.core.engine.frontdesk.LlmBrain
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.model.usage.ConversationUsage
import com.shlok.ezer.core.model.usage.RequestComposition
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Counts all model calls of one conversation. [update] changes the saved numbers. */
class ConversationMeter(private val update: ((ConversationUsage) -> ConversationUsage) -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ConversationMeter>

    fun record(usage: Usage?, attempts: Int) = update { it.add(usage, attempts) }
    fun request(composition: RequestComposition) = update { it.copy(latest = composition) }

    /** In the context of the calls that carry the conversation on. Only they show what fills the window. */
    class MainRequest(val step: Int) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<MainRequest>
    }
}

/** What fills the window in one request. */
internal fun compositionOf(model: String, step: Int, window: Int, prompt: String, tools: List<ToolSpec>, messages: List<Message>): RequestComposition {
    // What a tool can do is told to the model like the rules.
    var instructions = TokenEstimate.of(prompt).toLong() + tools.sumOf(::toolTokens)
    var dialogue = 0L
    var references = 0L
    var toolsAndMedia = 0L
    var runtime = 0L
    for (message in messages) message.parts.forEachIndexed { index, part ->
        val tokens = TokenEstimate.of(part)
        val kind = (part as? Part.Text)?.let { ContextBuilder.kindOf(it.text) }
        when {
            // What the app sees now is put behind the last message, whoever that is from.
            kind == ContextKind.RuntimeState && index > 0 && index == message.parts.lastIndex -> runtime += tokens
            part is Part.Thinking -> dialogue += tokens
            part !is Part.Text || message.role == Role.Tool -> toolsAndMedia += tokens
            message.role == Role.System -> instructions += tokens
            kind == null && part is Part.Text && message.role == Role.User && message.author == Author.Ezer -> DeskShare.of(part.text).let {
                dialogue += it.dialogue
                references += it.references
                toolsAndMedia += it.tools
                runtime += it.runtime
            }
            // What the app itself puts between the words of the user says where it comes from.
            else -> when (if (message.role == Role.User && message.author == Author.Ezer) kind?.trust else null) {
                null, Trust.Record -> dialogue += tokens
                Trust.Reference, Trust.UserMemory -> references += tokens
                Trust.Screen -> toolsAndMedia += tokens
                Trust.Observed, Trust.Ezer, Trust.Runtime -> runtime += tokens
            }
        }
    }
    return RequestComposition(model, step, window, instructions, dialogue, references, toolsAndMedia, runtime)
}

/** The notes that the front desk writes to its model have no mark of their own. They are known by how they start. */
private class DeskShare(val dialogue: Int = 0, val references: Int = 0, val tools: Int = 0, val runtime: Int = 0) {
    companion object {
        fun of(text: String): DeskShare {
            val all = TokenEstimate.of(text)
            return when {
                text.startsWith(LlmBrain.BACKGROUND_PREFIX) -> {
                    // The tasks stand first. What the app remembers and the mini apps are there to be looked up.
                    val known = listOf(DeskBackground.MEMORY_HEADING, DeskBackground.miniAppsHeading()).map(text::indexOf).filter { it >= 0 }.minOrNull()
                    if (known == null) DeskShare(runtime = all) else DeskShare(runtime = TokenEstimate.of(text.take(known)), references = TokenEstimate.of(text.drop(known)))
                }
                text.startsWith(LlmBrain.UPDATE_PREFIX) -> DeskShare(runtime = all)
                LlmBrain.isLateResultNote(text) -> DeskShare(tools = all)
                else -> DeskShare(dialogue = all)
            }
        }
    }
}
