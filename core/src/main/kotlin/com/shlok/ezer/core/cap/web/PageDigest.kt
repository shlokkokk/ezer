package com.shlok.ezer.core.cap.web

import com.shlok.ezer.core.model.takeWhole
import com.shlok.ezer.core.model.wholeEnd
import com.shlok.ezer.core.screen.uistate.ScreenCheck
import com.shlok.ezer.core.screen.uistate.ScreenDiagnosis
import com.shlok.ezer.core.screen.uistate.ScreenFacts
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.time.LocalDate
import java.time.LocalTime

data class PageRead(
    val maxChars: Int,
    val offset: Int,
    val unfold: Boolean = false,
    val url: String? = null,
    
    val lazy: Boolean = true,
)

data class PageSegment(val text: String, val nextOffset: Int?) {
    
    val truncated: Boolean get() = nextOffset != null
}

fun PageRead.segment(text: String): PageSegment {
    val start = offset.coerceIn(0, text.length)
    val end = text.wholeEnd(start, maxChars)
    return PageSegment(text.substring(start, end), end.takeIf { it < text.length })
}

enum class ReadVerdict(val wire: String) {
    OK("ok"), THIN("thin"), NEEDS_SIGN_IN("needs_sign_in"), REFUSED("refused"), IMAGE_TEXT("image_text"),
}

data class ReadQuality(
    val chars: Int,
    val textDensity: Double,
    val verdict: ReadVerdict,
    val cause: String?,
    val published: String? = null,
    val updated: String? = null,
    val dialogs: Int = 0,
    val folded: Int = 0,
)

object PageDigest {
    
    const val THIN_CHARS = 200
    
    const val CANDIDATE_MIN_LINKS = 5
    const val CANDIDATE_LINK_SHARE = 0.5
    
    const val LINK_LIST_SHARE = 0.7
    
    const val REPEATED_LINK_SHARE = 0.5
    const val MIN_REPEAT = 5
    
    const val LANDMARK_LINK_SHARE = 0.3
    
    const val DOMINANT_SHARE = 0.4
    
    const val MIN_LEFT_SHARE = 0.1
    
    const val PICTURE_SHARE = 0.5
    const val PICTURE_MAX_CHARS = THIN_CHARS * 4
    
    const val MIN_PICTURE_PX = 48
    
    const val SIGN_IN_BOX_SHARE = 0.5
    private const val COVER_GRID = 64
    private const val PREVIEW_ITEMS = 6
    private const val PREVIEW_CHARS = 120
    private val LANDMARKS = setOf("navigation", "footer", "complementary")

    
    private val SIGN_IN_WORDS = listOf("signin", "sign in", "login", "log in", "logon", "account", "password")

    
    val scriptOptions: String get() = """{"minLinks":$CANDIDATE_MIN_LINKS,"linkShare":$CANDIDATE_LINK_SHARE}"""

    
    data class Link(val text: String, val url: String, val group: Int)

    
    sealed interface Part {
        data class Line(val text: String) : Part
        
        data class Group(
            val kind: String, val label: String, val lines: List<String>,
            val chars: Int, val linkChars: Int, val repeat: Int, val links: Int,
        ) : Part {
            val landmark: Boolean get() = kind in LANDMARKS
            val linkShare: Double get() = if (chars > 0) linkChars.toDouble() / chars else 0.0
        }
    }

    
    data class Box(val x: Int, val y: Int, val w: Int, val h: Int)

    
    data class Signals(
        val passwordFields: Int = 0,
        
        val signInBoxShare: Double = 0.0,
        
        val signInText: List<String> = emptyList(),
        
        val prominent: List<String> = emptyList(),
        
        val regionW: Int = 0,
        val regionH: Int = 0,
        val pictures: List<Box> = emptyList(),
        val frames: List<String> = emptyList(),
        val textChars: Int = 0,
        val linkChars: Int = 0,
        
        val dates: List<Pair<String, String>> = emptyList(),
    )

    data class Digest(
        val url: String,
        val title: String,
        val dialogs: List<List<String>>,
        val parts: List<Part>,
        val links: List<Link>,
        val images: List<Pair<String, String>>,
        val signals: Signals,
    )

    
    data class Rendered(val text: String, val links: List<Pair<String, String>>, val folded: Int)

