package com.shlok.ezer.core.engine.prompt

/** What Ezer itself says to the model while a task runs. Each entry of the files has a heading `## key`. */
object Feedback {
    val FILES: List<String> = listOf("tools", "loop")
    private val KEY = Regex("## ([a-z0-9_.]+)")

    private val entries: Map<String, String> by lazy {
        val all = FILES.flatMap { parse(Prompts.read("feedback/$it.md")) }
        all.groupingBy { (key, _) -> key }.eachCount().filterValues { it > 1 }.keys.let { check(it.isEmpty()) { "duplicate feedback key $it" } }
        all.toMap()
    }

    val keys: Set<String> get() = entries.keys

    /** The entries of a file in their order. What stands before the first heading is for people. */
    fun parse(text: String): List<Pair<String, String>> {
        val found = mutableListOf<Pair<String, MutableList<String>>>()
        for (line in text.lines()) {
            val key = KEY.matchEntire(line)?.groupValues?.get(1)
            if (key != null) found += key to mutableListOf() else found.lastOrNull()?.second?.add(line)
        }
        return found.map { (key, lines) -> key to lines.joinToString("\n").trim('\n') }
    }

    operator fun get(key: String): String = format(key)
    fun format(key: String, vararg values: Pair<String, Any?>): String = Prompts.fill(checkNotNull(entries[key]) { "missing feedback $key" }, values.toMap())
    fun has(key: String): Boolean = key in entries

    /** All entries that begin with [prefix], under the rest of their names. */
    fun section(prefix: String): Map<String, String> = entries.filterKeys { it.startsWith(prefix) }.mapKeys { (key, _) -> key.substring(prefix.length) }
}
