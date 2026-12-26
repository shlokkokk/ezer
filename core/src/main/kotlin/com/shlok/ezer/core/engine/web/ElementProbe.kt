package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.engine.web.ElementFusion.AxNode
import com.shlok.ezer.core.engine.web.ElementFusion.Box
import com.shlok.ezer.core.engine.web.ElementFusion.Frame
import com.shlok.ezer.core.engine.web.cdp.CdpSession
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

/**
 * Asks the browser about the elements of a page, so that [ElementFusion] can add what the page script cannot see. Everything has to fit into
 * [timeoutMs]: a list without the extra elements is better than a late one.
 */
class ElementProbe(private val session: CdpSession, private val timeoutMs: Long = DEFAULT_TIMEOUT_MS) {
    /** How to find an element again. [hits]: the nodes a tap on it can reach, [ownerId]: the node of the frame it is in. */
    data class Anchor(val backendId: Int, val hits: Set<Int>, val ownerId: Int?)

    /** Where an element is, in CSS pixels, and where to tap it. [onTop] is null when the browser did not say. */
    data class Placed(val box: Box, val onTop: Boolean?, val x: Double = (box.l + box.r) / 2, val y: Double = (box.t + box.b) / 2)

    sealed interface Outcome {
        /** [anchors]: for the elements that the page script does not know. */
        class Fused(val result: ElementFusion.Result, val anchors: Map<String, Anchor>, val stats: String) : Outcome
        data class Skipped(val reason: String) : Outcome
    }

    private class Ref(val objectId: String?, val backendId: Int?, val frameId: String?)
    private class Unusable(message: String) : Exception(message)

    /** [refNodes]: an expression that gives the elements of [page] in the same order. [scale]: screen pixels in a CSS pixel. */
    suspend fun enrich(page: ScreenSnapshot, refNodes: String, scale: Double): Outcome = try {
        withTimeoutOrNull(timeoutMs) { probe(page, refNodes, scale) } ?: Outcome.Skipped("timeout after $timeoutMs ms")
    } catch (e: Unusable) {
        Outcome.Skipped(e.message.orEmpty())
    } finally {
        // The browser would keep the elements for as long as the page is open.
        withContext(NonCancellable) { orNull { session.send("Runtime.releaseObjectGroup", buildJsonObject { put("objectGroup", GROUP) }, timeoutMs = RELEASE_TIMEOUT_MS) } }
    }

    private suspend fun probe(page: ScreenSnapshot, refNodes: String, scale: Double): Outcome = coroutineScope {
        val started = System.nanoTime()
        val asked = async { refs(refNodes, page.elements.size) }
        val frames = ask("Page.getFrameTree") {}?.let { it["frameTree"] as? JsonObject }?.let(::parseFrameTree).orEmpty()
        val main = async { frames.firstOrNull()?.let { axTree(it.id) }.orEmpty() }
        val refs = asked.await()
        val owners = owners(page, refs, frames)
        val ax = main.await() + hidden(owners, frames).map { async { axTree(it) } }.awaitAll().flatten()
        val known = ElementFusion.Input(page.elements, refs.map { it.backendId }, owners, frames, ax, emptyMap(), emptyMap(), emptySet(), scale, page.width, page.height)

        val candidates = ElementFusion.candidates(known)
        val anchors = candidates.associate { c -> c.node.backendId!! to Anchor(c.node.backendId, ElementFusion.subtreeIds(ax, c.node), c.ownerId) }
        val places = async { anchors.values.map { a -> async { a.backendId to place(a) } }.awaitAll() }
        val heard = ElementFusion.listenerProbes(known).map { i -> async { refs[i].backendId?.takeIf { refs[i].objectId?.let { o -> listens(o) } == true } } }.awaitAll()
        val placed = places.await().mapNotNull { (id, p) -> p?.let { id to it } }.toMap()

        val result = ElementFusion.fuse(known.copy(boxes = placed.mapValues { it.value.box }, onTop = placed.mapNotNull { (id, p) -> p.onTop?.let { id to it } }.toMap(), listeners = heard.filterNotNull().toSet()))
        val own = result.backendIds.filterKeys { it !in result.pageRefs }.mapNotNull { (ref, id) -> anchors[id]?.let { ref to it } }.toMap()
        Outcome.Fused(result, own, "${page.elements.size} from the page, ${ax.size} nodes in ${frames.size} frames, ${candidates.size} candidates, ${own.size} added, ${(System.nanoTime() - started) / 1_000_000} ms")
    }

