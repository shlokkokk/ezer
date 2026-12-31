package com.shlok.ezer.core.engine.screen.sight

import com.shlok.ezer.core.engine.screen.TreeAdequacy
import com.shlok.ezer.core.engine.screen.TreeQuality
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.screen.uistate.ScreenFamily
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.vision.hamming
import kotlinx.coroutines.CancellationException

/** Up to this many of the 64 parts of a picture may look different before it counts as another screen. */
const val LOCATE_SCREEN_CHANGE: Int = 8

/** The screen could not be looked at. [reason] is a word for the program, the message is for the model. */
class ScreenUnavailable(val reason: String, message: String) : Exception(message)

sealed interface LocateResult {
    /** [unverified]: nothing but the eye of the model speaks for it. */
    class Found(val ref: String, val snapshotId: String, val x: Int, val y: Int, val box: IntArray?, val seen: String?, val source: String, val note: String? = null, val unverified: Boolean = false) : LocateResult

    data class NotFound(val reason: String, val message: String) : LocateResult
}

/** Finds things on a screen: by their text where the app tells it, else by letting a model look at the picture. */
class Locator(private val screen: ScreenPort, private val vision: VisionService, private val registry: LocateRegistry, family: ScreenFamily) {
    private val words = LocateWords(family)

    /** A picture that may be shown to a model, and what stood on the screen then. */
    private class Shot(val png: ByteArray, val look: Long, val elements: List<UiElement>, val snapshot: ScreenSnapshot)

    /** [text]: the exact label, when it is known. */
    suspend fun locate(target: String, text: String?): LocateResult = try {
        val read = if (text.isNullOrBlank()) null else picture() to labelled(peek()?.elements.orEmpty(), text)
        val png = picture()
        // A label only counts for the picture it was read with.
        read?.let { (before, e) -> e?.takeIf { hamming(vision.ops.aHash(before), vision.ops.aHash(png)) <= LOCATE_SCREEN_CHANGE } }?.let { byText(it, png) } ?: bySight(target, text, look(png))
    } catch (e: ScreenUnavailable) {
        LocateResult.NotFound(e.reason, e.message.orEmpty())
    }

    /** What a model says about the screen, seen with [task] in mind. */
    suspend fun describe(task: String): String = vision.ask(DESCRIBE, "What I want to do now: $task", listOf(look(picture()).png))

    /** Why the screen may not be shown to a model now, or null. */
    internal suspend fun visionBlocker(): String? = try { read(); null } catch (e: ScreenUnavailable) { e.reason }

    private fun byText(e: UiElement, png: ByteArray): LocateResult {
        val (ref, id) = registry.put(e.midX, e.midY, vision.ops.aHash(png))
        return LocateResult.Found(ref, id, e.midX, e.midY, e.bounds.toIntArray(), null, "elements")
    }

    private suspend fun bySight(target: String, text: String?, shot: Shot): LocateResult {
        var result = once(target, text, shot)
        var tries = 1
        while (result is LocateResult.NotFound && result.reason in WORTH_ANOTHER_TRY && tries++ < VISION_ATTEMPTS) result = once(target, text, shot)
        return result
    }

    private suspend fun once(target: String, text: String?, shot: Shot): LocateResult = try {
        look(target, text, shot)
    } catch (_: ModelError) {
        LocateResult.NotFound("vision_unavailable", "Locating by sight failed this time. ${words.next}")
    }

    private suspend fun look(target: String, text: String?, shot: Shot): LocateResult {
        fun no(reason: String, message: String) = LocateResult.NotFound(reason, "$message ${words.next}")
        val question = if (text == null) target else "$target (label: \"$text\")"
        val answer = vision.askWithGrounding(LOCATE, question, listOf(shot.png))
        val box = MarkedBox.read(answer.text) ?: return no("not_found", "The described element was not found on the screen.")
        val below = at(shot.elements, box.x, box.y)
        if (text != null) {
            if (differ(text, box.seen)) return no("name_mismatch", "The closest match reads \"${box.seen}\", not \"$text\", so it was not used.")
            if (differ(text, below?.name)) return no("name_mismatch", "The spot that looked like it is labelled \"${below?.name}\", not \"$text\", so it was not used.")
        }
        val framed = vision.ops.drawFrame(shot.png, box.corners())
        if (!YES.containsMatchIn(vision.ask(CONFIRM.replace("{target}", target), "Yes or no?", listOf(framed)).trim()))
            return no("not_confirmed", "Something was marked, but a second look did not confirm it is the described element.")
        val labelled = text != null && !below?.name.isNullOrBlank()
        val backed = answer.groundingVerified || labelled || (below != null && below.actionable && box.agrees(below))
        val alone = !backed && nothingToCheckAgainst(shot.snapshot, text)
        if (!backed && !alone && !secondLook(question, box, shot.png)) return LocateResult.NotFound("unverified_grounding", words.unbacked)
        val (ref, id) = registry.put(box.x, box.y, shot.look)
        return LocateResult.Found(ref, id, box.x, box.y, box.corners(), box.seen, "vision", if (alone) words.byEyeOnly else words.checkSeen.takeUnless { labelled && box.seen != null }, alone)
    }

    /** Whether another look marks the same thing. */
    private suspend fun secondLook(question: String, box: MarkedBox, png: ByteArray): Boolean {
        val seen = box.seen ?: return false
        val again = MarkedBox.read(vision.ask(LOCATE, question, listOf(png))) ?: return false
        return again.seen != null && !differ(seen, again.seen) && box.agrees(again)
    }

