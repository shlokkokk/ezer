package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiStates
import com.shlok.ezer.core.screen.uistate.normalize
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.min

/**
 * Two views of one page made into one list. The page script knows where everything is but cannot look into a page of another site or a closed
 * component. The accessibility tree of the browser knows names, roles and those parts too, but not what is covered.
 */
object ElementFusion {
    /** A node of the accessibility tree. [order]: its place when the tree is read from top to bottom. */
    data class AxNode(
        val id: String, val parent: String?, val frameId: String, val order: Int, val backendId: Int?, val role: String, val name: String, val ignored: Boolean, val states: Set<String>,
    )

    /** In CSS pixels of the whole page. */
    data class Box(val l: Double, val t: Double, val r: Double, val b: Double) {
        internal val area: Double get() = max(0.0, r - l) * max(0.0, b - t)
        internal infix fun and(o: Box) = Box(max(l, o.l), max(t, o.t), min(r, o.r), min(b, o.b))

        /** Whether both are the same spot, give or take a border. */
        internal fun covers(o: Box): Boolean = (this and o).area.let { it > 0 && it / (area + o.area - it) >= SAME_SPOT }
        internal fun mostly(o: Box): Boolean = (this and o).area.let { it > 0 && it / min(area, o.area) >= SAME_SPOT }
        internal fun holdsMiddleOf(o: Box): Boolean = (o.l + o.r) / 2 in l..r && (o.t + o.b) / 2 in t..b
    }
    data class Frame(val id: String, val parent: String?)

    /** Something only the accessibility tree has. [placeholder]: the element of the page that stands for its frame, [ownerId]: the node of it. */
    data class Candidate(val node: AxNode, val placeholder: Int?, val ownerId: Int?)

    data class Input(
        val page: List<UiElement>,
        /** The node of each element in [page], where it is known. */
        val pageIds: List<Int?>,
        /** Frame elements, and which frame they show. */
        val owners: Map<Int, String>,
        val frames: List<Frame>, val ax: List<AxNode>, val boxes: Map<Int, Box>,
        /** Whether a tap on the node would reach it. */
        val onTop: Map<Int, Boolean>,
        /** Nodes that react to a tap. */
        val listeners: Set<Int>,
        /** Screen pixels in a CSS pixel. */
        val scale: Double,
        val width: Int, val height: Int, val budget: Int = DEFAULT_BUDGET,
    )

    enum class Origin { PAGE, BOTH, AX }

    data class Result(
        val elements: List<UiElement>,
        /** The number an element has in the page script. */
        val pageRefs: Map<String, String>,
        val backendIds: Map<String, Int>, val origins: Map<String, Origin>, val frameOwners: Map<String, Int>,
        /** How many were left out because there were too many. */
        val omitted: Int,
    )

    private class Item(val element: UiElement, val backendId: Int?, val pageRef: String?, val origin: Origin, val ownerId: Int? = null)

    const val DEFAULT_BUDGET: Int = 400
    const val MAX_CANDIDATES: Int = 60
    const val MAX_LISTENER_PROBES: Int = 40
    private const val END = -1
    private const val NAME_CHARS = 80
    private const val SAME_SPOT = 0.5

    private val SAME_ROLE = setOf("button", "link", "checkbox", "radio", "switch", "tab", "menuitem", "option", "menuitemcheckbox", "menuitemradio", "treeitem", "listbox", "combobox", "slider", "textbox", "image", "heading")
    private val OTHER_ROLE = mapOf(
        "searchbox" to "textbox", "spinbutton" to "textbox", "img" to "image", "PopUpButton" to "combobox", "DisclosureTriangle" to "button", "ToggleButton" to "button",
        "Iframe" to "frame", "IframePresentational" to "frame",
    )
    /** The page script knows these better. */
    private val OWN_ROLE = setOf("file", "frame")
    private val PASSIVE = setOf("image", "heading", "frame", "text")

    /** The word the model knows for a role of the browser. Null when the role says nothing worth showing. */
    fun role(axRole: String): String? = OTHER_ROLE[axRole] ?: axRole.takeIf { it in SAME_ROLE }

    private val TAPPED = (SAME_ROLE + OTHER_ROLE.values) - PASSIVE - "textbox"
    private fun acts(axRole: String) = role(axRole)?.let { it !in PASSIVE } == true

    fun candidates(input: Input): List<Candidate> {
        val listed = input.pageIds.filterNotNull().toSet()
        val byId = input.ax.associateBy { it.frameId to it.id }
        val interactive = input.page.indices.filter { input.page[it].run { clickable || editable } }.mapNotNullTo(HashSet()) { input.pageIds.getOrNull(it) }
        val places = placeholders(input)
        fun insideListed(node: AxNode): Boolean = ancestors(byId, node).any { it.backendId in interactive }
        return input.ax.asSequence().filter { !it.ignored && it.backendId != null && it.backendId !in listed && acts(it.role) && (it.frameId in places || !insideListed(it)) }
            .map { node -> places[node.frameId].let { Candidate(node, it?.first, it?.second) } }
            // First what the page script surely missed.
            .sortedWith(compareBy({ it.placeholder == null }, { it.node.order })).take(MAX_CANDIDATES).toList()
    }

