package com.shlok.ezer.core.engine.prompt

import java.util.concurrent.ConcurrentHashMap

/** The texts for the models. They lie as files under `resources/prompts`, so that none of them stands in code. */
object Prompts {
    private val texts = ConcurrentHashMap<String, String>()
    private val GAP = Regex("\\{\\{([a-z0-9_]+)\\}\\}")

    fun read(path: String): String = texts.getOrPut(path) {
        val file = Prompts::class.java.getResource("/prompts/$path") ?: error("missing prompts/$path")
        file.readText().trim()
    }

    fun system(name: String): String = read("system/$name.md")
    fun capability(name: String): String = read("capabilities/$name.md")
    fun role(name: String): String = read("roles/$name.md")

    /** How to begin with a group of tools that is still closed. */
    fun entry(tool: String): String = read("entries/$tool.md")
    fun tool(file: String, vararg values: Pair<String, Any?>): String = fill(read("tools/$file.md"), values.toMap())

    /** Puts [values] in place of `{{name}}`. A gap nothing is known for is a mistake in the code and never reaches a model. */
    fun fill(text: String, values: Map<String, Any?>): String = GAP.replace(text) { gap ->
        val name = gap.groupValues[1]
        check(name in values) { "unfilled placeholder {{$name}} in: ${text.take(80)}" }
        "${values[name]}"
    }
}
