package com.shlok.ezer.core.engine.memory

import com.shlok.ezer.core.general.MemoryRequests
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelJson
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.prompt.Prompts
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

enum class NoteKind { added, updated, forgot, pending }

@Serializable
data class MemoryNote(
    val kind: NoteKind,
    val memoryId: String,
    val undoToken: String?,
    val pendingId: String?,
) {
    fun text(item: MemoryItem?): String {
        val content = item?.content ?: DELETED
        return when (kind) {
            NoteKind.added -> "Remembered: $content"
            NoteKind.updated -> "Updated: $content" + (item?.replaces?.let { " (was: $it)" } ?: "")
            NoteKind.forgot -> if (item == null) "Forgot a memory" else "Forgot: $content"
            NoteKind.pending -> "Should I always do this from now on? $content"
        }
    }

    companion object {
        const val DELETED = "a deleted memory"
    }
}

class MemoryExtractor(private val model: ChatModel) {
    suspend fun extract(
        utterances: List<String>,
        related: List<MemoryItem>,
        store: MemoryStore,
        source: (String) -> MemorySource,
    ): List<Change> {
        val said = utterances.filter { it.isNotBlank() }
        if (said.isEmpty()) return emptyList()
        val collector = UserUtterances().apply { said.forEach(::add) }
        val shown = related.take(MAX_RELATED)
        val promptInput = buildString {
            append("What the user said this time:\n")
            said.forEachIndexed { idx, text ->
                if (idx > 0) append('\n')
                append("${idx + 1}. $text")
            }
            if (shown.isNotEmpty()) {
                append("\n\nExisting related memories:\n")
                shown.forEachIndexed { idx, item ->
                    if (idx > 0) append('\n')
                    append("#${idx + 1} [${item.kind.name}] ${item.content}")
                }
            }
        }
        val ops = try {
            val reply = kotlinx.coroutines.withTimeoutOrNull(60_000L) {
                model.complete(
                    PROMPT,
                    listOf(Message(Role.User, listOf(Part.Text(promptInput)), Author.User)),
                    emptyList(),
                )
            } ?: return emptyList()
            val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
            parse(text)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return emptyList()
        }
        val changes = ArrayList<Change>()
        for (obj in ops.take(MAX_OPS)) {
            val op = obj.str("op")?.trim()?.lowercase() ?: continue
            val quote = obj.str("quote")?.trim() ?: continue
            if (!collector.contains(quote)) continue
            val asked = collector.quotedClauses(quote).any { clauses ->
                clauses.any { MemoryRequests.asksToRemember(it) }
            }
            when (op) {
                "add" -> {
                    val kind = obj.str("kind")?.trim()?.lowercase()
                        ?.let { name -> MemoryKind.entries.firstOrNull { it.name == name } }
                        ?: continue
                    val content = obj.str("content")?.trim() ?: continue
                    val keywords = obj.strList("keywords")
                    if (collector.unsupportedSpecifics(content, quote).isNotEmpty()) continue
                    if (keywords.any { collector.unsupportedSpecifics(it, quote).isNotEmpty() }) continue
                    store.add(kind, content, keywords, source(quote), userAsked = asked).getOrNull()?.let(changes::add)
                }
                "update" -> {
                    val target = resolveTarget(obj.str("target"), shown) ?: continue
                    if (ONE_OFF.containsMatchIn(quote)) continue
                    val content = obj.str("content")?.trim() ?: continue
                    val keywords = obj.strList("keywords")
                    if (collector.unsupportedSpecifics(content, quote).isNotEmpty()) continue
                    if (keywords.any { collector.unsupportedSpecifics(it, quote).isNotEmpty() }) continue
                    store.update(
                        id = target.id,
                        content = content,
                        keywords = keywords.ifEmpty { null },
                        source = source(quote),
                        userAsked = asked,
                    ).getOrNull()?.let(changes::add)
                }
                "forget" -> {
                    val target = resolveTarget(obj.str("target"), shown) ?: continue
                    if (!FORGET.containsMatchIn(quote)) continue
                    store.forget(target.id).getOrNull()?.let(changes::add)
                }
            }
        }
        return changes
    }

    private fun resolveTarget(raw: String?, shown: List<MemoryItem>): MemoryItem? {
        val idx = raw?.trim()?.removePrefix("#")?.toIntOrNull() ?: return null
        return shown.getOrNull(idx - 1)
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.strList(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { el ->
            (el as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        } ?: emptyList()

    companion object {
        const val MAX_OPS = 5
        const val MAX_RELATED = 10
        private val FORGET = Regex(
            "forget|don't remember|do not remember|delete|remove|stop remembering",
            RegexOption.IGNORE_CASE,
        )
        private val ONE_OFF = Regex(
            "this time|just this once|for now|for today",
            RegexOption.IGNORE_CASE,
        )

        val PROMPT: String by lazy { Prompts.role("memory_extract") }

        fun related(utterances: List<String>, items: List<MemoryItem>): List<MemoryItem> =
            MemoryIndex(items).search(utterances.joinToString("\n"), MAX_RELATED, includePending = true)
                .map { it.first }

        fun notes(changes: List<Change>): List<MemoryNote> = changes.map { c ->
            when (c) {
                is Change.Added -> MemoryNote(NoteKind.added, c.item.id, c.undoToken, null)
                is Change.Updated -> MemoryNote(NoteKind.updated, c.item.id, c.undoToken, null)
                is Change.Forgot -> MemoryNote(NoteKind.forgot, c.before.id, c.undoToken, null)
            }
        }

        internal fun parse(text: String): List<JsonObject> {
            val obj = ModelJson.firstObject(text) ?: return emptyList()
            val arr = (obj["ops"] as? JsonArray) ?: (obj["operations"] as? JsonArray) ?: return emptyList()
            return arr.mapNotNull { it as? JsonObject }
        }
    }
}
