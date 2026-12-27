package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.engine.knowledge.FrontMatter
import org.snakeyaml.engine.v2.api.Dump
import org.snakeyaml.engine.v2.api.DumpSettings
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.common.FlowStyle

object SkillYaml {
    data class Parsed(
        val fields: Map<String, Any?>,
        val body: String,
        val hadHeader: Boolean,
        val lenient: Boolean,
    )

    private val loadSettings = LoadSettings.builder()
        .setAllowDuplicateKeys(true)
        .setMaxAliasesForCollections(20)
        .build()

    private val dumpSettings = DumpSettings.builder()
        .setDefaultFlowStyle(FlowStyle.BLOCK)
        .setWidth(4096)
        .build()

    fun parse(markdown: String): Parsed {
        val clean = markdown
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
        if (!clean.startsWith("---\n")) {
            return Parsed(emptyMap(), clean.trim(), hadHeader = false, lenient = false)
        }
        val lines = clean.split('\n')
        val end = (1 until lines.size).firstOrNull {
            val t = lines[it].trimEnd()
            t == "---" || t == "..."
        }
        if (end == null) {
            return Parsed(emptyMap(), clean.trim(), hadHeader = false, lenient = false)
        }
        val rawHeader = lines.subList(1, end).joinToString("\n").replace("\t", "  ")
        val body = lines.subList(end + 1, lines.size).joinToString("\n").trim()
        return try {
            val loaded = Load(loadSettings).loadFromString(rawHeader)
            val fields = when (loaded) {
                null -> emptyMap()
                is Map<*, *> -> normalizeMap(loaded)
                else -> throw IllegalArgumentException("Header is not a YAML mapping")
            }
            Parsed(fields, body, hadHeader = true, lenient = false)
        } catch (_: Exception) {
            val (fallback, _) = FrontMatter.parse(clean)
            Parsed(fallback.mapValues { normalize(it.value) }, body, hadHeader = true, lenient = true)
        }
    }

    fun parseDocument(yaml: String): Map<String, Any?> {
        val clean = yaml
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace("\t", "  ")
        return try {
            val loaded = Load(loadSettings).loadFromString(clean)
            if (loaded is Map<*, *>) normalizeMap(loaded) else emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun render(fields: Map<String, Any?>, body: String): String {
        val dumped = Dump(dumpSettings).dumpToString(fields).trimEnd('\n')
        val trimmedBody = body.trim()
        return buildString {
            append("---\n")
            if (dumped.isNotEmpty()) append(dumped).append('\n')
            append("---\n\n")
            if (trimmedBody.isNotEmpty()) append(trimmedBody).append('\n')
        }
    }

    fun text(fields: Map<String, Any?>, vararg keys: String): String? {
        for (key in keys) {
            val value = fields[key] ?: continue
            val s = when (value) {
                is String -> value.trim()
                is List<*> -> value.mapNotNull { it?.toString()?.trim()?.ifEmpty { null } }.joinToString(", ")
                else -> value.toString().trim()
            }
            if (s.isNotEmpty()) return s
        }
        return null
    }

    fun list(fields: Map<String, Any?>, vararg keys: String): List<String> {
        for (key in keys) {
            val value = fields[key] ?: continue
            val items = when (value) {
                is List<*> -> value.mapNotNull { it?.toString()?.trim()?.ifEmpty { null } }
                is String -> {
                    val trimmed = value.trim()
                    if (trimmed.isEmpty()) {
                        emptyList()
                    } else if (',' in trimmed) {
                        trimmed.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    } else {
                        trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
                    }
                }
                else -> listOf(value.toString().trim()).filter { it.isNotEmpty() }
            }
            if (items.isNotEmpty()) return items.distinct()
        }
        return emptyList()
    }

    fun flag(fields: Map<String, Any?>, key: String): Boolean? {
        val value = fields[key] ?: return null
        val s = (value as? String)?.trim()?.lowercase() ?: return null
        return when (s) {
            "true", "yes" -> true
            "false", "no" -> false
            else -> null
        }
    }

    fun map(fields: Map<String, Any?>, key: String): Map<String, Any?>? {
        val value = fields[key] as? Map<*, *> ?: return null
        return normalizeMap(value)
    }

    private fun normalizeMap(raw: Map<*, *>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>(raw.size)
        for ((k, v) in raw) {
            if (k != null) out[k.toString()] = normalize(v)
        }
        return out
    }

    private fun normalize(value: Any?): Any? = when (value) {
        null -> null
        is String -> value
        is Map<*, *> -> normalizeMap(value)
        is List<*> -> value.map { normalize(it) }
        else -> value.toString()
    }
}
