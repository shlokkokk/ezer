package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.engine.agent.batch.DO_STEPS_TOOL
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.Entry
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/**
 * All tools of one task, in a fixed order. The model service keeps the start of the list in a cache, so opening a group changes the list only
 * from that group on, and the words of a tool never change within a task.
 *
 * One bad tool costs only itself: a name that is taken, or that no model service accepts, is left out. So is one that cannot say what it takes.
 * [folding]: capabilities of which only the doors are listed until they open. [screens]: those among them that have a screen.
 * [changing]: capabilities whose tools can come and go, so they are looked at again each time.
 */
internal class ToolBook(
    tools: List<AgentTool>, private val task: ToolContext, private val folding: List<String> = emptyList(), private val screens: Set<String> = emptySet(),
    private val changing: Set<String> = emptySet(),
) {
    private class Listing(val tool: AgentTool, val group: String?, val changes: Boolean, val here: Boolean) {
        lateinit var full: ToolSpec
        var door: ToolSpec? = null
    }

    private val entries: Map<String, Listing> = usable(tools).associate { t ->
        val changes = t.capability in changing
        t.name to Listing(t, groupOf(t), changes, changes || t.available(task))
    }

    /** What can be listed, with its words. Made when the first list is asked for, because a tool may only then know what it can do. */
    private val listed: List<Listing> by lazy {
        val found = entries.values.filter { it.here && (it.changes || it.tool.offered(task)) && worded(it) }
        val order = (listOf(null, SCREENS) + found.mapNotNull { it.group }).distinct()
        found.sortedBy { order.indexOf(it.group) }
    }
    private val opened = linkedSetOf<String>()
    private val usedGroups = linkedSetOf<String>()

    private fun worded(e: Listing): Boolean = try {
        val def = e.tool.def(task)
        e.full = def.spec()
        e.door = e.tool.entry?.let { ToolDef(def.name, Prompts.entry(def.name), def.props, def.required).spec() }
        true
    } catch (x: Exception) {
        false
    }

    private fun groupOf(t: AgentTool): String? = when {
        t.capability in folding -> t.capability
        t.withScreens && screens.isNotEmpty() -> SCREENS
        else -> null
    }

    /** A tool of the task, also one that is not there right now. Exactly this name, never one like it. */
    fun declared(name: String): AgentTool? = entries[name]?.tool

    fun find(name: String): AgentTool? = entries[name]?.takeIf(::isHere)?.tool

    private fun isHere(e: Listing) = e.here && (!e.changes || e.tool.available(task))

    private fun now(): List<Listing> = listed.filter { !it.changes || it.tool.available(task) && it.tool.offered(task) }

    /** Everything the model could be offered, as if all groups were open. */
    fun definitions(): List<ToolSpec> = now().toSet().let { here -> entries.values.filter(here::contains) }.map { it.full }

    /** What the model is offered. [extra] stands at the end of the screens. [all]: as if every group was open. */
    fun offered(extra: List<ToolSpec> = emptyList(), all: Boolean = false): List<ToolSpec> {
        val open = expanded.let { if (it.any(screens::contains)) it + SCREENS else it }
        val here = now()
        fun section(e: Listing) = if (all || e.group == null || e.group in open) e.full else e.door
        if (screens.isEmpty()) return here.mapNotNull(::section) + extra
        val (first, folded) = here.partition { it.group == null || it.group == SCREENS }
        return first.mapNotNull(::section) + (if (all || SCREENS in open) extra else emptyList()) + folded.mapNotNull(::section)
    }

    /** Groups that show all their tools: opened ones, and those that have no door to open them by. */
    val expanded: Set<String> get() = doorless + opened
    val used: Set<String> get() = usedGroups.toSet()

    private val doorless: Set<String> by lazy { folding.filter { g -> now().filter { it.group == g }.let { m -> m.isNotEmpty() && m.all { it.door == null } } }.toSet() }

    /** True when the group was closed until now. An open group never closes again in the same task. */
    fun open(group: String): Boolean = group in folding && group !in expanded && now().any { it.group == group } && opened.add(group)

    /** The group that opens because [tool] is called. [screen]: the one in use, for tools that belong to all of them. */
    fun openFor(tool: AgentTool, screen: String): String? {
        val group = groupOf(tool)
        if (group == null || tool.entry == Entry.Alone) return null
        if (group == SCREENS) return screen.takeIf { it in screens && open(it) }
        usedGroups += group
        return group.takeIf(::open)
    }

    /** The group of [tool], opened because an answer leads to it. */
    fun openNext(tool: AgentTool): String? = groupOf(tool)?.takeIf(::open)

    /** Up to four names of what a group brings. */
    fun examples(group: String): List<String> = now().filter { it.group == group && it.door == null }.take(EXAMPLES).map { it.tool.name }

    fun batchable(): List<String> = entries.values.filter { it.tool.batchable }.map { it.tool.name }

    /** For a call that names a tool nobody has. */
    fun names(): List<String> = entries.values.filter { !it.tool.offScreen && isHere(it) }.map { it.tool.name }

    companion object {
        const val SCREENS = "screens"
        private const val EXAMPLES = 4
        private val NAME = Regex("[A-Za-z0-9_-]{1,64}")

        /** The first of two tools with one name counts. The tools of Ezer come first, so nothing from outside can stand in their place. */
        fun usable(tools: List<AgentTool>): List<AgentTool> = tools.filter { NAME.matches(it.name) && it.name != DO_STEPS_TOOL }.distinctBy { it.name }
    }
}
