import com.shlok.ezer.core.general.text.MessagePattern

/**
 * Kotlin for the texts of one module: `S.about.version(name = "1.2")`. Every text is a constant in its own small getter, so no
 * method or constructor grows with the number of texts, and English needs no loading.
 */
internal fun StringsFile.toKotlin(module: String): String = buildString {
    val type = camel(module).replaceFirstChar { it.uppercaseChar() } + "Strings"
    appendLine("// Made from strings/en.yaml by the task generateStrings. Changes here are lost.")
    appendLine("@file:Suppress(\"RedundantVisibilityModifier\", \"unused\")")
    appendLine()
    appendLine("package com.shlok.ezer.strings")
    appendLine()
    appendLine("public val S.${camel(module)}: $type get() = $type")
    appendLine()
    appendLine("public object $type {")
    entries.forEachIndexed { i, entry ->
        if (i > 0) appendLine()
        appendLine("    /** ${comment(entry.text)}${entry.note?.let { " (${comment(it)})" }.orEmpty()} */")
        val id = literal("$module.${entry.key}")
        val plain = entry.pattern.plain
        if (plain != null) {
            appendLine("    public val ${entry.name}: String get() = Strings.current.plain($id, ${literal(plain)})")
        } else {
            val asked = entry.args - StringsFile.ASSISTANT
            val params = asked.entries.joinToString { (name, kind) -> "$name: ${kind.type}" }
            val values = entry.args.entries.joinToString { (name, kind) -> "${literal(name)} to ${if (name == StringsFile.ASSISTANT) "Strings.assistant" else if (kind == ArgKind.Id) "$name.toString()" else name}" }
            appendLine(if (asked.isEmpty()) "    public val ${entry.name}: String get() =" else "    public fun ${entry.name}($params): String =")
            appendLine("        Strings.current.format($id, ${literal(entry.text)}, $values)")
        }
    }
    appendLine("}")
}

private fun comment(text: String) = text.replace("*/", "* /").replace("/*", "/ *").replace(Regex("\\s+"), " ").trim()

private fun literal(text: String) = buildString {
    append('"')
    text.forEach { c ->
        when {
            c == '\\' || c == '"' || c == '$' -> append('\\').append(c)
            c == '\n' -> append("\\n")
            c == '\t' -> append("\\t")
            // Invisible signs stay readable in the generated file.
            c.isISOControl() || c.category == CharCategory.FORMAT || c.isWhitespace() && c != ' ' -> append("\\u%04x".format(java.util.Locale.ROOT, c.code))
            else -> append(c)
        }
    }
    append('"')
}

/** Read by `EnglishLine` in `:core`. */
internal fun StringsFile.toJson(): String = entries.joinToString(",\n", "{\n", "\n}\n") { entry ->
    val fields = buildList {
        add("\"text\": ${json(entry.text)}")
        if (entry.args.isNotEmpty()) add("\"args\": {${entry.args.entries.joinToString { (name, kind) -> "${json(name)}: ${json(kind.word)}" }}}")
        entry.note?.let { add("\"note\": ${json(it)}") }
        if (entry.critical) add("\"critical\": true")
    }
    "${json(entry.key)}: {${fields.joinToString()}}"
}

private fun json(text: String) = buildString {
    append('"')
    text.forEach { c ->
        when {
            c == '\\' || c == '"' -> append('\\').append(c)
            c == '\n' -> append("\\n")
            c < ' ' || c.category == CharCategory.FORMAT -> append("\\u%04x".format(java.util.Locale.ROOT, c.code))
            else -> append(c)
        }
    }
    append('"')
}

/**
 * The texts Android reads by itself, as a resource file. [translated] are the lines of a language pack by id, and then only
 * those made for the English of today are written: Android shows English for the others.
 */
internal fun StringsFile.toResources(module: String, translated: Map<String, String>? = null): String? {
    val lines = entries.filter { it.android != null }.mapNotNull { entry ->
        val text = if (translated == null) entry.pattern.plain else translated["$module.${entry.key}"]?.let { runCatching { MessagePattern.parse(it).plain }.getOrNull() }
        text?.let { "    <string name=\"${entry.android}\">${resource(it)}</string>\n" }
    }
    return if (lines.isEmpty()) null else "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n${lines.joinToString("")}</resources>\n"
}

private fun resource(text: String) = '"' + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("'", "\\'").replace("\n", "\\n")
    .replace("&", "&amp;").replace("<", "&lt;") + '"'
