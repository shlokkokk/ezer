package com.shlok.ezer.core.engine.web

/**
 * What to read of a page. [offset] counts in the text as this [unfold] shows it. [url]: another page, read in the background.
 * [lazy]: scroll first, so that content comes that is only loaded then.
 */
data class PageRead(val maxChars: Int, val offset: Int = 0, val unfold: Boolean = false, val url: String? = null, val lazy: Boolean = true)

data class PageSegment(val text: String, val nextOffset: Int?) {
    val truncated: Boolean get() = nextOffset != null
}

/** The part of [text] this read asks for. An emoji at the end goes to the next part as a whole. */
fun PageRead.segment(text: String): PageSegment {
    val start = offset.coerceIn(0, text.length)
    var end = minOf(start.toLong() + maxChars, text.length.toLong()).toInt()
    val inPair = end in (start + 2)..<text.length && text[end].isLowSurrogate() && text[end - 1].isHighSurrogate()
    if (inPair) end--
    return PageSegment(text.substring(start, end), end.takeIf { it < text.length })
}

enum class ReadVerdict(val wire: String) {
    OK("ok"),

    /** Hardly any text. */
    THIN("thin"),
    NEEDS_SIGN_IN("needs_sign_in"),

    /** The site did not give its page. */
    REFUSED("refused"),

    /** What it says is in its pictures. */
    IMAGE_TEXT("image_text"),
}

/** How far the text of a page can be trusted to be what the user would see there. */
data class ReadQuality(
    val chars: Int, val textDensity: Double, val verdict: ReadVerdict, val cause: String?, val published: String?, val updated: String?, val dialogs: Int, val folded: Int,
)

data class PageText(
    val url: String, val title: String, val text: String, val links: List<Pair<String, String>>, val images: List<Pair<String, String>>, val truncated: Boolean,
    val nextOffset: Int? = null, val quality: ReadQuality? = null,
    /** The page did not open. */
    val netError: String? = null,
)