    private fun ancestors(byId: Map<Pair<String, String>, AxNode>, node: AxNode): Sequence<AxNode> {
        val seen = HashSet<String>()
        return generateSequence(node) { n -> n.parent?.takeIf(seen::add)?.let { byId[n.frameId to it] } }.drop(1)
    }

    /** For each frame the page script cannot read: the element that stands for it, or for the frame around it. */
    private fun placeholders(input: Input): Map<String, Pair<Int, Int>> {
        val direct = HashMap<String, Pair<Int, Int>>()
        input.pageIds.forEachIndexed { i, id -> if (id != null && input.page.getOrNull(i)?.role == "frame") input.owners[id]?.let { direct[it] = i to id } }
        val parents = input.frames.associate { it.id to it.parent }
        val all = HashMap(direct)
        for (frame in input.frames) {
            val seen = HashSet<String>()
            generateSequence(frame.id) { parents[it] }.takeWhile(seen::add).firstNotNullOfOrNull { direct[it] }?.let { all[frame.id] = it }
        }
        return all
    }

    /** The nodes a tap on [node] can hit: itself and everything in it. */
    fun subtreeIds(ax: List<AxNode>, node: AxNode): Set<Int> {
        val children = ax.filter { it.frameId == node.frameId }.groupBy { it.parent }
        val ids = LinkedHashSet<Int>()
        val seen = HashSet<String>()
        val open = ArrayDeque(listOf(node))
        while (open.isNotEmpty()) {
            val n = open.removeFirst()
            if (!seen.add(n.id)) continue
            n.backendId?.let(ids::add)
            children[n.id]?.let(open::addAll)
        }
        return ids
    }

    /** The part of a candidate that can be seen. Null when nothing of it can. */
    fun clip(input: Input, candidate: Candidate): Box? {
        val box = input.boxes[candidate.node.backendId] ?: return null
        val around = candidate.placeholder?.let { boxOf(input.page[it], input) } ?: Box(0.0, 0.0, input.width / input.scale, input.height / input.scale)
        return (box and around).takeIf { (it.r - it.l) * input.scale >= 1 && (it.b - it.t) * input.scale >= 1 }
    }

    private fun boxOf(e: UiElement, input: Input): Box {
        fun part(i: Int, all: Int) = e.bounds.getOrElse(i) { 0 } * (all - 1) / 999.0 / input.scale
        return Box(part(0, input.width), part(1, input.height), part(2, input.width), part(3, input.height))
    }

    /** The places in the page list of plain things that may still react to a tap. */
    fun listenerProbes(input: Input): List<Int> {
        val ax = byBackend(input.ax)
        return input.page.indices.filter { i ->
            val e = input.page[i]
            val id = input.pageIds.getOrNull(i)
            id != null && isPlain(e) && ax[id]?.takeUnless { it.ignored }?.let { acts(it.role) } != true
        }.take(MAX_LISTENER_PROBES)
    }

    private fun isPlain(e: UiElement) = !e.clickable && !e.editable && e.role in PASSIVE && e.role != "frame"

    private fun byBackend(ax: List<AxNode>): Map<Int, AxNode> = HashMap<Int, AxNode>().also { all -> for (n in ax) n.backendId?.let { all.putIfAbsent(it, n) } }

    fun fuse(input: Input): Result {
        val ax = byBackend(input.ax)
        val nodes = input.page.indices.map { i -> input.pageIds.getOrNull(i)?.let(ax::get) }
        val items = input.page.mapIndexed { i, e ->
            val id = input.pageIds.getOrNull(i)
            val merged = merge(e, nodes[i]?.takeUnless { it.ignored }, id in input.listeners)
            Item(merged, id, e.ref, if (nodes[i] == null) Origin.PAGE else Origin.BOTH)
        }
        val extra = axOnly(input).sortedBy { it.first.node.order }.groupBy({ (candidate, _) ->
            // In its frame, else next to the thing of the page that is nearest to it in the tree, else at the end.
            val near = nodes.indices.filter { nodes[it]?.frameId == candidate.node.frameId }
            candidate.placeholder ?: near.lastOrNull { nodes[it]!!.order < candidate.node.order } ?: nodes.lastIndex
        }, { it.second })
        val all = items.flatMapIndexed { i, item -> listOf(item) + extra[i].orEmpty() } + extra[END].orEmpty()
        val kept = budget(all, input.budget)
        val refs = kept.indices.map { "@e${it + 1}" }
        fun <T : Any> each(value: (Item) -> T?): Map<String, T> = LinkedHashMap<String, T>().also { m -> kept.forEachIndexed { i, item -> value(item)?.let { m[refs[i]] = it } } }
        return Result(kept.mapIndexed { i, item -> item.element.copy(ref = refs[i]) }, each { it.pageRef }, each { it.backendId }, each { it.origin }, each { it.ownerId }, all.size - kept.size)
    }