    /** The elements the page script listed, as the browser knows them. */
    private suspend fun refs(expression: String, expected: Int): List<Ref> = coroutineScope {
        val answer = session.send("Runtime.evaluate", buildJsonObject { put("expression", expression); put("objectGroup", GROUP); put("returnByValue", false); put("silent", true) }, timeoutMs = timeoutMs)
        val list = (answer["result"] as? JsonObject)?.text("objectId")?.takeIf { "exceptionDetails" !in answer } ?: throw Unusable("page script has no ref table")
        val entries = ask("Runtime.getProperties") { put("objectId", list); put("ownProperties", true) }?.list("result") ?: throw Unusable("ref table unreadable")
        val nodes = entries.filterIsInstance<JsonObject>().mapNotNull { p -> p.text("name")?.toIntOrNull()?.let { it to (p["value"] as? JsonObject)?.text("objectId") } }.sortedBy { it.first }
        if (nodes.map { it.first } != List(expected) { it }) throw Unusable("ref table has ${nodes.size} entries for $expected elements")
        nodes.map { (_, id) -> async {
            val node = id?.let { ask("DOM.describeNode") { put("objectId", it) } }?.get("node") as? JsonObject
            Ref(id, node?.whole("backendNodeId"), node?.text("frameId"))
        } }.awaitAll()
    }

    /** Which frame each frame element shows. Where the element does not say so, the frame is asked for its element. */
    private suspend fun owners(page: ScreenSnapshot, refs: List<Ref>, frames: List<Frame>): Map<Int, String> = coroutineScope {
        val told = refs.mapNotNull { r -> r.backendId?.let { id -> r.frameId?.let { id to it } } }.toMap()
        val silent = refs.filterIndexed { i, r -> page.elements[i].role == "frame" && r.backendId != null && r.frameId == null }.mapNotNull { it.backendId }.toSet()
        if (silent.isEmpty()) return@coroutineScope told
        told + frames.drop(1).filter { it.id !in told.values }.take(MAX_FRAMES).map { f -> async { frameOwner(f.id)?.takeIf { it in silent }?.let { it to f.id } } }.awaitAll().filterNotNull()
    }

    /** The frames whose inside the page script could not list: those behind a frame element, and what is in them. */
    private fun hidden(owners: Map<Int, String>, frames: List<Frame>): List<String> {
        val inside = HashSet(owners.values)
        // A frame stands behind the one it is in.
        for (f in frames) if (f.parent in inside) inside += f.id
        return frames.drop(1).map { it.id }.filter { it in inside }.take(MAX_FRAMES)
    }

    private suspend fun frameOwner(frameId: String): Int? = ask("DOM.getFrameOwner") { put("frameId", frameId) }?.whole("backendNodeId")

    private suspend fun axTree(frameId: String): List<AxNode> =
        ask("Accessibility.getFullAXTree") { put("frameId", frameId) }?.list("nodes")?.filterIsInstance<JsonObject>()?.let { parseAxTree(it, frameId) }.orEmpty()

    private suspend fun listens(objectId: String): Boolean =
        ask("DOMDebugger.getEventListeners") { put("objectId", objectId) }?.list("listeners").orEmpty().any { (it as? JsonObject)?.text("type") in TAP_EVENTS }

    /** Where the element is right now. For a frame from another site the browser may count from the corner of the frame, so both are tried. */
    suspend fun place(anchor: Anchor): Placed? {
        val box = boxOf(anchor.backendId) ?: return null
        val frame = anchor.ownerId?.let { boxOf(it, content = true) }
        val here = look(box, frame, anchor.hits)
        if (here.onTop == true || frame == null) return here
        val shifted = look(Box(box.l + frame.l, box.t + frame.t, box.r + frame.l, box.b + frame.t), frame, anchor.hits)
        return if (shifted.onTop == true) shifted else here
    }

    /** Brings the element into view first. Null when it is gone. */
    suspend fun locate(anchor: Anchor): Placed? = withTimeoutOrNull(LOCATE_TIMEOUT_MS) {
        ask("DOM.scrollIntoViewIfNeeded") { put("backendNodeId", anchor.backendId) }
        place(anchor)
    }

