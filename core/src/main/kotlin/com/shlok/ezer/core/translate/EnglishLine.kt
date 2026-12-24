package com.shlok.ezer.core.translate

import com.shlok.ezer.core.general.text.MessagePattern
import java.security.MessageDigest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One English text, as the build wrote it down from a module's `strings/en.yaml`. */
data class EnglishLine(
    /** `chat.send` */
    val id: String,
    val text: String,
    /** Name of a value to how it is put in: `text`, `id`, `count` or `number`. */
    val args: Map<String, String> = emptyMap(),
    val note: String? = null,
    /** A wrong translation could make someone agree to something else. The English is shown below it. */
    val critical: Boolean = false,
) {
    val pattern: MessagePattern by lazy(LazyThreadSafetyMode.PUBLICATION) { MessagePattern.parse(text) }

    /** Changes when the English, its values or its note change. A translation made for another state is not shown. */
    val state: String by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val told = listOf(text, args.toSortedMap().entries.joinToString(",") { "${it.key}:${it.value}" }, note.orEmpty()).joinToString("\u0000")
        MessageDigest.getInstance("SHA-256").digest(told.toByteArray()).take(4).joinToString("") { "%02x".format(it) }
    }

    /** Nothing to translate: joiners such as a space, and texts that are only values and signs. */
    val wordless: Boolean get() = pattern.parts.none { it is MessagePattern.Part.Plural } &&
        pattern.parts.filterIsInstance<MessagePattern.Part.Words>().none { part -> part.text.any(Char::isLetter) }

    companion object {
        @Serializable
        private class Written(val text: String, val args: Map<String, String> = emptyMap(), val note: String? = null, @SerialName("critical") val critical: Boolean = false)

        /** Reads `texts/<module>.json`, which the build makes. */
        fun read(module: String, json: String): List<EnglishLine> =
            Json.decodeFromString<Map<String, Written>>(json).map { (key, line) -> EnglishLine("$module.$key", line.text, line.args, line.note, line.critical) }
    }
}
