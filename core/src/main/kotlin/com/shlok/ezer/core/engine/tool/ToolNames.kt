package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.tool.ToolInfo
import com.shlok.ezer.core.tool.Verb

/** Finds tools by name and by what they do. [former] turns a saved old name into the present one. */
class ToolNames(tools: Collection<ToolInfo>, private val former: (String) -> String? = { null }) {
    private val byName: Map<String, ToolInfo> = LinkedHashMap<String, ToolInfo>().apply { tools.forEach { putIfAbsent(it.name, it) } }

    val names: Set<String> get() = byName.keys

    operator fun get(name: String?): ToolInfo? = name?.let { byName[it] ?: former(it)?.let(byName::get) }

    fun verb(name: String?): Verb? = get(name)?.verb

    fun nameOf(verb: Verb, capability: String? = null): String? =
        byName.values.firstOrNull { it.verb == verb && (capability == null || it.capability == capability) }?.name

    /** The tool of the capability [to] that does the same as [name]. */
    fun counterpart(name: String, to: String): String? = get(name)?.let { nameOf(it.verb, to) }
}