    private suspend fun look(box: Box, frame: Box?, hits: Set<Int>): Placed {
        val seen = if (frame == null) box else box and frame
        if (seen.r <= seen.l || seen.b <= seen.t) return Placed(box, false)
        val spot = Placed(seen, null)
        val hit = ask("DOM.getNodeForLocation") { put("x", spot.x.roundToInt()); put("y", spot.y.roundToInt()); put("includeUserAgentShadowDOM", true) }?.whole("backendNodeId")
        return Placed(box, hit?.let { it in hits }, spot.x, spot.y)
    }

    private suspend fun boxOf(backendId: Int, content: Boolean = false): Box? =
        (ask("DOM.getBoxModel") { put("backendNodeId", backendId) }?.get("model") as? JsonObject)?.list(if (content) "content" else "border")?.let(::quadBox)

    /** Null when the browser says no. One element that is gone does not spoil the rest. */
    private suspend fun ask(method: String, params: JsonObjectBuilder.() -> Unit): JsonObject? = orNull { session.send(method, buildJsonObject(params), timeoutMs = timeoutMs) }

    private suspend fun <T> orNull(act: suspend () -> T): T? = try { act() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    companion object {
        const val DEFAULT_TIMEOUT_MS: Long = 1_500
        const val LOCATE_TIMEOUT_MS: Long = 1_000
        const val MAX_FRAMES: Int = 20
        private const val RELEASE_TIMEOUT_MS = 300L
        private const val GROUP = "ezer-elements"
        private val TAP_EVENTS = setOf("click", "mousedown", "mouseup", "pointerdown", "pointerup", "touchstart", "touchend")

        /** Each frame before the ones in it. */
        fun parseFrameTree(tree: JsonObject): List<Frame> {
            val out = ArrayList<Frame>()
            val open = ArrayDeque(listOf(tree))
            while (open.isNotEmpty()) {
                val t = open.removeFirst()
                (t["frame"] as? JsonObject)?.let { f -> f.text("id")?.let { out += Frame(it, f.text("parentId")) } }
                open.addAll(0, t.list("childFrames").filterIsInstance<JsonObject>())
            }
            return out
        }

        /** The browser sends the nodes in any order. The place of each comes from the lists of children. */
        fun parseAxTree(nodes: List<JsonObject>, frameId: String): List<AxNode> {
            val byId = LinkedHashMap<String, JsonObject>()
            for (n in nodes) n.text("nodeId")?.let { byId.putIfAbsent(it, n) }
            val order = LinkedHashMap<String, Int>()
            val roots = byId.filterValues { it.text("parentId").let { p -> p == null || p !in byId } }.keys
            for (start in roots + byId.keys) {
                val open = ArrayDeque(listOf(start))
                while (open.isNotEmpty()) {
                    val id = open.removeFirst()
                    val n = byId[id] ?: continue
                    if (id in order) continue
                    order[id] = order.size
                    open.addAll(0, n.list("childIds").mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
                }
            }
            return byId.map { (id, n) ->
                AxNode(id, n.text("parentId"), frameId, order.getValue(id), n.whole("backendDOMNodeId"), n.value("role"), n.value("name"), n.flag("ignored"), states(n.list("properties")))
            }
        }

        private fun JsonObject.value(name: String) = (this[name] as? JsonObject)?.text("value").orEmpty()

        /** The states that are on. `mixed` counts as on. */
        private fun states(properties: List<Any?>): Set<String> = properties.filterIsInstance<JsonObject>().mapNotNullTo(LinkedHashSet()) { p ->
            val value = ((p["value"] as? JsonObject)?.get("value") as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
            p.text("name")?.takeIf { value != null && value.isNotEmpty() && value != "false" && value != "undefined" }
        }

        /** The four corners of an element, which may be turned, as a box around them. */
        fun quadBox(quad: List<*>): Box? {
            val n = quad.map { (it as? JsonPrimitive)?.doubleOrNull?.takeIf(Double::isFinite) ?: return null }
            if (n.size != 8) return null
            val (x, y) = n.filterIndexed { i, _ -> i % 2 == 0 } to n.filterIndexed { i, _ -> i % 2 == 1 }
            return Box(x.min(), y.min(), x.max(), y.max())
        }
    }
}
