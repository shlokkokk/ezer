package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.failed
import com.shlok.ezer.core.engine.memory.ProfileChange
import com.shlok.ezer.core.engine.memory.ProfileStore
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.put

/** The few sentences about the user that every task starts with. */
internal class ProfileTool(private val profile: ProfileStore, private val said: UserUtterances) :
    GeneralTool("profile_edit", Verb.ProfileEdit, Risk.Read, Leaves.Phone, null) {
    override val sheet = sheet(
        "op" to textField("add, replace, or delete", OPS),
        "text" to textField("For add: one sentence. For replace: new text for the matched segment."),
        "match" to textField("For replace or delete: unique exact segment of an existing profile sentence."),
        "quote" to textField("User's exact words in this run supporting this change."), required = listOf("op", "quote"),
    )

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val quote = args.text("quote", max = QUOTE_LENGTH)!!
        if (!said.contains(quote)) return failed("quote_not_from_user", "The quote must be exact user words from this run.")
        val text = args.text("text", max = LENGTH)?.trim()
        val match = args.text("match", max = LENGTH)?.trim()
        val op = args.text("op")!!.trim()
        if (op in listOf("add", "replace") && text == null) required("text")
        if (op in listOf("delete", "replace") && match == null) required("match")
        if (text != null && said.unsupportedSpecifics(text, quote).isNotEmpty())
            return failed("content_not_from_user", "The new profile text must be supported by the user's words.")
        val change = when (args.choice("op", OPS)) {
            "add" -> profile.add(text!!)
            "replace" -> profile.replace(match!!, text!!)
            else -> profile.delete(match!!)
        }
        return when (change) {
            is ProfileChange.Rejected -> failed(change.code, "Profile change rejected. Existing entries: ${change.existing.joinToString(" | ") { it.text }}")
            is ProfileChange.Applied -> answer {
                put("applied", true)
                change.entry?.let { put("id", it.id) }
                put("effective", "next_run")
            }
        }
    }

    private companion object {
        const val LENGTH = 160
        val OPS = listOf("add", "replace", "delete")
    }
}