    fun parse(o: JsonObject): Digest {
        fun str(e: JsonElement?) = (e as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        fun num(e: JsonElement?) = (e as? JsonPrimitive)?.doubleOrNull ?: 0.0
        fun int(e: JsonElement?) = (e as? JsonPrimitive)?.doubleOrNull?.toInt() ?: 0
        fun strings(e: JsonElement?) = (e as? JsonArray).orEmpty().map(::str).filter { it.isNotEmpty() }
        val parts = (o["parts"] as? JsonArray).orEmpty().mapNotNull { p ->
            when (p) {
                is JsonPrimitive -> str(p).takeIf { it.isNotEmpty() }?.let(Part::Line)
                is JsonObject -> Part.Group(str(p["g"]), str(p["label"]), strings(p["lines"]), int(p["chars"]), int(p["linkChars"]), int(p["repeat"]), int(p["links"]))
                else -> null
            }
        }
        val links = (o["links"] as? JsonArray).orEmpty().mapNotNull { e ->
            val m = e as? JsonObject ?: return@mapNotNull null
            val url = str(m["url"]).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Link(str(m["text"]), url, (m["p"] as? JsonPrimitive)?.intOrNull ?: -1)
        }
        val images = (o["images"] as? JsonArray).orEmpty().mapNotNull { e ->
            val m = e as? JsonObject ?: return@mapNotNull null
            val url = str(m["url"]).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            str(m["alt"]) to url
        }
        val s = o["signals"] as? JsonObject
        val dates = (s?.get("dates") as? JsonArray).orEmpty().mapNotNull { e ->
            val m = e as? JsonObject ?: return@mapNotNull null
            val v = str(m["v"]).trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            str(m["k"]) to v
        }
        val region = (s?.get("region") as? JsonArray).orEmpty().map(::int)
        val pictures = (s?.get("pictures") as? JsonArray).orEmpty().mapNotNull { e ->
            val a = (e as? JsonArray)?.map(::int)?.takeIf { it.size == 4 } ?: return@mapNotNull null
            Box(a[0], a[1], a[2], a[3])
        }
        return Digest(
            url = str(o["url"]), title = str(o["title"]),
            dialogs = (o["dialogs"] as? JsonArray).orEmpty().map(::strings).filter { it.isNotEmpty() },
            parts = parts, links = links, images = images,
            signals = Signals(
                passwordFields = int(s?.get("password")),
                signInBoxShare = num(s?.get("signInShare")),
                signInText = strings(s?.get("signInText")),
                prominent = strings(s?.get("prominent")),
                regionW = region.getOrElse(0) { 0 }, regionH = region.getOrElse(1) { 0 },
                pictures = pictures,
                frames = strings(s?.get("frames")),
                textChars = int(s?.get("textChars")),
                linkChars = int(s?.get("linkChars")),
                dates = dates,
            ),
        )
    }

    
    fun foldSet(parts: List<Part>): Set<Int> {
        val groups = parts.filterIsInstance<Part.Group>()
        if (groups.isEmpty()) return emptySet()
        fun Part.size() = when (this) { is Part.Line -> text.length + 1; is Part.Group -> lines.sumOf { it.length + 1 } }
        val total = parts.sumOf { it.size() }
        val free = parts.filterIsInstance<Part.Line>().sumOf { it.size() }
        val outsideLandmarks = free + groups.filter { !it.landmark }.sumOf { it.size() }
        val largest = groups.indices.maxBy { groups[it].size() }
        val fold = groups.indices.filter { i ->
            val g = groups[i]
            val wanted = if (g.landmark) g.linkShare >= LANDMARK_LINK_SHARE
            else (g.linkShare >= LINK_LIST_SHARE || (g.repeat >= MIN_REPEAT && g.linkShare >= REPEATED_LINK_SHARE)) &&
                g.size() < outsideLandmarks * DOMINANT_SHARE
            wanted && !(i == largest && !g.landmark && g.size() > free)
        }.toMutableSet()
        while (fold.isNotEmpty() && total - fold.sumOf { groups[it].size() } < total * MIN_LEFT_SHARE) {
            fold.remove(fold.maxBy { groups[it].size() })
        }
        return fold
    }

    
    fun render(d: Digest, unfold: Boolean): Rendered {
        val folded = if (unfold) emptySet() else foldSet(d.parts)
        val lines = ArrayList<String>()
        for (dl in d.dialogs) {
            lines += "<<dialog>>"
            lines += dl
            lines += "<<end of dialog>>"
        }
        var groupIndex = -1
        for (p in d.parts) when (p) {
            is Part.Line -> lines += p.text
            is Part.Group -> {
                groupIndex++
                if (groupIndex in folded) lines += collapsed(p) else lines += p.lines
            }
        }
        val links = d.links.filter { it.group < 0 || it.group !in folded }.distinctBy { it.url }.map { it.text to it.url }
        return Rendered(lines.joinToString("\n"), links, folded.size)
    }

    private fun collapsed(g: Part.Group): String {
        val name = g.kind + (g.label.takeIf { it.isNotBlank() }?.let { " \"${it.takeWhole(60)}\"" } ?: "")
        val sample = g.lines.take(PREVIEW_ITEMS).joinToString(" | ").let { if (it.length > PREVIEW_CHARS) it.takeWhole(PREVIEW_CHARS) + "…" else it }
        val count = if (g.links > 0) "${g.links} links" else "${g.lines.size} lines"
        return "<<collapsed $name · $count · $sample>>"
    }

    
    fun verdict(chars: Int, s: Signals, check: ScreenCheck?, httpStatus: Int?): Pair<ReadVerdict, String?> {
        val reason = check?.takeoverReason
        if (reason == "captcha" || reason == "access_blocked") return ReadVerdict.REFUSED to (check.cause ?: reason)
        if (reason == ScreenDiagnosis.UNSUPPORTED_BROWSER) return ReadVerdict.REFUSED to "the site refuses this browser"
        if (httpStatus != null && httpStatus >= 400 && chars < PICTURE_MAX_CHARS) return ReadVerdict.REFUSED to "HTTP $httpStatus"
        if (s.passwordFields > 0) {
            val cue = signInCue(s.signInText)
            if (cue != null && (s.signInBoxShare >= SIGN_IN_BOX_SHARE || chars < PICTURE_MAX_CHARS)) return ReadVerdict.NEEDS_SIGN_IN to "password field and \"$cue\""
        } else if (reason == "login" && chars < PICTURE_MAX_CHARS) {
            return ReadVerdict.NEEDS_SIGN_IN to (check.cause ?: "login")
        }
        val cover = pictureShare(s)
        if (cover >= PICTURE_SHARE && chars < PICTURE_MAX_CHARS) return ReadVerdict.IMAGE_TEXT to "pictures cover ${(cover * 100).toInt()}% of the page top"
        if (chars < THIN_CHARS) return ReadVerdict.THIN to "$chars characters of text"
        return ReadVerdict.OK to null
    }

    private fun signInCue(texts: List<String>): String? {
        val text = texts.joinToString("\n").lowercase().filterNot(Char::isWhitespace)
        return SIGN_IN_WORDS.firstOrNull { it in text }
    }

    
    fun pictureShare(s: Signals): Double {
        val w = s.regionW
        val h = s.regionH
        if (w <= 0 || h <= 0) return 0.0
        val boxes = s.pictures.filter { it.w >= MIN_PICTURE_PX && it.h >= MIN_PICTURE_PX }
        if (boxes.isEmpty()) return 0.0
        val cols = COVER_GRID
        val rows = maxOf(1, (COVER_GRID.toLong() * h / w).toInt())
        var covered = 0
        for (r in 0 until rows) for (c in 0 until cols) {
            val x = (c + 0.5) * w / cols
            val y = (r + 0.5) * h / rows
            if (boxes.any { x >= it.x && x < it.x + it.w && y >= it.y && y < it.y + it.h }) covered++
        }
        return covered.toDouble() / (rows * cols)
    }

    
    fun barrierFacts(d: Digest, httpStatus: Int?, host: String?): WebFacts = WebFacts(
        base = ScreenFacts(
            currentApp = host, hasWindow = true, readableElements = 1, changing = false, blackFrames = emptyList(),
            texts = d.signals.prominent + d.dialogs.flatten(), passwordField = false,
        ),
        httpStatus = httpStatus, frameUrls = d.signals.frames, host = host,
    )

    
    fun density(s: Signals): Double {
        if (s.textChars <= 0) return 0.0
        val share = 1.0 - s.linkChars.coerceAtMost(s.textChars).toDouble() / s.textChars
        return Math.round(share * 100) / 100.0
    }

    
    fun dates(s: Signals): Pair<String?, String?> {
        fun rank(src: String) = when {
            src.startsWith("ld:") -> 0
            src.startsWith("meta:") -> 1
            src.startsWith("itemprop:") -> 2
            else -> 3
        }
        fun pick(kind: (String) -> Boolean) = s.dates.withIndex()
            .filter { kind(it.value.first.lowercase()) }
            .sortedWith(compareBy({ rank(it.value.first) }, { it.index }))
            .firstNotNullOfOrNull { DeclaredTime.read(it.value.second) }
        val published = pick { k -> PUBLISHED_HINTS.any { it in k } || k == "time" || k == "time:pubdate" || k in PLAIN_DATE_KEYS }
        val updated = pick { k -> UPDATED_HINTS.any { it in k } }
        return published to updated
    }

    private val PUBLISHED_HINTS = listOf("published", "datecreated", "issued", "created", "pubdate", "publishdate", "publish_date")
    private val UPDATED_HINTS = listOf("modified", "updated", "lastmod", "revised")
    private val PLAIN_DATE_KEYS = setOf("meta:date", "meta:dc.date")

    
    fun quality(d: Digest, r: Rendered, check: ScreenCheck?, httpStatus: Int?): ReadQuality {
        val (v, cause) = verdict(r.text.length, d.signals, check, httpStatus)
        val (pub, upd) = dates(d.signals)
        return ReadQuality(r.text.length, density(d.signals), v, cause, pub, upd, d.dialogs.size, r.folded)
    }
}

object DeclaredTime {
    private class Scan(val s: String) {
        var i = 0
        fun skipNonDigits() { while (i < s.length && !s[i].isDigit()) i++ }
        fun digits(): String {
            val start = i
            while (i < s.length && s[i].isDigit()) i++
            return s.substring(start, i)
        }
        fun peek(): Char? = s.getOrNull(i)
    }

