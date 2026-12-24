package com.shlok.ezer.core.translate

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.prompt.Prompts
import java.util.Locale
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Translates English texts with a model, a batch at a time, so the caller can keep each batch, stop between two and go on later.
 * Every line is checked by [PackCheck]. A line that fails gets one more try with the reason, then it stays English.
 */
class Translator(private val model: ChatModel, private val languageTag: String) {
    class Result(val lines: Map<String, PackLine>, val refused: Map<String, List<String>>)

    /** Throws what the model throws. Nothing is lost then: the caller has every batch before this one. */
    suspend fun translate(batch: List<EnglishLine>): Result {
        val byId = batch.associateBy { it.id }
        val first = ask(batch, emptyMap())
        val lines = LinkedHashMap<String, PackLine>()
        fun take(answers: Map<String, String>, asked: Collection<String>): Map<String, List<String>> = buildMap {
            asked.forEach { id ->
                val line = byId.getValue(id)
                val text = answers[id]
                val wrong = if (text == null) listOf("there was no answer for this text") else PackCheck.problems(line, text, languageTag)
                if (wrong.isEmpty()) lines[id] = PackLine(line.state, text!!) else put(id, wrong)
            }
        }
        var refused = take(first, byId.keys)
        if (refused.isNotEmpty()) refused = take(ask(refused.keys.map(byId::getValue), refused), refused.keys)
        return Result(lines, refused)
    }

    private suspend fun ask(batch: List<EnglishLine>, wrong: Map<String, List<String>>): Map<String, String> {
        val request = batch.joinToString("\n") { line -> written(line, wrong[line.id]) }
        val reply = model.complete(prompt(languageTag), listOf(Message(Role.User, listOf(Part.Text(request)), Author.Ezer)), emptyList())
        return read(reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }, batch.mapTo(HashSet()) { it.id })
    }

    /** What translating [lines] takes: requests, and tokens sent and received. An estimate for the user, before anything is sent. */
    data class Estimate(val texts: Int, val requests: Int, val tokensIn: Int, val tokensOut: Int)

    companion object {
        private const val BATCH_TEXTS = 40
        private const val BATCH_CHARS = 4_000

        /** Texts of one page stay together, because they explain each other. */
        fun batches(lines: List<EnglishLine>): List<List<EnglishLine>> {
            val out = mutableListOf<MutableList<EnglishLine>>()
            var chars = 0
            lines.forEach { line ->
                val size = line.text.length + line.id.length + line.note.orEmpty().length
                if (out.isEmpty() || out.last().size == BATCH_TEXTS || chars + size > BATCH_CHARS) { out += mutableListOf<EnglishLine>(); chars = 0 }
                out.last() += line
                chars += size
            }
            return out
        }

        /** About four English letters are one token. Other scripts need more, up to one token for a letter or two. */
        fun estimate(lines: List<EnglishLine>, languageTag: String): Estimate {
            val batches = batches(lines)
            val chars = lines.sumOf { written(it, null).length }
            val latin = Locale.forLanguageTag(languageTag).let { it.getDisplayLanguage(it).all { c -> c < '\u0250' } }
            return Estimate(lines.size, batches.size, (chars + batches.size * prompt(languageTag).length) / 4, lines.sumOf { it.id.length + it.text.length + 20 } / if (latin) 3 else 2)
        }

        internal fun prompt(languageTag: String): String {
            val locale = Locale.forLanguageTag(languageTag)
            return Prompts.fill(
                Prompts.role("translator"),
                mapOf("language" to locale.getDisplayName(Locale.ENGLISH), "tag" to languageTag, "forms" to PluralForms.of(languageTag).joinToString()),
            )
        }

        private fun written(line: EnglishLine, wrong: List<String>?): String = buildJsonObject {
            put("id", line.id)
            put("text", line.text)
            line.note?.let { put("note", it) }
            if (line.args.isNotEmpty()) put("args", line.args.entries.joinToString { "${it.key}: ${it.value}" })
            wrong?.let { put("fix", it.joinToString("; ")) }
        }.toString()

        /** One object per line, so an answer that was cut off still gives the lines before the cut. */
        internal fun read(answer: String, asked: Set<String>): Map<String, String> = answer.lineSequence().mapNotNull { raw ->
            val line = raw.trim().removeSuffix(",")
            if (!line.startsWith("{")) return@mapNotNull null
            val o = try { Json.parseToJsonElement(line) as? JsonObject } catch (e: SerializationException) { null } ?: return@mapNotNull null
            fun word(name: String) = (o[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            val id = word("id")?.takeIf { it in asked } ?: return@mapNotNull null
            word("text")?.let { id to it }
        }.toMap()
    }
}
