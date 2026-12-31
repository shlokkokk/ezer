package com.shlok.ezer.core.engine.agent.context

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role

/** The last check before a shortened history is sent: no word of the user and none of the rules may be missing. What is, goes back to where it was. */
internal object ContextRecovery {
    fun ensure(full: List<Message>, compressed: List<Message>): List<Message> {
        val there = compressed.mapNotNull(::mustStay).groupingBy { it }.eachCount().toMutableMap()
        val missing = full.indices.filter { i ->
            val key = mustStay(full[i]) ?: return@filter false
            val left = there[key] ?: 0
            there[key] = left - 1
            left <= 0
        }
        if (missing.isEmpty()) return compressed
        val out = compressed.zip(positions(full, compressed)).toMutableList()
        for (i in missing) {
            var at = out.indexOfFirst { (_, from) -> from != null && from > i }.let { if (it < 0) out.size else it }
            // Never between a call and its result.
            while (at < out.size && out[at].first.role == Role.Tool) at++
            out.add(at, ContextBuilder.withoutRuntimeState(full[i]) to i)
        }
        return out.map { it.first }
    }

    /** What a message is recognised by, when it has to stay. Rules may have been shortened, so they count by where they come from. */
    private fun mustStay(m: Message): Any? =
        if (m.author == Author.User) ContextBuilder.withoutRuntimeState(m)
        else Envelope.kindOf(m)?.takeIf { it.pinned }?.let { it to Envelope.sourceOf(m) }

    /** Where in [full] each message of [compressed] was. Null for one that is new. */
    private fun positions(full: List<Message>, compressed: List<Message>): List<Int?> {
        val byCall = HashMap<String, Int>()
        val byText = HashMap<Message, ArrayDeque<Int>>()
        full.forEachIndexed { i, m ->
            callIds(m).forEach { byCall.putIfAbsent(it, i) }
            byText.getOrPut(ContextBuilder.withoutRuntimeState(m), ::ArrayDeque).add(i)
        }
        return compressed.map { m -> callIds(m).firstNotNullOfOrNull(byCall::get) ?: byText[ContextBuilder.withoutRuntimeState(m)]?.removeFirstOrNull() }
    }

    private fun callIds(m: Message) = m.parts.mapNotNull { (it as? Part.ToolCall)?.id ?: (it as? Part.ToolResult)?.callId }
}
