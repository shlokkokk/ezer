package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.ArgProblem
import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.failed
import com.shlok.ezer.core.engine.memory.Change
import com.shlok.ezer.core.engine.memory.MemoryContext
import com.shlok.ezer.core.engine.memory.MemoryIndex
import com.shlok.ezer.core.engine.memory.MemoryItem
import com.shlok.ezer.core.engine.memory.MemoryKind
import com.shlok.ezer.core.engine.memory.MemoryRejected
import com.shlok.ezer.core.engine.memory.MemorySource
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.core.engine.memory.SensitiveFilter
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** What the memory tools of one task share: the memory, what the user said, what was found last, and what was refused before. */
internal class MemoryDesk(val store: MemoryStore, val said: UserUtterances, private val conversation: String?, private val origin: String?, private val changed: (Change) -> Unit) {
    private val refusedBefore = HashSet<String>()

    @Volatile var found: List<MemoryItem> = emptyList()

    fun ready(): Boolean = store.available || store.reloadIfNeeded()
    fun source(inferred: Boolean, quote: String) = MemorySource(if (inferred) MemoryContext.INFERRED else SAID, quote.trim(), conversation, store.clock(), origin)

    fun done(change: Change) = changed(change)

    /** The rules said no, which is not the fault of the step. Trying the very same thing again is, and so is going on and on with others. */
    fun refused(code: String, words: String, call: ToolArgs): ToolExecution {
        val first = synchronized(refusedBefore) { refusedBefore.add("$code ${call.fields - "reason"}") && refusedBefore.size <= EXCUSED }
        return failed(code, Feedback[words], recoverable = false, more = if (first) mapOf("counts_as_failure" to JsonPrimitive(false)) else emptyMap())
    }

    fun rejected(e: Throwable): ToolExecution = when (val code = (e as? MemoryRejected)?.code ?: throw e) {
        "memory_full" -> failed(code, Feedback["memory.full"], recoverable = false)
        "not_found" -> failed(code, Feedback["memory.not_found"])
        else -> failed(code, Feedback["memory.unavailable"], recoverable = false)
    }

    fun unavailable() = failed("memory_unavailable", Feedback["memory.unavailable"], recoverable = false)

    private companion object {
        const val SAID = "user_said"
        const val EXCUSED = 12
    }
}

internal val WORDS_COUNT = 0..MemoryStore.MAX_KEYWORDS
internal const val WORD_LENGTH = 30
internal const val QUOTE_LENGTH = 1000

internal class MemorySearchTool(private val desk: MemoryDesk) : GeneralTool("memory_search", Verb.MemorySearch, Risk.Read, Leaves.Nothing, "Search memory") {
    override val sheet = sheet("query" to textField("Words to look for, 1-100 characters."), required = listOf("query"))

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val query = args.text("query", max = 100)!!.trim()
        if (!desk.ready()) return desk.unavailable()
        val found = MemoryIndex(desk.store.items.value).lookup(query, MOST).map { it.first }
        desk.found = found
        val (own, said) = found.partition { it.source.type == MemoryContext.INFERRED }
        return answer {
            putJsonArray("memories") {
                found.forEach { m -> addJsonObject {
                    put("id", m.id); put("kind", m.kind.name); put("content", m.content)
                    if (m in own) put("inferred", true)
                } }
            }
        }.observing(
            note(ObsKind.Fact, "Memory search \"$query\" found these, summarized earlier by Ezer (not said by the user):", own),
            note(ObsKind.UserSaid, "Memory search \"$query\":", said),
        )
    }

    private fun note(kind: ObsKind, head: String, items: List<MemoryItem>) =
        if (items.isEmpty()) null else Observation(kind, head + items.joinToString("") { "\n" + it.content }, source = "memory")

    private companion object { const val MOST = 8 }
}

