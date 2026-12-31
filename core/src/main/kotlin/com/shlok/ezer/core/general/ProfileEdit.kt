package com.shlok.ezer.core.general

import com.shlok.ezer.core.engine.memory.ProfileChange
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put

internal object ProfileEdit : AgentTool {
    override val verb = Verb.ProfileEdit
    override val risk = Risk.Read
    override val def = ToolDef("profile_edit", Prompts.tool("profile_edit"), mapOf(
        "op" to str("add, replace, or delete", listOf("add", "replace", "delete")),
        "text" to str("For add: one sentence. For replace: new text for the matched segment."),
        "match" to str("For replace or delete: unique exact segment of an existing profile sentence."),
        "quote" to str("User's exact words in this run supporting this change."),
    ), listOf("op", "quote"))

    override fun available(ctx: ToolContext) = ctx.config.profile != null && ctx.config.utterances != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val op = a.str("op")!!
        val quote = a.str("quote", max = 1000)!!
        val utterances = ctx.config.utterances!!
        if (!utterances.contains(quote)) return fail("quote_not_from_user", "The quote must be exact user words from this run.")
        val text = a.str("text", max = 160)
        val match = a.str("match", max = 160)
        if (op in setOf("add", "replace") && text == null) throw ArgError("text", "required")
        if (op in setOf("replace", "delete") && match == null) throw ArgError("match", "required")
        if (text != null && utterances.unsupportedSpecifics(text, quote).isNotEmpty())
            return fail("content_not_from_user", "The new profile text must be supported by the user's words.")
        val profile = ctx.config.profile!!
        val change = when (op) {
            "add" -> profile.add(text!!)
            "replace" -> profile.replace(match!!, text!!)
            "delete" -> profile.delete(match!!)
            else -> throw ArgError("op", "must be add, replace or delete")
        }
        return when (change) {
            is ProfileChange.Applied -> ok { put("applied", true); change.entry?.let { put("id", it.id) }; put("effective", "next_run") }
            is ProfileChange.Rejected -> fail(change.code, "Profile change rejected. Existing entries: " +
                change.existing.joinToString(" | ") { it.text })
        }
    }
}
