package com.shlok.ezer.core.engine.screen.session

import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.engine.screen.ActionEffect
import com.shlok.ezer.core.engine.screen.EffectFeedback
import com.shlok.ezer.core.engine.screen.EffectKind
import com.shlok.ezer.core.engine.screen.EffectTuning
import com.shlok.ezer.core.engine.screen.FrameDiff
import com.shlok.ezer.core.engine.screen.FrameGrid
import com.shlok.ezer.core.engine.screen.InterfaceUpdate
import com.shlok.ezer.core.engine.screen.LimitNotice
import com.shlok.ezer.core.engine.screen.ModelSnapshot
import com.shlok.ezer.core.engine.screen.PortFacts
import com.shlok.ezer.core.engine.screen.RefStabilizer
import com.shlok.ezer.core.engine.screen.ScreenJson
import com.shlok.ezer.core.engine.screen.TextLinks
import com.shlok.ezer.core.engine.screen.TreeAdequacy
import com.shlok.ezer.core.engine.screen.TreeCheck
import com.shlok.ezer.core.engine.screen.TreeQuality
import com.shlok.ezer.core.engine.screen.UiTreeJson
import com.shlok.ezer.core.engine.screen.VisibleText
import com.shlok.ezer.core.engine.screen.sight.LocateRegistry
import com.shlok.ezer.core.engine.screen.sight.Locator
import com.shlok.ezer.core.engine.screen.sight.VisionService
import com.shlok.ezer.core.engine.screen.visual.Recall
import com.shlok.ezer.core.engine.screen.visual.Shots
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.screen.observation.Look
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.uistate.OpenedElsewhere
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.Surface
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.Verification
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import com.shlok.ezer.core.tool.StepTimer
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The most elements of a page the model is shown. A phone screen is shown whole. */
const val MAX_ELEMENTS: Int = 200

/** What was asked for by sight, and what the picture says is there. [unverified]: nothing backs it up. */
data class Located(val target: String, val text: String?, val seen: String?, val unverified: Boolean = false)

/** The screen before an action. */
class EffectProbe(before: ScreenSnapshot?, frame: FrameGrid?) {
    var before: ScreenSnapshot? = before
        internal set
    var frame: FrameGrid? = frame
        internal set
}

/** How pictures are used. [adaptive]: only where the elements do not tell enough. [recorded]: they are kept for the user as well. */
internal class PictureUse(val seen: Boolean, val adaptive: Boolean, val recorded: Boolean)

/**
 * What one task knows about one screen: what the model was shown, and what an action did to it.
 * [lastRead]: the text the model has read last, on any screen.
 */