    private fun merge(e: UiElement, node: AxNode?, listens: Boolean): UiElement {
        val promoted = if (listens && isPlain(e)) e.copy(role = if (e.role == "text") "button" else e.role, clickable = true) else e
        if (node == null) return promoted
        val role = role(node.role)
        val ownRole = e.role in OWN_ROLE || role == null || role == "frame" || role in PASSIVE && promoted.role != "text"
        val shownRole = if (ownRole) promoted.role else role!!
        val name = clean(node.name).takeUnless { it.isEmpty() || (e.editable || e.role == "textbox" || shownRole == "textbox") && e.name.isNotBlank() } ?: e.name
        val disabled = "disabled" in node.states
        return promoted.copy(
            role = shownRole, name = name, clickable = !disabled && (promoted.clickable || shownRole in TAPPED),
            editable = (e.editable || "editable" in node.states && shownRole == "textbox") && !disabled && "readonly" !in node.states, focused = e.focused || "focused" in node.states,
            states = e.states + shown(node),
        )
    }

    private fun shown(node: AxNode): Set<String> = node.states.filterTo(LinkedHashSet()) { it in UiStates.ALL }

    private fun clean(name: String) = name.replace(BLANKS, " ").trim().takeWhole(NAME_CHARS)
    private val BLANKS = Regex("\\s+")

    private fun axOnly(input: Input): List<Pair<Candidate, Item>> {
        val byId = input.ax.associateBy { it.frameId to it.id }
        val unknown = input.page.indices.filter { input.pageIds.getOrNull(it) == null }.map { input.page[it] }
        val found = ArrayList<Triple<Candidate, Item, Box>>()
        for (c in candidates(input)) {
            val box = clip(input, c) ?: continue
            // In a readable page the script would have listed it, unless it is hidden: only a tap that reaches it proves the opposite.
            val onTop = input.onTop[c.node.backendId]
            if (onTop == false || onTop == null && c.placeholder == null) continue
            val e = element(input, c.node, box)
            if (unknown.any { it.role != "frame" && boxOf(it, input).let { spot -> (it.clickable || it.editable) && spot.covers(box) || it.name == e.name && spot.holdsMiddleOf(box) } }) continue
            val above = ancestors(byId, c.node).map { it.backendId }.toSet()
            if (found.any { (other, item, spot) -> other.node.backendId in above && (e.name.isEmpty() || item.element.name == e.name) || item.element.name == e.name && other.node.role == c.node.role && spot.covers(box) }) continue
            found += Triple(c, Item(e, c.node.backendId, null, Origin.AX, c.ownerId), box)
        }
        return found.map { it.first to it.second }
    }

    private fun element(input: Input, node: AxNode, box: Box): UiElement {
        fun px(css: Double) = (css * input.scale).roundToInt()
        fun part(css: Double, all: Int) = normalize(px(css), all)
        fun middle(from: Double, to: Double, all: Int) = ((px(from) + px(to)) / 2).coerceIn(0, max(0, all - 1))
        val role = role(node.role)!!
        val works = "disabled" !in node.states
        val field = role == "textbox"
        val editable = field && works && "readonly" !in node.states
        return UiElement(
            ref = "", role = role, name = clean(node.name),
            centerX = middle(box.l, box.r, input.width), centerY = middle(box.t, box.b, input.height),
            bounds = listOf(part(box.l, input.width), part(box.t, input.height), part(box.r, input.width), part(box.b, input.height)),
            resourceId = null, clickable = works && !field, editable = editable, scrollable = false, focused = "focused" in node.states,
            // The tree does not say whether it is a password, so it is treated like one.
            secret = editable, states = shown(node),
        )
    }

    /** Leaves out what helps least, from the end of the page. */
    private fun budget(items: List<Item>, max: Int): List<Item> {
        var over = items.size - max
        if (over <= 0) return items
        val out = HashSet<Int>()
        for (worth in 0..2) for (i in items.indices.reversed()) {
            if (over == 0) break
            if (worth(items[i].element) == worth) { out += i; over-- }
        }
        return items.filterIndexed { i, _ -> i !in out }
    }

    private fun worth(e: UiElement) = if (!e.meaningful) 0 else if (e.clickable || e.editable || e.scrollable) 2 else 1
}