    /** Whether the app tells too little about its screen to check a place found by sight. */
    private fun nothingToCheckAgainst(s: ScreenSnapshot, text: String?): Boolean = when (TreeAdequacy.ofTree(s).quality) {
        TreeQuality.Unusable -> true
        TreeQuality.Partial -> text == null || s.elements.none { plain(text) in plain(it.name) }
        else -> false
    }

    /** [png] together with what stands on the screen. */
    private suspend fun look(png: ByteArray): Shot {
        val s = read()
        return Shot(png, vision.ops.aHash(png), s.elements.filter { it.shown }, s)
    }

    private suspend fun picture(): ByteArray {
        if (screen.isProtected()) throw protected()
        val png = screen.screenshotPng() ?: throw missing(peek())
        // Protected windows are black in a picture. The system may have said it a moment too late.
        if (vision.ops.isMostlyBlack(png) && screen.isProtected()) throw protected()
        return png
    }

    /** Fails when the screen cannot be read, for then nobody knows what the picture gives away. */
    private suspend fun read(): ScreenSnapshot {
        val s = peek() ?: throw ScreenUnavailable("vision_unavailable", words.unread)
        if (s.protected) throw protected()
        if (s.captureError == NO_DISPLAY) throw missing(s)
        return s
    }

    private fun protected() = ScreenUnavailable("protected_content", words.protected)

    private fun missing(s: ScreenSnapshot?) = when {
        s?.captureError == NO_DISPLAY -> ScreenUnavailable(NO_DISPLAY, Feedback[NO_DISPLAY])
        s != null && !s.hasWindow && s.packageName == null && s.elements.isEmpty() -> ScreenUnavailable("no_app_open", words.nothingOpen)
        else -> ScreenUnavailable("screenshot_unavailable", words.noPicture)
    }

    private suspend fun peek(): ScreenSnapshot? = try { screen.peek() } catch (e: CancellationException) { throw e } catch (e: AppAccessDenied) { throw e } catch (_: Exception) { null }

    /** The one element with this label. Of several that lie in each other, the outermost. */
    private fun labelled(all: List<UiElement>, text: String): UiElement? {
        val wanted = plain(text)
        val named = all.filter { it.shown && (plain(it.name) == wanted || plain(it.resourceId.orEmpty()) == wanted) }
        // The whole page may have the name of something on it.
        val same = named.filter { it.area < HALF_SCREEN }.ifEmpty { named }
        val outer = same.maxByOrNull { it.area } ?: return null
        return outer.takeIf { same.all { e -> e === outer || (e.bounds[0] >= outer.bounds[0] && e.bounds[1] >= outer.bounds[1] && e.bounds[2] <= outer.bounds[2] && e.bounds[3] <= outer.bounds[3]) } }
    }

    /** The smallest element at a place. What fills half the screen says nothing about one. */
    private fun at(all: List<UiElement>, x: Int, y: Int): UiElement? =
        all.filter { it.area < HALF_SCREEN && x in it.bounds[0]..it.bounds[2] && y in it.bounds[1]..it.bounds[3] }.minByOrNull { it.area }

    private fun differ(a: String, b: String?): Boolean {
        val (x, y) = plain(a) to plain(b.orEmpty())
        return x.isNotEmpty() && y.isNotEmpty() && x !in y && y !in x
    }

    private fun plain(text: String) = text.filterNot(Char::isWhitespace).lowercase()

    private val UiElement.shown get() = bounds.size == 4 && bounds[2] > bounds[0] && bounds[3] > bounds[1]

    private val UiElement.area get() = (bounds[2] - bounds[0]).toLong() * (bounds[3] - bounds[1])

    private val UiElement.actionable get() = clickable || editable || longClickable

    private fun MarkedBox.corners() = intArrayOf(left, top, right, bottom)

    private companion object {
        const val VISION_ATTEMPTS = 2
        const val HALF_SCREEN = 999L * 999 / 2
        const val NO_DISPLAY = "display_capture_unavailable"
        val WORTH_ANOTHER_TRY = setOf("not_found", "not_confirmed", "vision_unavailable")
        val YES = Regex("^yes(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE)
        val PROMPTS by lazy { Prompts.role("locate").split("<!-- confirm -->").map { it.trim() } }
        val LOCATE get() = PROMPTS[0]
        val CONFIRM get() = PROMPTS[1]
        val DESCRIBE by lazy { Prompts.role("describe") }
    }
}

/** What the model is told about looking. */
internal class LocateWords(f: ScreenFamily) {
    private val describe = f.tool("describe")
    private val list = f.tool("list_elements")
    val next = "Try another description or pass the exact on-screen label as text, look with $describe, or call hand_to_user."
    val protected = "This screen is protected and cannot be captured, so nothing on it can be located by sight. Use $list and tap by ref, or call hand_to_user."
    val nothingOpen = "Nothing is open on this screen yet, so there is nothing to look at. Open an app or a page first."
    val noPicture = "The screen could not be captured right now. Wait a moment and try again, or use $list."
    val unread = "The screen could not be read, so its picture was not sent to the vision model. Wait a moment and try again, or use $list."
    val checkSeen = "Check that seen is what you want before tapping; if it is not, do not tap it."
    val unbacked = "Something was marked by sight, but this vision model's boxes are not verified and nothing backed this one up (no on-screen label under it matching the text, " +
        "no control in the element list where it was marked, and a second look did not mark the same element), so it was not used. " +
        "Use $describe to look at the screen, then tap by coordinates with a target; or pass the exact on-screen label as text."
    val byEyeOnly = "Marked by sight alone: this screen's element list cannot back the mark up, so it was not cross-checked. Check that seen is what you want, tap it, " +
        "then read the result's effect: if it is no_effect, the mark missed; do not tap it again, find it again with a different description or tap a visibleText center instead."
}