internal class ScreenSession(val surface: Surface, stableRefs: Boolean, private val pictures: PictureUse, private val lastRead: () -> String?, val shots: Shots, private val sight: VisionService?, private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    val screen: ScreenPort get() = surface.screen
    val stabilizer: RefStabilizer? = if (stableRefs) RefStabilizer(surface.family.snapshotPrefix) else null

    val located = LocateRegistry()
    val locatedInfo = HashMap<String, Located>()
    val locator: Locator? = sight?.let { Locator(screen, it, located, surface.family) }

    /** The model was told what the picture shows, so a point it taps has to say what it is. */
    var described: Boolean = false

    var lastSnapshot: ScreenSnapshot? = null
    val recentSnapshots = ArrayDeque<ScreenSnapshot>()
    val readAt = HashMap<String, Long>()

    /** Snapshots still in the model's sight, null for all of them. */
    var visible: Set<String>? = null

    /** How often the screen was read for the model. */
    var reads: Int = 0
        private set

    /** The screen is no longer what the model read. */
    var stale: Boolean = false
        private set

    private var textOnlyDepth = 0
    private var shown: ModelSnapshot? = null

    /** The whole list and the differences that lead to [shown]. */
    private val chain = ArrayList<String>()
    private val issued = object : LinkedHashMap<String, Unit>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>) = size > ISSUED_MEMORY
    }
    private var accessRevision = 0L
    private var pendingProbe: EffectProbe? = null

    /** A look at the screen that is still good for the coming action, under the id the model knows. */
    private var primed: Pair<String, ScreenSnapshot>? = null
    private var lastTree: TreeCheck? = null

    private val elementsLimit = if (surface.id == PHONE) Int.MAX_VALUE else MAX_ELEMENTS

    /** No picture is taken in [body]. */
    suspend fun <T> textOnly(body: suspend () -> T): T {
        textOnlyDepth++
        try { return body() } finally { textOnlyDepth-- }
    }

    fun clearLocated() {
        located.clear()
        locatedInfo.clear()
        described = false
    }

    fun owns(snapshotId: String): Boolean = snapshotId in issued || located.knows(snapshotId)

    /** Ezer itself moved the page, for instance while waiting. */
    fun movedByEzer() { stale = true }

    /** Fails when the app in front is blocked. When the list has changed, what was read under the old one is forgotten. */
    suspend fun checkAppAccess(after: Boolean = false) {
        val revision = screen.appAccess?.current()?.revision
        if (revision != null && revision != accessRevision) {
            forget()
            accessRevision = revision
        }
        screen.checkAppAccess()
    }

    private fun forget() {
        clearLocated()
        primed = null
        lastSnapshot = null
        recentSnapshots.clear()
        readAt.clear()
        shown = null
        chain.clear()
        stale = true
    }

    /** Reads the screen for the model. [internal]: for Ezer only, the model does not get to see it. */
    suspend fun snapshot(internal: Boolean = false): ScreenSnapshot {
        val first = screen.snapshot()
        val port = if (blank(first)) { delay(BLANK_RETRY_MS); attempt { screen.snapshot() }?.takeUnless(::blank) ?: first } else first
        val seen = stabilizer?.next(port)?.also { if (!internal) current = it }?.screen ?: port
        if (internal) return seen
        reads++
        stale = false
        lastSnapshot = seen
        lastTree = null
        issued[seen.snapshotId] = Unit
        recentSnapshots.addLast(seen)
        readAt[seen.snapshotId] = nowMs()
        while (recentSnapshots.size > RECENT_SNAPSHOTS) readAt.remove(recentSnapshots.removeFirst().snapshotId)
        return seen
    }

    private var current: ModelSnapshot? = null

    private val ScreenSnapshot.nothingOpen: Boolean get() = packageName == null && elements.isEmpty() && !hasWindow

    /** Whether there is anything to show. */
    suspend fun somethingOpen(): Boolean = peek()?.nothingOpen == false

    /** A window without anything in it, which an app shows while it opens. */
    private fun blank(s: ScreenSnapshot) = s.hasWindow && !s.protected && s.unreadableApp == null && s.elements.size <= 1 && s.elements.none { it.name.isNotBlank() }

    /** A look for Ezer itself. Null when the screen cannot be read. */
    suspend fun peek(): ScreenSnapshot? = attempt { screen.peek() }

    fun clearPrimed() { primed = null }

    fun prime(s: ScreenSnapshot) { primed = s.snapshotId to s }

    /** The screen as the model gets it. [adaptive]: with a picture when the elements do not tell enough. [rechecked]: the screen may have become a protected one since. */
    suspend fun observe(withImage: Boolean, recordFrame: Boolean, adaptive: Boolean = false, rechecked: Boolean = false): ToolExecution {
        val s = snapshot()
        val read = readTree(s)
        val reason = if (adaptive) reason(s, read) else null
        val png = when {
            rechecked -> if (s.protected || s.captureError != null) null else (if (pictures.recorded) picture(s) else null) ?: safePicture()
            withImage || recordFrame || reason != null -> if (textOnlyDepth > 0) null else picture(s)
            else -> null
        }
        val given = png?.takeIf { withImage || reason != null }
        val id = remember(s, png, read.lines)
        showWhole(s)
        val content = buildJsonObject {
            put("ok", true)
            place(s)
            put("snapshotId", s.snapshotId)
            put("screenshotId", id)
            if (reason != null && (given != null || !rechecked)) put("imageReason", reason)
            quality(read)
            put("screenChangedDuringRead", s.changedDuringRead)
            if (s.changedDuringRead) put("note", Feedback["changed_during_read"])
            s.opened?.let { put("opened", opened(it)) }
            state(s, read)
            putJsonObject("viewport") { put("width", s.width); put("height", s.height) }
            val (elements, hidden) = ScreenJson.elements(s, elementsLimit)
            put("elements", elements)
            if (s.windows.isNotEmpty()) put("tree", UiTreeJson.windows(s))
            texts(s, read)
            val omitted = hidden + (s.web?.omitted ?: 0)
            put("truncated", omitted > 0 || s.web?.truncated == true)
            if (omitted > 0) put("omitted", omitted)
        }
        return ToolExecution(content, frame = png, images = listOfNotNull(given), imageIds = if (given == null) emptyList() else listOf(id), place = placeOf(s)).observing(readingOf(s, read.lines, surface.id))
    }

    private fun showWhole(s: ScreenSnapshot) {
        chain.clear()
        shown = if (s.protected) null else current?.takeIf { stabilizer != null }?.also { chain += it.snapshotId }
    }

    private fun remember(s: ScreenSnapshot, png: ByteArray?, ocr: List<VisibleTextLine>): Int {
        val id = shots.next()
        shots.remember(Recall(id, shots.step, s.packageName, png?.takeIf { pictures.seen }, readingOf(s, ocr, surface.id).text))
        return id
    }

    private fun JsonObjectBuilder.place(s: ScreenSnapshot) {
        val web = s.web
        put(surface.family.placeKey, s.packageName ?: s.unreadableApp)
        if (web == null) return
        put("url", web.url)
        put("title", web.title)
        put("tabId", web.tabId)
        web.dialog?.let { put("dialog", dialogJson(it)) }
    }

    private fun JsonObjectBuilder.quality(read: TreeRead) {
        if (!read.check.poor) return
        put("treeQuality", read.check.quality!!.wire)
        read.missing?.let { put("ocr", it) }
    }

    /** Why the screen is not what the model may expect, and what to do about it. */
    private fun JsonObjectBuilder.state(s: ScreenSnapshot, read: TreeRead, after: Boolean = false) {
        val unreadable = !s.protected && s.captureError == null && s.unreadableApp != null && s.elements.none { it.meaningful } && read.lines.isEmpty()
        if (s.protected) put("protected", true) else s.captureError?.let { put("captureError", it) }
        if (unreadable) put("readable", false)
        val hint = when {
            s.protected -> Feedback["protected"]
            s.captureError != null -> Feedback["display_capture_unavailable"]
            unreadable -> {
                val app = "app" to s.unreadableApp
                if (!read.check.poor) Feedback.format("unreadable_window", app) else Feedback.format("unreadable_window.fallback", app, "fallback" to treeHint(read))
            }
            s.nothingOpen -> if (!after) Feedback[surface.family.emptyHint] else null
            read.check.poor -> treeHint(read)
            else -> null
        }
        hint?.let { put("hint", it) }
    }

    private fun treeHint(read: TreeRead): String {
        val sight = if (locator != null) ".visual" else ""
        if (read.missing == null) return Feedback["tree_poor"].let { if (locator == null) it else Feedback.format("tree_poor.visual", "tree_poor" to it) }
        return Feedback.format("tree_poor.no_text$sight", "ocr" to read.missing)
    }

    private fun JsonObjectBuilder.texts(s: ScreenSnapshot, read: TreeRead) {
        if (!read.seen) return
        put("visibleText", VisibleText.json(read.lines))
        TextLinks.json(s, read.lines)?.let { put("screenMap", it) }
    }

    private fun opened(o: OpenedElsewhere): JsonObject = JsonObject(o.toJson() + listOfNotNull(openedHint(o)?.let { "note" to JsonPrimitive(it) }))

    /** [lines]: texts of the picture that no element has. [missing]: why there are none, when they are needed. */
    private class TreeRead(val check: TreeCheck, val lines: List<VisibleTextLine> = emptyList(), val missing: String? = null, val seen: Boolean = false)

    /** Whether the elements tell what is on the screen, and what the picture adds to them. */
    private suspend fun readTree(s: ScreenSnapshot): TreeRead {
        val tree = if (surface.id == PHONE) TreeAdequacy.ofTree(s) else TreeCheck(null)
        val read = if (surface.id != PHONE || !s.hasWindow || s.protected || s.captureError != null || tree.quality == TreeQuality.Adequate || tree.quality == TreeQuality.Protected) TreeRead(tree) else {
            val (found, missing) = visibleText(s, if (tree.poor) OCR_WAIT_POOR_MS else OCR_WAIT_MS)
            val lines = found.orEmpty()
            TreeRead(TreeAdequacy.withText(tree, lines), lines, missing, seen = found != null)
        }
        lastTree = read.check
        return read
    }

    private suspend fun visibleText(s: ScreenSnapshot, waitMs: Long): Pair<List<VisibleTextLine>?, String?> {
        var status: String? = "timeout"
        val lines = withTimeoutOrNull(waitMs) {
            try {
                screen.readVisibleText().also { status = if (it == null) "unavailable" else if (it.isEmpty()) "empty" else null }
            } catch (e: CancellationException) { throw e } catch (e: AppAccessDenied) { throw e } catch (_: Exception) { status = "failed"; null }
        } ?: return null to status
        val legible = VisibleText.legible(lines)
        if (lines.isNotEmpty() && legible.isEmpty()) status = "illegible"
        val missing = VisibleText.missing(s, legible)
        return missing to if (legible.isEmpty()) status ?: "empty" else null
    }

    private fun reason(s: ScreenSnapshot, read: TreeRead): String? {
        val check = if (surface.id == PHONE) read.check else TreeAdequacy.ofTree(s)
        return if (check.poor && !s.protected) check.reason else null
    }

    /** The picture of [s], null when there is none or it may not be kept. */
    private suspend fun picture(s: ScreenSnapshot): ByteArray? = if (s.protected || s.captureError != null) null else attempt { screen.screenshotPng() }

    /** For the model. The screen may have become a protected one since it was read. */
    private suspend fun safePicture(): ByteArray? = attempt { if (screen.isProtected()) null else screen.screenshotPng() }

    /** The picture for the record of the task, null when the screen may not be shown there. */
    suspend fun playbackFrame(): ByteArray? = if (textOnlyDepth > 0) null else withTimeoutOrNull(PLAYBACK_MS) {
        attempt {
            screen.checkAppAccess()
            val s = screen.peek()
            if (!s.hasWindow || s.protected || screen.isProtected()) null else screen.screenshotPng()
        }
    }

    /** The picture of the screen now, and the number the model can look it up by. */
    suspend fun currentFrame(): Pair<ByteArray, Int>? {
        val s = peek() ?: return null
        if (s.protected || s.nothingOpen || s.captureError != null || attempt { screen.isProtected() } != false) return null
        val png = picture(s) ?: return null
        return png to remember(s, png, emptyList())
    }

    /** The screen now, without a call of the model. */
    suspend fun currentView(rechecked: Boolean = false): ToolDispatcher.Glance? {
        val r = attempt { observe(withImage = pictures.seen && !pictures.adaptive, recordFrame = pictures.recorded, adaptive = pictures.adaptive, rechecked = rechecked) } ?: return null
        return ToolDispatcher.Glance(JsonObject(r.content - "ok"), r.image, shots.lastId, r.observations)
    }

    /** [r] with the screen and its picture. */
    suspend fun withFrame(r: ToolExecution): ToolExecution {
        if (!somethingOpen()) return r
        val pictured = textOnlyDepth == 0
        val seen = attempt { observe(withImage = pictured, recordFrame = false, rechecked = pictured) } ?: return r
        prime(lastSnapshot!!)
        val content = buildJsonObject {
            r.content.forEach { (k, v) -> put(k, v) }
            put("screen", JsonObject(seen.content - "ok"))
            put("screenshotId", shots.lastId)
        }
        return r.with(content, images = r.images + seen.images, imageIds = r.imageIds + seen.imageIds, screenElements = seen.content["elements"] as? JsonArray, place = seen.place, observations = r.observations + seen.observations)
    }

    /** [r] with what is different on the screen from what the model was shown. Null when it cannot be read. */
    suspend fun withScreen(r: ToolExecution): ToolExecution? {
        settle(INLINE_SETTLE_MS)
        val s = attempt { snapshot() } ?: return null
        prime(s)
        val now = current
        val read = readTree(s)
        val reason = if (pictures.adaptive) reason(s, read) else null
        val always = pictures.seen && !pictures.adaptive
        val png = if (textOnlyDepth == 0 && (pictures.recorded || always || reason != null)) picture(s) else null
        val given = png?.takeIf { always || reason != null }
        val id = remember(s, png, read.lines)
        val whole = ScreenJson.elements(s, elementsLimit).first
        val update = if (s.protected || now == null) null else InterfaceUpdate.between(shown, now, chain.isNotEmpty() && chain.size <= MAX_CHAIN_DIFFS && visible.let { it == null || it.containsAll(chain) }, elementsLimit)
        val screenJson = buildJsonObject {
            if (update != null) update.forEach { (k, v) -> put(k, v) } else {
                put("snapshotId", s.snapshotId)
                put(APP, s.packageName)
                put("full", false)
                state(s, read)
            }
            put("screenshotId", id)
            if (update != null) {
                texts(s, read)
                if (s.changedDuringRead) put("note", Feedback["changed_during_read"])
                s.opened?.let { put("opened", opened(it)) }
                s.web?.dialog?.let { put("dialog", dialogJson(it)) }
                quality(read)
                state(s, read, after = true)
                if (reason != null) put("imageReason", reason)
            }
        }
        if (update == null) { shown = null; chain.clear() } else {
            if ((update["full"] as? JsonPrimitive)?.booleanOrNull == true) chain.clear()
            chain += s.snapshotId
            shown = now
        }
        val seen = readingOf(s, read.lines, surface.id).takeIf { it.text != lastRead() }
        return r.with(JsonObject(r.content + ("screen" to onSurface(screenJson))), frame = png?.takeIf { pictures.recorded } ?: r.frame, images = r.images + listOfNotNull(given), imageIds = r.imageIds + (if (given == null) emptyList() else listOf(id)), screenElements = whole, place = placeOf(s)).observing(seen)
    }

    /** A page is named by its site. */
    private fun onSurface(o: JsonObject): JsonObject {
        val key = surface.family.placeKey
        return if (key == APP || APP !in o) o else JsonObject((o - APP) + (key to o.getValue(APP)))
    }

    /** The screen before an action. [snapshotId]: the one the model aims with. */
    suspend fun probe(snapshotId: String? = null): EffectProbe {
        val ready = primed?.takeIf { it.first == snapshotId }?.second
        primed = null
        val p = EffectProbe(ready, null)
        withTimeoutOrNull(EffectTuning.PROBE_MS) {
            if (ready == null) p.before = peek()
            p.frame = grid()
        }
        return p.also { pendingProbe = it }
    }

    fun probeDone() { pendingProbe = null }

    /** Ezer changed the page itself between the probe and the action. */
    suspend fun reprobe() {
        val p = pendingProbe ?: return
        stale = true
        withTimeoutOrNull(EffectTuning.PROBE_MS) {
            p.before = peek()
            p.frame = grid()
        }
    }

    private suspend fun grid(): FrameGrid? = attempt { screen.frameGrid() }?.let { FrameGrid(it.cols, it.rows, it.luma) }

    private suspend fun settle(ms: Long) = StepTimer.settle { attempt { screen.waitStable(ms) } }

    /** [r] with what the action did. [startedReads]: [reads] when it began. */
    suspend fun withEffect(r: ToolExecution, probe: EffectProbe, verb: Verb, startedReads: Int, target: UiElement?, region: List<Int>?, typed: String?): ToolExecution {
        fun word(key: String) = r.content[key] as? JsonPrimitive
        val port = PortFacts(
            r.changed, word("app_switched")?.contentOrNull, word("verification")?.contentOrNull == Verification.MATCH.wire, word("settled")?.booleanOrNull == false,
            (r.content["opened"] as? JsonObject)?.takeIf { (it["onUserScreen"] as? JsonPrimitive)?.booleanOrNull == true }?.let { (it["package"] as? JsonPrimitive)?.contentOrNull },
        )
        var after: ScreenSnapshot? = null
        fun judge(frame: FrameGrid?) = ActionEffect.classify(
            verb, probe.before, after, port, FrameDiff.compare(probe.frame, frame, region), target, typed, word("pressedEnter")?.booleanOrNull == true, target?.secret == true || word("secret")?.booleanOrNull == true,
        )
        // When the phone is too slow to be looked at, what the phone itself said has to do.
        var effect = judge(null)
        var limit: String? = null
        withTimeoutOrNull(EffectTuning.BUDGET_MS) {
            after = primed?.second ?: run {
                if (r.changed == null && "settled" !in r.content) settle(EffectTuning.SETTLE_MS)
                peek()
            }
            limit = LimitNotice.find(probe.before, after)
            effect = judge(grid())
            if (effect?.kind == EffectKind.NoEffect) {
                StepTimer.settle { delay(EffectTuning.RECHECK_MS) }
                after = peek()
                limit = limit ?: LimitNotice.find(probe.before, after)
                effect = judge(grid())
            }
        }
        val read = "screen" in r.content
        val e = effect?.let { if (it.kind == EffectKind.NoEffect && surface.id == PHONE && ActionEffect.treeBlind(verb, probe.before?.let(TreeAdequacy::ofTree)?.quality ?: lastTree?.quality, probe.before, target, region)) it.copy(treeBlind = true) else it }
        if (e == null) return r
        val changed = e.kind != EffectKind.NoEffect
        if (changed && !read) stale = true
        val old = stale && !read
        val hint = listOfNotNull(
            limit?.let { Feedback.format("effect.limit_reached", "text" to it) },
            if (e.kind == EffectKind.PlaceChanged && "opened" in r.content) null else EffectFeedback.hint(e, verb, port.switchedTo != null),
            Feedback["effect.stale"].takeIf { old && e.kind != EffectKind.SmallChange },
            word("hint")?.contentOrNull,
        ).joinToString(" ")
        val content = buildJsonObject {
            r.content.forEach { (k, v) -> if (k != "hint") put(k, v) }
            put("effect", e.toJson())
            if (r.content["changed"] != null) put("changed", changed)
            if (e.kind == EffectKind.NoEffect && verb == Verb.Scroll) put("atEnd", true)
            if (old) put("interfaceStale", true)
            if (limit != null) put("limitReached", limit)
            if (hint.isNotEmpty()) put("hint", hint)
        }
        return r.with(content, changed = changed)
    }

    /** Whether the elements of [s] leave out much of what is on the screen. */
    fun treeBlind(s: ScreenSnapshot): Boolean = surface.id == PHONE && (TreeAdequacy.ofTree(s).takeIf { it.quality != null } ?: lastTree)?.poor == true

    /** One more look before the task is called done. [readPage]: more of the page than is in sight. */
    suspend fun freshLook(withImage: Boolean, readPage: suspend () -> Observation? = { null }): Look {
        val s = attempt { screen.snapshot() } ?: return Look(emptyList())
        val png = if (withImage) picture(s) else null
        return Look(listOfNotNull(readingOf(s, readTree(s).lines, surface.id).takeIf { it.text.isNotBlank() }, if (s.protected) null else attempt { readPage() }), png, s.protected)
    }

    /** Null when [act] failed for any reason but a blocked app or the end of the task. */
    fun now(): Long = nowMs()

    /** Gives a picture taken by a tool its number. */
    fun keep(s: ScreenSnapshot?, png: ByteArray): Int {
        val id = shots.next()
        shots.remember(Recall(id, shots.step, s?.packageName, png, s?.let(::screenText).orEmpty()))
        return id
    }

    /** What the screen looks like now, in short, and its size. Null when it may not be looked at. */
    suspend fun lookOf(): Pair<Long, ScreenSnapshot>? {
        val ops = sight?.ops ?: return null
        val look = safePicture()?.let(ops::aHash) ?: return null
        return peek()?.takeIf { !it.protected && it.hasWindow }?.let { look to it }
    }

    private suspend fun <T> attempt(act: suspend () -> T): T? = try { act() } catch (e: CancellationException) { throw e } catch (e: AppAccessDenied) { throw e } catch (_: Exception) { null }

    private companion object {
        const val PHONE = "phone"
        const val APP = "currentApp"
        const val MAX_CHAIN_DIFFS = 5
        const val INLINE_SETTLE_MS = 1_500L
        const val OCR_WAIT_MS = 2_000L
        const val OCR_WAIT_POOR_MS = 5_000L
        const val RECENT_SNAPSHOTS = 8
        const val ISSUED_MEMORY = 256
        const val BLANK_RETRY_MS = 300L
        const val PLAYBACK_MS = 1_000L
    }
}
