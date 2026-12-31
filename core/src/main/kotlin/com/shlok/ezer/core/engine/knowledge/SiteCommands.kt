package com.shlok.ezer.core.engine.knowledge

import com.shlok.ezer.core.engine.safety.guard.JsSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

@Serializable
data class CommandArg(
    val name: String,
    val type: String,
    val required: Boolean = false,
    val description: String = "",
)

@Serializable
data class SiteCommandDecl(
    val name: String,
    val description: String,
    val args: List<CommandArg> = emptyList(),
    val returns: String,
    val file: String,
)

data class SiteCommand(
    val site: String,
    val decl: SiteCommandDecl,
    val body: String,
)

object SiteCommandFile {
    const val MARK = "/* ezer-command"
    const val DESCRIPTION_LIMIT = 120
    const val BODY_LIMIT = 8_000

    val NAME = Regex("[a-z][a-z0-9_]{0,39}")
    val TYPES = listOf("string", "integer", "number", "boolean")
    private val ARG = Regex(
        """^([a-z][A-Za-z0-9_]{0,39})\s+(string|integer|number|boolean)(\s+required)?(?:\s+-\s+(.+))?$""",
    )

    class Parsed(
        val decl: SiteCommandDecl?,
        val body: String,
        val errors: List<String>,
    )

    fun isCommand(text: String): Boolean =
        normalize(text).trimStart().startsWith(MARK)

    fun parse(file: String, text: String): Parsed {
        val t = normalize(text).trimStart()
        if (!t.startsWith(MARK)) {
            return Parsed(null, "", listOf("The header must start with `/* ezer-command`"))
        }
        val end = t.indexOf("*/")
        if (end < 0) {
            return Parsed(null, "", listOf("The header is not closed with */"))
        }
        val header = t.substring(MARK.length, end)
        val body = t.substring(end + 2).trim()
        val errors = ArrayList<String>()

        var name: String? = null
        var description: String? = null
        var returns: String? = null
        val args = ArrayList<CommandArg>()
        val seenArgs = HashSet<String>()

        for (rawLine in header.split('\n')) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val colon = line.indexOf(':')
            if (colon <= 0) {
                errors.add("Cannot parse this header line: $line")
                continue
            }
            val key = line.substring(0, colon).trim()
            val value = line.substring(colon + 1).trim()
            when (key) {
                "name" -> name = value
                "description" -> description = value
                "returns" -> returns = value
                "arg" -> {
                    val m = ARG.matchEntire(value)
                    if (m == null) {
                        errors.add(
                            "Write arg as \"name type [required] [- description]\", where type is string/integer/number/boolean: $value",
                        )
                    } else {
                        val argName = m.groupValues[1]
                        if (!seenArgs.add(argName)) {
                            errors.add("Duplicate arg $argName")
                        } else {
                            args.add(
                                CommandArg(
                                    name = argName,
                                    type = m.groupValues[2],
                                    required = m.groupValues[3].isNotEmpty(),
                                    description = m.groupValues[4].trim(),
                                ),
                            )
                        }
                    }
                }
                else -> errors.add("Unknown header key $key")
            }
        }

        val base = file.substringAfterLast('/').removeSuffix(".js")
        when {
            name.isNullOrEmpty() -> errors.add("Missing name")
            !NAME.matches(name) -> errors.add(
                "name may only use lowercase letters, digits and underscores, must start with a letter, and be at most 40 characters",
            )
            name != base -> errors.add("name ($name) must match the file name ($base.js)")
        }

        when {
            description.isNullOrEmpty() -> errors.add("Missing description")
            description.codePointCount(0, description.length) > DESCRIPTION_LIMIT ->
                errors.add("description exceeds 120 characters")
        }

        if (returns.isNullOrEmpty()) errors.add("Missing returns")

        when {
            body.isEmpty() -> errors.add("Script body is empty")
            body.length > BODY_LIMIT -> errors.add("Script body is ${body.length} characters, over 8000")
            JsSource.usesImport(body) -> errors.add(
                "Script body cannot use import (the word may not appear outside strings and comments)",
            )
        }

        val decl = if (errors.isEmpty()) {
            SiteCommandDecl(
                name = name!!,
                description = description!!,
                args = args,
                returns = returns!!,
                file = file,
            )
        } else {
            null
        }
        return Parsed(decl, body, errors)
    }

    fun checkArgs(decl: SiteCommandDecl, args: JsonObject): String? {
        val byName = decl.args.associateBy { it.name }
        for (key in args.keys) {
            if (key !in byName) {
                val expected = if (decl.args.isEmpty()) {
                    "no arguments"
                } else {
                    decl.args.joinToString { it.name }
                }
                return "'$key' is not an argument of ${decl.name}; it takes $expected"
            }
        }
        for (a in decl.args) {
            val value = args[a.name]
            if (value == null || value is JsonNull) {
                if (a.required) return "${decl.name} needs '${a.name}' (${a.type})"
                continue
            }
            val prim = value as? JsonPrimitive
            val ok = prim != null && when (a.type) {
                "string" -> prim.isString
                "boolean" -> !prim.isString && prim.booleanOrNull != null
                "integer" -> !prim.isString && prim.longOrNull != null
                "number" -> !prim.isString && prim.doubleOrNull != null
                else -> false
            }
            if (!ok) return "'${a.name}' must be a ${a.type}"
        }
        return null
    }

    fun line(d: SiteCommandDecl): String {
        val sig = d.args.joinToString(", ") { a ->
            a.name + (if (a.required) "" else "?") + ": " + a.type
        }
        val notes = d.args.filter { it.description.isNotEmpty() }
            .joinToString("; ") { a -> "${a.name} ${a.description}" }
        val base = "- ${d.name}($sig): ${d.description}. Returns ${d.returns}"
        return if (notes.isEmpty()) base else "$base. Arguments: $notes"
    }

    private fun normalize(text: String): String =
        text.removePrefix("\uFEFF").replace("\r\n", "\n")
}
