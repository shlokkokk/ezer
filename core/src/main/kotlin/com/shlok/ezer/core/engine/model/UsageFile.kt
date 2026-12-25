package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.usage.UsageCounts
import com.shlok.ezer.core.model.usage.UsageKey
import com.shlok.ezer.core.model.usage.UsagePurpose
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** One hour of one model. [offsetMs] is set for what came after a midnight in the middle of the hour. */
internal data class UsageSlot(val hour: Long, val offsetMs: Int, val key: UsageKey)

internal class UsageData(val rows: Map<UsageSlot, UsageCounts>, val names: Map<String, String>)

/** The file of the ledger. A damaged one gives what can be read of it, and a copy stays beside it. */
internal class UsageFile(private val file: File, private val now: () -> Long) {
    /** Throws [IOException] when there is a file that cannot be read now. */
    fun read(): UsageData {
        if (!file.exists()) return UsageData(emptyMap(), emptyMap())
        val text = file.readText()
        val whole = Json.jsonObjectOrNull(text)
        var damaged = whole == null
        val names = LinkedHashMap<String, String>()
        // The parts are found by their brackets, so that a file that is cut off at the end still gives its rows.
        section(text, "names", '{')?.let { part -> NAME.findAll(part).forEach { names[unquoted(it.groupValues[1])] = unquoted(it.groupValues[2]) } }
        val keys = section(text, "keys", '[')?.let { part -> OBJECT.findAll(part).map { key(it.value) }.toList() }.orEmpty()
        val rows = LinkedHashMap<UsageSlot, UsageCounts>()
        for (found in ROW.findAll(section(text, "rows", '[').orEmpty())) {
            val row = row(found.value, keys)
            if (row == null) damaged = true else rows.merge(row.first, row.second, UsageCounts::plus)
        }
        if (damaged) keepCopy()
        return UsageData(rows, names)
    }

    private fun key(text: String): UsageKey? {
        val fields = Json.jsonObjectOrNull(text) ?: return null
        return UsageKey(fields.str("provider") ?: return null, fields.str("model") ?: return null, UsagePurpose.of(fields.str("purpose").orEmpty()))
    }

    private fun row(text: String, keys: List<UsageKey?>): Pair<UsageSlot, UsageCounts>? {
        val numbers = text.trim('[', ']').split(',').map { it.trim().toLongOrNull() ?: return null }
        if (numbers.size !in 7..8 || numbers.any { it < 0 }) return null
        val key = keys.getOrNull(numbers[1].coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) ?: return null
        val offset = numbers.getOrNull(7)?.takeIf { it < UsageLedger.HOUR_MS } ?: 0
        return UsageSlot(numbers[0], offset.toInt(), key) to UsageCounts(numbers[2], numbers[3], numbers[4], numbers[5], numbers[6])
    }

    private fun keepCopy() {
        try {
            file.copyTo(File(file.parentFile, "${file.name}.corrupt-${now()}"), overwrite = true)
        } catch (e: IOException) {
            // No room for a copy. What could be read is kept anyway.
        }
    }

    /** Everything or nothing, also when the power goes. */
    fun write(data: UsageData) {
        file.absoluteFile.parentFile?.mkdirs()
        val fresh = File(file.absoluteFile.parentFile, "${file.name}.new")
        FileOutputStream(fresh).use { out ->
            out.write(json(data).toString().toByteArray())
            out.fd.sync()
        }
        Files.move(fresh.toPath(), file.absoluteFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun json(data: UsageData): JsonObject {
        val keys = data.rows.keys.map { it.key }.distinct()
        val number = keys.withIndex().associate { (at, key) -> key to at }
        return buildJsonObject {
            put("version", 1)
            put("names", JsonObject(data.names.mapValues { JsonPrimitive(it.value) }))
            putJsonArray("keys") { for (key in keys) addJsonObject { put("provider", key.providerId); put("model", key.model); put("purpose", key.purpose.key) } }
            putJsonArray("rows") {
                for ((slot, n) in data.rows) addJsonArray {
                    add(slot.hour); add(number.getValue(slot.key)); add(n.input); add(n.output); add(n.cached); add(n.calls); add(n.callsWithoutUsage)
                    if (slot.offsetMs > 0) add(slot.offsetMs)
                }
            }
        }
    }

    private companion object {
        private const val STRING = "\"((?:[^\"\\\\]|\\\\.)*+)\""
        val NAME = Regex("$STRING\\s*:\\s*$STRING")
        val OBJECT = Regex("\\{(?:[^{}\"]|\"(?:[^\"\\\\]|\\\\.)*+\")*+\\}")
        val ROW = Regex("\\[[^\\[\\]]*+\\]")

        fun unquoted(text: String): String = (Json.jsonObjectOrNull("{\"a\":\"$text\"}"))?.str("a") ?: text

        /** The inside of `"name": [...]` or `{...}`, up to its end or the end of the text. */
        fun section(text: String, name: String, open: Char): String? {
            val start = Regex("\"$name\"\\s*:\\s*\\$open").find(text)?.range?.last?.plus(1) ?: return null
            var depth = 1
            var quoted = false
            var at = start
            while (at < text.length) {
                when (val c = text[at]) {
                    '\\' -> if (quoted) at++
                    '"' -> quoted = !quoted
                    '[', '{' -> if (!quoted) depth++
                    ']', '}' -> if (!quoted && --depth == 0) return text.substring(start, at)
                    else -> c
                }
                at++
            }
            return text.substring(start)
        }
    }
}