    /** "March 4, 2026 10:05" and "4 Mar 2026" become "2026-03-04 10:05" and "2026-03-04". */
    private fun numeric(text: String): String {
        val m = MONTH_FIRST.find(text) ?: DAY_FIRST.find(text) ?: return text
        val month = MONTHS.indexOf(m.groups["month"]!!.value.take(3).lowercase()) + 1
        val day = m.groups["day"]!!.value.padStart(2, '0')
        return "${m.groups["year"]!!.value}-${month.toString().padStart(2, '0')}-$day" + text.substring(m.range.last + 1).removePrefix(",").replace(Regex("^\\s+(?:at\\s+)?"), " ")
    }

    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private const val MONTH = "(?<month>jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\\.?"
    private const val DAY = "(?<day>\\d{1,2})(?:st|nd|rd|th)?"
    private val MONTH_FIRST = Regex("\\b$MONTH\\s+$DAY,?\\s+(?<year>\\d{4})\\b", RegexOption.IGNORE_CASE)
    private val DAY_FIRST = Regex("\\b$DAY\\s+$MONTH,?\\s+(?<year>\\d{4})\\b", RegexOption.IGNORE_CASE)

    fun read(raw: String): String? {
        val text = numeric(raw.trim())
        if (text.isEmpty() || text.length > 60) return null
        val sc = Scan(text)
        sc.skipNonDigits()
        val year = sc.digits().takeIf { it.length == 4 }?.toInt() ?: return null
        val nums = ArrayList<Int>()
        repeat(2) {
            val sep = sc.peek() ?: return null
            if (sep.isDigit() || sep.isWhitespace() && nums.isEmpty()) return null
            sc.i++
            val n = sc.digits().takeIf { it.length in 1..2 } ?: return null
            nums += n.toInt()
        }
        val date = runCatching { LocalDate.of(year, nums[0], nums[1]) }.getOrNull() ?: return null
        val tStart = sc.i
        if (sc.peek() == 'T' || sc.peek() == 't' || sc.peek() == ' ') sc.i++ else return date.toString()
        val hour = sc.digits().takeIf { it.length in 1..2 }?.toInt()
        if (hour == null || sc.peek() != ':') { sc.i = tStart; return date.toString() }
        sc.i++
        val minute = sc.digits().takeIf { it.length == 2 }?.toInt() ?: return date.toString()
        var second = 0
        if (sc.peek() == ':') {
            sc.i++
            second = sc.digits().takeIf { it.length == 2 }?.toInt() ?: return null
        }
        if (sc.peek() == '.' || sc.peek() == ',') { sc.i++; sc.digits() }
        val time = runCatching { LocalTime.of(hour, minute, second) }.getOrNull() ?: return null
        val local = "$date" + "T" + "%02d:%02d:%02d".format(time.hour, time.minute, time.second)
        return local + (zone(sc) ?: "")
    }

    
    private fun zone(sc: Scan): String? {
        while (sc.peek() == ' ') sc.i++
        val c = sc.peek() ?: return null
        if (c == 'Z' || c == 'z') return "Z"
        if (c != '+' && c != '-') return null
        sc.i++
        val a = sc.digits()
        val (hh, mm) = when {
            a.length == 4 -> a.substring(0, 2) to a.substring(2)
            a.length in 1..2 && sc.peek() == ':' -> { sc.i++; a to sc.digits() }
            a.length in 1..2 -> a to "00"
            else -> return null
        }
        val h = hh.toIntOrNull() ?: return null
        val m = mm.toIntOrNull() ?: return null
        if (h > 14 || m > 59) return null
        if (h == 0 && m == 0) return "Z"
        return "%c%02d:%02d".format(c, h, m)
    }
}
