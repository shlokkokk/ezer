package com.shlok.ezer.core.engine.screen.session

import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.screen.observation.InputHints
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.Trust
import com.shlok.ezer.core.screen.uistate.PageDialog
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import com.shlok.ezer.core.engine.tool.MAX_READ_CHARS
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The text boxes of a screen by name, and the one the cursor is in. */
class InputFields(val names: List<String>, val focused: String?)

fun inputFields(s: ScreenSnapshot): InputFields {
    val fields = s.elements.filter { it.editable && !it.secret && !it.hint }
    return InputFields(fields.map { oneLine(it.name) }.filter { it.isNotBlank() }, fields.firstOrNull { it.focused && it.name.isNotBlank() }?.let { oneLine(it.name) })
}

/** What stands on the screen, one element per line. Empty when nothing does. */
fun screenText(s: ScreenSnapshot): String = page(s, emptyList())

/** From 0..999 to a pixel. */
fun toPx(n: Int, size: Int): Int = (n * (size - 1) / 999.0).roundToInt().coerceAtLeast(0)

fun dialogJson(d: PageDialog): JsonObject = buildJsonObject {
    put("kind", d.kind)
    put("message", d.message.take(PageDialog.MAX_MESSAGE))
    d.defaultText?.let { put("defaultText", it.take(PageDialog.MAX_MESSAGE)) }
    put("hint", Feedback["page_dialog"])
}

/** The place [s] shows. */
internal fun placeOf(s: ScreenSnapshot): Place? = s.web?.let { Place.page(it.url) } ?: s.packageName?.let(Place::app)

/** [s] and the [ocr] lines as something that was read. */
internal fun readingOf(s: ScreenSnapshot, ocr: List<VisibleTextLine>, source: String): Observation {
    val text = page(s, ocr)
    val fields = inputFields(s)
    return Observation(ObsKind.Read, text, source, place = placeOf(s), title = s.web?.title, trust = if (s.web != null) Trust.Untrusted else Trust.Trusted, inputs = InputHints(fields.names, fields.focused))
}

private fun oneLine(text: String) = text.replace('\n', ' ')

private fun page(s: ScreenSnapshot, ocr: List<VisibleTextLine>): String {
    val shown = s.elements.filter { it.meaningful && it.name.isNotBlank() && !it.secret }.map { oneLine(it.name) }
    val seen = if (ocr.isEmpty()) emptyList() else listOf("Visible screen text (OCR):") + ocr.map { it.text }
    val web = s.web
    val title = web?.title?.takeIf { it.isNotBlank() }?.let { "Page title: ${oneLine(it)}" }
    val dialog = web?.dialog?.let { "Page dialog (${it.kind}): ${oneLine(it.message)}" }
    val body = listOfNotNull(title, dialog) + shown
    if (body.isEmpty()) return seen.joinToString("\n").take(MAX_READ_CHARS)
    val head = if (web != null) "Current page: ${web.url}" else "Current app: ${s.packageName ?: "unknown"}"
    val links = s.elements.filterNot { it.secret }.mapNotNull { it.href?.takeIf(String::isNotBlank) }.distinct().map { "Link target: $it" }
    return (listOf(head) + body + seen + links).joinToString("\n").take(MAX_READ_CHARS)
}
