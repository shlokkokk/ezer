package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.normalize
import kotlin.math.hypot
import kotlin.math.min

const val STABLE_REF_MAX_SHIFT: Double = RELOCATE_MAX_SHIFT

/** A screen as the model knows it: its own number, and names of the elements that last from one look to the next. [toPort]: what the screen itself calls them. */
class ModelSnapshot(val snapshotId: String, val port: ScreenSnapshot, val elements: List<UiElement>, val toPort: Map<String, String>) {
    /** The screen with the lasting names everywhere, also in the tree. */
    val screen: ScreenSnapshot by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val lasting = toPort.entries.associate { (own, port) -> port to own }
        port.copy(snapshotId = snapshotId, elements = elements, windows = port.windows.map { w -> w.copy(nodes = w.nodes.map { it.withRefs(lasting) }) })
    }
}

enum class StaleCause(val wire: String) {
    SnapshotUnknown("snapshot_unknown"), RefNotInSnapshot("ref_not_in_snapshot"), RefRetired("ref_retired"), ElementMoved("element_moved"),
}

sealed interface Resolved {
    /** [relocated]: it was named from an earlier look. */
    data class Current(val portRef: String, val portSnapshotId: String, val relocated: Boolean) : Resolved
    data class Stale(val cause: StaleCause) : Resolved
}

/** Gives every look at a screen a number, and every element a name it keeps as long as it is surely the same one. Used by one task at a time. */
class RefStabilizer(private val prefix: String = "s") {
    private class Center(val x: Int, val y: Int)

    private var named = 0
    private var looks = 0
    private var firstSeen: Map<String, Int> = emptyMap()
    private val centers = LinkedHashMap<Int, Map<String, Center>>()

    var latest: ModelSnapshot? = null
        private set

    fun next(port: ScreenSnapshot): ModelSnapshot {
        looks++
        val kept = latest?.takeIf { it.port.packageName == port.packageName }?.let { keptFrom(it, port) }.orEmpty()
        val elements = port.elements.mapIndexed { i, e -> e.copy(ref = kept[i] ?: "@e${++named}") }
        val toPort = LinkedHashMap<String, String>().apply { elements.forEachIndexed { i, e -> put(e.ref, port.elements[i].ref) } }
        firstSeen = elements.associate { it.ref to (firstSeen[it.ref] ?: looks) }
        centers[looks] = elements.associate { it.ref to Center(it.centerX, it.centerY) }
        if (centers.size > KEEP_CENTERS) centers.remove(centers.keys.first())
        return ModelSnapshot("$prefix$looks", port, elements, toPort).also { latest = it }
    }

    /** Index in the new screen to the name the element had. */
    private fun keptFrom(was: ModelSnapshot, port: ScreenSnapshot): Map<Int, String> {
        val before = locators(was.port)
        val after = locators(port)
        val shortSide = min(port.width, port.height)
        val spot = shortSide * SAME_SPOT_SHIFT
        val still by lazy(LazyThreadSafetyMode.NONE) { stationary(before, after, spot) }
        val times = before.groupingBy(::key).eachCount()
        val byKey = after.withIndex().groupBy { key(it.value) }
        val kept = HashMap<Int, String>()
        for ((i, one) in before.withIndex()) {
            // Only the same element under the same name keeps its name. A changed text gets a new one, so that the change is seen.
            val index = byKey[key(one)]?.singleOrNull()?.index ?: continue
            val found = relocate(one, times.getValue(key(one)) > 1, listOf(after[index]), shortSide) { still }
            if (found !is Relocation.Found) continue
            // The rows of a list look alike: once it scrolls, a button of the same name may belong to another row.
            val inList = one.inList || after[index].inList
            if (!inList || still && one.shiftTo(after[index]) <= spot) kept[index] = was.elements[i].ref
        }
        return kept
    }

    /** No id and an empty one are the same. */
    private fun key(e: ElementLocator) = Triple(e.role, e.name, e.resourceId.orEmpty())

    private fun locators(s: ScreenSnapshot): List<ElementLocator> {
        val lists = s.elements.filter { it.scrollable && it.bounds.size == 4 }
        var before: String? = null
        return s.elements.map { e ->
            val x = normalize(e.centerX, s.width)
            val y = normalize(e.centerY, s.height)
            val inList = lists.any { it !== e && x in it.bounds[0]..it.bounds[2] && y in it.bounds[1]..it.bounds[3] }
            ElementLocator(e.role, e.name, e.resourceId, e.centerX, e.centerY, before, e.hint, inList).also { if (e.name.isNotBlank()) before = e.name }
        }
    }

    /** What the screen calls [ref] now, when it was named after the look [snapshotId]. */
    fun resolve(ref: String, snapshotId: String): Resolved {
        val now = latest ?: return Resolved.Stale(StaleCause.SnapshotUnknown)
        val look = snapshotId.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)?.toIntOrNull()?.takeIf { "$prefix$it" == snapshotId }
        val then = look?.let(centers::get) ?: return Resolved.Stale(StaleCause.SnapshotUnknown)
        val port = now.toPort[ref] ?: return Resolved.Stale(StaleCause.RefRetired)
        if (firstSeen.getValue(ref) > look) return Resolved.Stale(StaleCause.RefNotInSnapshot)
        val moved = look != looks && shift(then[ref], centers.getValue(looks).getValue(ref)) > min(now.port.width, now.port.height) * STABLE_REF_MAX_SHIFT
        return if (moved) Resolved.Stale(StaleCause.ElementMoved) else Resolved.Current(port, now.port.snapshotId, relocated = look != looks)
    }

    private fun shift(from: Center?, to: Center): Double = if (from == null) Double.MAX_VALUE else hypot((to.x - from.x).toDouble(), (to.y - from.y).toDouble())

    private companion object { const val KEEP_CENTERS = 20 }
}
