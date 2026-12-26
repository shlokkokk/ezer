package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.model.ToolSpec
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The tools of one capability. [folds]: only its doors are listed until the group opens. [changes]: looked at again before each request. */
class ToolShelf(
    val id: String, val folds: Boolean = false, val screens: Boolean = false, val changes: Boolean = false, val tools: () -> List<EngineTool>,
)

/**
 * All tools of one task, in a fixed order. The model service keeps the start of the list in a cache, so opening a group changes the list
 * only from that group on, and the words of a tool never change within a task.
 *
 * One bad tool costs only itself: a name that is taken, or that no model service accepts, is left out and told to [leftOut].
 */
class ToolBook(general: List<EngineTool>, shelves: List<ToolShelf>, private val leftOut: (String) -> Unit = {}) {
    private class Entry(val tool: EngineTool, val shelf: String?, val group: String?, val spec: ToolSpec, val brief: ToolSpec)

    private val shelves: List<ToolShelf> = shelves.distinctBy { it.id }.also { kept ->
        (shelves - kept.toSet()).forEach { leftOut("a second capability called ${it.id}") }
    }
    private val folding = this.shelves.filter { it.folds }.map { it.id }
    private val screenGroups = this.shelves.filter { it.folds && it.screens }.map { it.id }.toSet()

    private val entries = LinkedHashMap<String, Entry>()
    private val placeOf = HashMap<String, Int>()
    private val opened = linkedSetOf<String>()
    private val usedGroups = linkedSetOf<String>()

    init {
        add(general, null)
        this.shelves.forEach { add(toolsOf(it).orEmpty(), it.id) }
    }

    private fun toolsOf(shelf: ToolShelf): List<EngineTool>? = try { shelf.tools() } catch (e: Exception) {
        leftOut("the tools of ${shelf.id}: ${e.message ?: e::class.simpleName}")
        null
    }

    private fun add(tools: List<EngineTool>, shelf: String?) = tools.forEach { t ->
        // A general tool named here counts first, so nothing that comes from outside can stand in its place.
        val problem = when {
            !NAME.matches(t.name) -> "no model service accepts this name"
            t.name == STEPS || t.name in entries -> "the name is taken"
            else -> null
        }
        val entry = if (problem == null) runCatching { entryOf(t, shelf) }.getOrElse { leftOut("${t.name} (${shelf ?: "general"}): ${it.message}"); null }
            else { leftOut("${t.name} (${shelf ?: "general"}): $problem"); null }
        if (entry != null) {
            entries[t.name] = entry
            placeOf.getOrPut(t.name) { placeOf.size }
        }
    }

    private fun entryOf(t: EngineTool, shelf: String?): Entry {
        val sheet = t.sheet
        val full = spec(t.name, sheet)
        return Entry(t, shelf, groupOf(t), full, sheet.brief?.let { full.copy(description = it) } ?: full)
    }

    private fun groupOf(t: EngineTool): String? = when {
        t.capability in folding -> t.capability
        t.withScreens && screenGroups.isNotEmpty() -> SCREENS
        else -> null
    }

    /** Looks again at the capabilities whose tools come and go. The order of all others stays, and a tool that comes back takes its old place. */
    @Synchronized fun refresh() {
        for (shelf in shelves.filter { it.changes }) {
            // When a capability cannot say what it has, its tools stay as they were.
            val fresh = toolsOf(shelf) ?: continue
            val gone = entries.values.filter { it.shelf == shelf.id && fresh.none { f -> f === it.tool } }.map { it.tool.name }
            gone.forEach(entries::remove)
            add(fresh.filter { it.name !in entries }, shelf.id)
        }
    }

    /** A tool that exists for this task. Exactly this name, never one like it. */
    @Synchronized fun find(name: String): EngineTool? = entries[name]?.tool?.takeIf { it.available }

    /** Every tool of the task, also those that are not offered right now. */
    @Synchronized fun tools(): List<EngineTool> = sorted().map { it.tool }

    private fun sorted(): List<Entry> {
        val rank = (listOf(null, SCREENS) + folding).withIndex().associate { (i, g) -> g to i }
        return entries.values.sortedWith(compareBy({ rank.getValue(it.group) }, { placeOf.getValue(it.tool.name) }))
    }

    /** What the model is offered. [screenExtra] stands at the end of the screens. [all] shows every group as if it were open. */
    @Synchronized fun offered(screenExtra: List<ToolSpec> = emptyList(), all: Boolean = false): List<ToolSpec> {
        val open = if (all) (folding + SCREENS).toSet() else openGroups()
        val bySection = sorted().filter { it.tool.available && it.tool.offered }.groupBy { it.group }
        fun section(group: String?) = bySection[group].orEmpty().mapNotNull { e ->
            if (group == null || group in open) e.spec else e.brief.takeIf { e.tool.door != Door.Inside }
        }
        return buildList {
            addAll(section(null))
            if (screenGroups.isNotEmpty()) {
                addAll(section(SCREENS))
                if (SCREENS in open) addAll(screenExtra)
            }
            folding.forEach { addAll(section(it)) }
            if (screenGroups.isEmpty()) addAll(screenExtra)
        }
    }

    /** Groups that show all their tools: opened ones, and those that have no door to open them by. */
    val expanded: Set<String> @Synchronized get() = doorless() + opened
    val used: Set<String> @Synchronized get() = usedGroups.toSet()

    private fun members(group: String) = sorted().filter { it.group == group && it.tool.available }
    private fun doorless() = folding.filter { g -> members(g).let { m -> m.isNotEmpty() && m.all { it.tool.door == Door.Inside } } }.toSet()
    private fun openGroups(): Set<String> = expanded.let { if (it.any(screenGroups::contains)) it + SCREENS else it }

    /** True when the group was closed. An open group never closes again in the same task. */
    @Synchronized fun open(group: String): Boolean = group in folding && group !in expanded && members(group).isNotEmpty() && opened.add(group)

    /** The groups that open because [tool] is called. [screen] is the surface in use, for tools that belong to all of them. */
    @Synchronized fun openFor(tool: EngineTool, screen: String?): List<String> {
        val group = groupOf(tool) ?: return emptyList()
        if (tool.door == Door.Alone) return emptyList()
        if (group != SCREENS) usedGroups += group
        return listOfNotNull(if (group == SCREENS) screen?.takeIf { it in screenGroups } else group).filter(::open)
    }

    /** Up to four names of what an open group brings. */
    @Synchronized fun examples(group: String): List<String> = members(group).filter { it.tool.door == Door.Inside }.take(EXAMPLES).map { it.tool.name }

    @Synchronized fun batchable(): List<String> = sorted().filter { it.tool.batchable && it.tool.available }.map { it.tool.name }

    companion object {
        const val SCREENS = "screens"
        const val STEPS = "do_steps"
        const val REASON_WORDS = "Short note shown to the user as the step label."
        private const val EXAMPLES = 4
        private val NAME = Regex("[A-Za-z0-9_-]{1,64}")

        /** The schema a model service gets. The step label is added to every tool that has no `reason` of its own. */
        fun spec(name: String, sheet: ToolSheet): ToolSpec = ToolSpec(name, sheet.description, buildJsonObject {
            put("type", "object")
            put("properties", JsonObject(if (sheet.ownReason) sheet.fields else sheet.fields + (ToolSheet.REASON to buildJsonObject {
                put("type", "string"); put("description", REASON_WORDS)
            })))
            put("required", JsonArray(sheet.required.map(::JsonPrimitive)))
            put("additionalProperties", false)
        }.toString())
    }
}