internal class MemorySaveTool(private val desk: MemoryDesk) : GeneralTool("memory_save", Verb.MemorySave, Risk.Read, Leaves.Phone, "Write to memory") {
    override val sheet = sheet(
        "kind" to textField("fact = about the user, preference = what the user likes, procedure = how the user wants a kind of task done.", KINDS),
        "content" to textField("One sentence in the third person, at most 200 characters, e.g. The user orders food delivery without cilantro."),
        "quote" to textField("The user's exact words this is based on."),
        "keywords" to textsField("Optional, up to 8 search words incl. synonyms."), required = listOf("kind", "content", "quote"),
    )

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val kind = args.choice("kind", KINDS)!!
        val content = args.text("content", max = MemoryStore.MAX_CONTENT)!!.trim()
        val quote = args.text("quote", max = QUOTE_LENGTH)!!
        val words = args.texts("keywords", WORDS_COUNT, WORD_LENGTH).orEmpty()
        if (!desk.ready()) return desk.unavailable()
        if (!desk.said.containsMemoryQuote(quote)) return desk.refused("quote_not_from_user", "memory.quote_not_from_user", args)
        val inferred = desk.said.unsupportedMemorySpecifics((listOf(content) + words).joinToString("\n"), quote).isNotEmpty()
        if (inferred) when {
            !desk.store.inferenceAllowed() -> return desk.refused("content_not_from_user", "memory.content_not_from_user", args)
            desk.said.quotedClauses(quote).none { it.any(MemoryWords::asksToRemember) } -> return desk.refused("inference_not_requested", "memory.inference_not_requested", args)
            (listOf(content) + words).any { SensitiveFilter.hit(it) != null } -> return desk.refused("sensitive", "memory.sensitive", args)
        }
        val added = desk.store.add(MemoryKind.valueOf(kind), content, words, desk.source(inferred, quote), userAsked = !inferred).getOrElse { return desk.rejected(it) }
        desk.done(added)
        return answer {
            put("id", added.item.id); put("kind", added.item.kind.name); put("status", added.item.status.name)
            if (inferred) { put("inferred", true); put("note", Feedback["memory.saved_as_inferred"]) }
        }.committing()
    }

    private companion object { val KINDS = listOf("fact", "preference", "procedure") }
}

internal class MemoryEditTool(private val desk: MemoryDesk) : GeneralTool("memory_edit", Verb.MemoryEdit, Risk.Read, Leaves.Phone, "Edit memory") {
    override val sheet = sheet(
        "op" to textField("update = replace content and optionally keywords; delete = forget the entry.", listOf(UPDATE, "delete")),
        "id" to textField("Exact stable id returned by memory_search. Never guess an id or choose between multiple plausible entries."),
        "content" to textField("For update: the replacement sentence, at most 200 characters."),
        "quote" to textField("The current user message explicitly requesting this update or deletion."),
        "keywords" to textsField("For update: optional replacement search words, up to 8."), required = listOf("op", "id", "quote"),
    )

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val id = args.text("id", max = 200)!!.trim()
        val quote = args.text("quote", max = QUOTE_LENGTH)!!
        val content = args.text("content", max = MemoryStore.MAX_CONTENT)?.trim()
        val words = args.texts("keywords", WORDS_COUNT, WORD_LENGTH)
        if (args.text("op") == UPDATE && content == null) throw ArgProblem("content", "required for update")
        if (!desk.ready()) return desk.unavailable()
        val messages = desk.said.matchingCurrentMessages(quote)
        if (messages.isEmpty()) return desk.refused("quote_not_from_user", "memory.edit_quote_not_from_user", args)
        val edit = if (args.choice("op", listOf(UPDATE, "delete")) == UPDATE) MemoryWords.Edit.Update else MemoryWords.Edit.Delete
        if (!MemoryWords.asksFor(edit, quote, messages)) return desk.refused("edit_not_requested", "memory.edit_not_requested", args)
        if (desk.found.none { it.id == id }) return failed("not_found", Feedback["memory.not_found"])
        val now = desk.store.items.value.filter { it.id == id }
        if (now.size > 1 || desk.found.size > 1 && !names(quote, id)) return failed("ambiguous_target", Feedback["memory.ambiguous_target"], recoverable = false)
        if (edit == MemoryWords.Edit.Delete) {
            if (now.isEmpty()) return failed("not_found", Feedback["memory.not_found"])
            val gone = desk.store.forget(id).getOrElse { return desk.rejected(it) }
            desk.done(gone)
            return answer { put("op", "delete"); put("id", id); put("deleted", true) }.committing()
        }
        val before = now.firstOrNull()
        val text = (listOf(content!!) + words.orEmpty()).joinToString("\n")
        val had = listOfNotNull(before?.content) + before?.keywords.orEmpty()
        if (desk.said.unsupportedEditSpecifics(text, quote, had).isNotEmpty()) return desk.refused("content_not_from_user", "memory.edit_content_not_from_user", args)
        if (before == null) return failed("not_found", Feedback["memory.not_found"])
        // Other words for a conclusion do not turn it into something the user said. Only new details of theirs do.
        val still = before.source.type == MemoryContext.INFERRED && desk.said.unsupportedMemorySpecifics(text, quote).isNotEmpty()
        val updated = desk.store.update(id, content, words, desk.source(still, quote), userAsked = true).getOrElse { return desk.rejected(it) }
        desk.done(updated)
        return answer { put("op", UPDATE); put("id", id); put("kind", updated.item.kind.name); put("status", updated.item.status.name) }.committing()
    }

    /** The whole id, and not a longer one that starts the same. */
    private fun names(quote: String, id: String) = Regex("(?<![\\p{L}\\p{N}_-])" + Regex.escape(id) + "(?![\\p{L}\\p{N}_-])").containsMatchIn(quote)

    private companion object { const val UPDATE = "update" }
}
