package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.screen.uistate.ScreenCheck
import com.shlok.ezer.core.screen.uistate.ScreenFacts
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Turns what the page script found into text for the model. Menus, footers and lists of other stories become one line each. */
object PageDigest {
    data class Box(val x: Int, val y: Int, val w: Int, val h: Int)

    /** [group]: it stands in the group with this number, counting only groups. -1 for the free text. */
    data class Link(val text: String, val url: String, val group: Int)

    sealed interface Part {
        data class Line(val text: String) : Part
        data class Group(val kind: String, val label: String, val lines: List<String>, val chars: Int, val linkChars: Int, val repeat: Int, val links: Int) : Part
    }

    data class Signals(
        val passwordFields: Int = 0,
        /** How much of the page the box with the password field takes. */
        val signInBoxShare: Double = 0.0,
        val signInText: List<String> = emptyList(),
        /** Title, headings and dialogs: what a page says about itself. */
        val prominent: List<String> = emptyList(),
        val regionW: Int = 0, val regionH: Int = 0, val pictures: List<Box> = emptyList(), val frames: List<String> = emptyList(),
        val textChars: Int = 0, val linkChars: Int = 0,
        /** Where a date stood, and the date. */
        val dates: List<Pair<String, String>> = emptyList(),
    )

    data class Digest(
        val url: String, val title: String, val dialogs: List<List<String>>, val parts: List<Part>, val links: List<Link>, val images: List<Pair<String, String>>, val signals: Signals,
    )
    data class Rendered(val text: String, val links: List<Pair<String, String>>, val folded: Int)

    private const val GROUP_LINKS = 5
    private const val GROUP_LINK_SHARE = 0.5

    /** What the page script takes for a group worth reporting. */
    const val scriptOptions: String = """{"minLinks":$GROUP_LINKS,"linkShare":$GROUP_LINK_SHARE}"""

    /** Never fails: a page can send anything, and what is missing is empty. */
    fun parse(o: JsonObject): Digest {
        val s = o["signals"] as? JsonObject ?: JsonObject(emptyMap())
        val region = s.list("region").map { it.whole() }
        return Digest(
            o.text("url"), o.text("title"), o.list("dialogs").map { d -> (d as? JsonArray).orEmpty().strings() }.filter { it.isNotEmpty() }, o.list("parts").mapNotNull(::part),
            o.objects("links").map { Link(it.text("text"), it.text("url"), it["p"]?.takeIf { p -> p.number() != null }?.whole() ?: -1) },
            o.objects("images").map { it.text("alt") to it.text("url") },
            Signals(
                s["password"].whole(), s["signInShare"].number() ?: 0.0, s.strings("signInText"), s.strings("prominent"), region.getOrElse(0) { 0 }, region.getOrElse(1) { 0 },
                s.list("pictures").mapNotNull { p -> (p as? JsonArray)?.takeIf { it.size == 4 }?.map { it.whole() }?.let { (x, y, w, h) -> Box(x, y, w, h) } },
                s.strings("frames"), s["textChars"].whole(), s["linkChars"].whole(), s.objects("dates").map { it.text("k") to it.text("v") },
            ),
        )
    }

    private fun part(e: JsonElement): Part? = (e as? JsonObject)?.let {
        Part.Group(it.text("g"), it.text("label"), it.strings("lines"), it["chars"].whole(), it["linkChars"].whole(), it["repeat"].whole(), it["links"].whole())
    } ?: (e as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotEmpty() }?.let { Part.Line(it.content) }

    private fun JsonElement?.string() = (this as? JsonPrimitive)?.contentOrNull
    private fun JsonElement?.number() = (this as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
    private fun JsonElement?.whole() = number()?.toInt() ?: 0
    private fun JsonObject.text(key: String) = this[key].string().orEmpty()
    private fun JsonObject.list(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()
    private fun List<JsonElement>.strings() = mapNotNull { (it as? JsonPrimitive)?.takeIf { s -> s.isString && s.content.isNotEmpty() }?.content }
    private fun JsonObject.strings(key: String) = list(key).strings()
    private fun JsonObject.objects(key: String) = list(key).filterIsInstance<JsonObject>()

    /** The numbers of the parts shown as one line. */
    /** The numbers of the groups that are shown as one line. */
    fun foldSet(parts: List<Part>): Set<Int> {
        val groups = parts.filterIsInstance<Part.Group>()
        val (landmarks, lists) = groups.indices.filter { isSideMatter(groups[it]) }.partition { groups[it].kind in LANDMARKS }
        // What the page is about: everything but its landmarks. A list that is a good part of it is what the user came for.
        val main = parts.filterNot { it is Part.Group && it.kind in LANDMARKS }.sumOf(::size)
        val folded = (landmarks + lists.filter { size(groups[it]) < DOMINANT_SHARE * main }).toMutableSet()
        // The biggest group stays, unless it is a landmark, when it holds more than all the text around it.
        val biggest = groups.indices.maxByOrNull { size(groups[it]) }
        if (biggest != null && biggest !in landmarks && parts.filterIsInstance<Part.Line>().sumOf(::size) < size(groups[biggest])) folded -= biggest
        // Something must be left to read.
        val total = parts.sumOf(::size)
        while (folded.isNotEmpty() && total - folded.sumOf { size(groups[it]) } < MIN_LEFT_SHARE * total) folded -= folded.maxBy { size(groups[it]) }
        return folded
    }

    /** The room a part takes in the text, with the ends of its lines. */
    private fun size(part: Part): Int = when (part) {
        is Part.Line -> part.text.length + 1
        is Part.Group -> part.lines.sumOf { it.length + 1 }
    }

    private fun isSideMatter(g: Part.Group): Boolean {
        val share = if (g.chars > 0) g.linkChars.toDouble() / g.chars else 0.0
        return if (g.kind in LANDMARKS) share >= LANDMARK_LINK_SHARE else share >= LINK_LIST_SHARE || share >= REPEATED_LINK_SHARE && g.repeat >= MIN_REPEAT
    }

    fun render(d: Digest, unfold: Boolean): Rendered {
        val folded = if (unfold) emptySet() else foldSet(d.parts)
        var group = 0
        val lines = d.dialogs.flatMap { listOf("<<dialog>>") + it + "<<end of dialog>>" } + d.parts.flatMap { part ->
            when (part) {
                is Part.Line -> listOf(part.text)
                is Part.Group -> if (group++ in folded) listOf(collapsed(part)) else part.lines
            }
        }
        val links = d.links.filter { it.group !in folded }.distinctBy { it.url }.map { it.text to it.url }
        return Rendered(lines.filter { it.isNotEmpty() }.joinToString("\n"), links, folded.size)
    }

    private fun collapsed(g: Part.Group): String {
        val preview = g.lines.take(PREVIEW_ITEMS).joinToString(" | ")
        val short = preview.takeWhole(PREVIEW_CHARS)
        val more = if (short.length < preview.length) "…" else ""
        val count = if (g.links > 0) "${g.links} links" else "${g.lines.size} lines"
        val label = if (g.label.isEmpty()) "" else " \"${g.label.takeWhole(LABEL_CHARS)}\""
        return "<<collapsed ${g.kind}$label · $count · $short$more>>"
    }

    fun density(s: Signals): Double = if (s.textChars <= 0) 0.0 else ((1 - s.linkChars.toDouble() / s.textChars).coerceIn(0.0, 1.0) * 100).roundToInt() / 100.0

    /** How much of the page pictures cover, 0 to 1. Icons do not count, and what lies on each other counts once. */
    fun pictureShare(s: Signals): Double {
        if (s.regionW <= 0 || s.regionH <= 0) return 0.0
        // Square cells, so that a long page is looked at as closely as a short one.
        val rows = (s.regionH.toLong() * COLUMNS / s.regionW).coerceIn(1, MAX_ROWS).toInt()
        val covered = java.util.BitSet(COLUMNS * rows)
        for (p in s.pictures) {
            if (p.w < MIN_PICTURE || p.h < MIN_PICTURE) continue
            val columns = cells(p.x, p.w, s.regionW, COLUMNS)
            if (!columns.isEmpty()) for (row in cells(p.y, p.h, s.regionH, rows)) covered.set(row * COLUMNS + columns.first, row * COLUMNS + columns.last + 1)
        }
        return covered.cardinality().toDouble() / (COLUMNS * rows)
    }

    /** The cells whose middle is covered. */
    private fun cells(from: Int, size: Int, all: Int, count: Int): IntRange {
        fun cell(at: Double) = ceil(at * count / all - 0.5).coerceIn(0.0, count.toDouble()).toInt()
        return cell(from.toDouble()) until cell(from.toDouble() + size)
    }

    /** Only what the page says about itself: an article about captchas is no captcha. [verdict] looks at the password field by itself. */
    fun barrierFacts(d: Digest, httpStatus: Int?, host: String?): WebFacts {
        val s = d.signals
        return WebFacts(ScreenFacts(host, true, readableElements = 1, false, emptyList(), s.prominent + d.dialogs.flatten(), passwordField = false), httpStatus, s.frames, host)
    }

    fun quality(d: Digest, r: Rendered, check: ScreenCheck?, httpStatus: Int?): ReadQuality {
        val (verdict, cause) = verdict(r.text.length, d.signals, check, httpStatus)
        val (published, updated) = dates(d.signals)
        return ReadQuality(r.text.length, density(d.signals), verdict, cause, published, updated, d.dialogs.size, r.folded)
    }

    fun verdict(chars: Int, s: Signals, check: ScreenCheck?, httpStatus: Int?): Pair<ReadVerdict, String?> {
        val short = chars < SHORT_CHARS
        val reason = check?.takeoverReason
        val signIn = if (s.passwordFields > 0) signInWord(s.signInText) else null
        return when {
            reason == "captcha" || reason == "access_blocked" -> ReadVerdict.REFUSED to (check.cause ?: reason)
            reason == "unsupported_browser" -> ReadVerdict.REFUSED to "the site refuses this browser"
            httpStatus != null && httpStatus >= 400 && short -> ReadVerdict.REFUSED to "HTTP $httpStatus"
            // A password field alone can also be the page to change it.
            signIn != null && (s.signInBoxShare >= SIGN_IN_SHARE || short) -> ReadVerdict.NEEDS_SIGN_IN to "password field and \"$signIn\""
            s.passwordFields == 0 && reason == "login" && short -> ReadVerdict.NEEDS_SIGN_IN to check.cause
            short && pictureShare(s) >= PICTURE_SHARE -> ReadVerdict.IMAGE_TEXT to "pictures cover ${(pictureShare(s) * 100).toInt()}% of the page top"
            chars < THIN_CHARS -> ReadVerdict.THIN to "$chars characters of text"
            else -> ReadVerdict.OK to null
        }
    }

    private fun signInWord(texts: List<String>): String? = texts.map { it.lowercase().filterNot(Char::isWhitespace) }.let { all -> SIGN_IN_WORDS.firstOrNull { w -> all.any { w in it } } }

    /** When the page says it was published and changed. Data for machines is trusted more than what is on the page. */
    fun dates(s: Signals): Pair<String?, String?> {
        fun first(fits: (String) -> Boolean) = s.dates.map { (k, v) -> k.lowercase() to v }.filter { fits(it.first) }.sortedBy { rank(it.first) }.firstNotNullOfOrNull { DeclaredTime.read(it.second) }
        return first { key -> !isUpdate(key) && (key in PLAIN_DATE || PUBLISHED.any { it in key }) } to first(::isUpdate)
    }

    private fun isUpdate(key: String) = UPDATED.any { it in key }
    private fun rank(key: String) = SOURCES.indexOfFirst { key.startsWith(it) }.let { if (it < 0) SOURCES.size else it }

    private const val LANDMARK_LINK_SHARE = 0.3
    private const val LINK_LIST_SHARE = 0.7
    private const val REPEATED_LINK_SHARE = 0.5
    private const val MIN_REPEAT = 5
    private const val MIN_LEFT_SHARE = 0.1
    private const val DOMINANT_SHARE = 0.4
    private const val PREVIEW_ITEMS = 6
    private const val PREVIEW_CHARS = 120
    private const val LABEL_CHARS = 60
    private const val COLUMNS = 64
    private const val MAX_ROWS = 100_000L
    private const val MIN_PICTURE = 48
    private const val PICTURE_SHARE = 0.5
    private const val SIGN_IN_SHARE = 0.5
    private const val SHORT_CHARS = 800
    private const val THIN_CHARS = 200
    private val LANDMARKS = setOf("navigation", "footer", "complementary")
    private val SIGN_IN_WORDS = listOf("signin", "login", "logon", "account", "password")
    private val SOURCES = listOf("ld:", "meta:", "itemprop:", "time")
    private val PLAIN_DATE = setOf("time", "time:pubdate", "meta:date", "meta:dc.date")
    private val PUBLISHED = listOf("published", "datecreated", "issued", "created", "pubdate", "publishdate", "publish_date")
    private val UPDATED = listOf("modified", "updated", "lastmod", "revised")
}
