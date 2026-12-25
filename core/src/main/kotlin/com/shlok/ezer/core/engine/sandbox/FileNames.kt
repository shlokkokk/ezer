package com.shlok.ezer.core.engine.sandbox

/** Cuts names of files that are handed out. Whether a name is allowed at all: `WorkspacePaths.plainName`. */
internal object FileNames {
    const val MAX_BYTES = 240
    private const val MAX_ENDING_BYTES = 32

    /** [name] within both limits. The ending stays, so that the file still opens in the right app. */
    fun fit(name: String, maxBytes: Int = MAX_BYTES, maxChars: Int = Int.MAX_VALUE): String {
        if (name.bytes() <= maxBytes && name.length <= maxChars) return name
        val ending = name.lastIndexOf('.').takeIf { it > 0 }?.let(name::substring).orEmpty()
            .takeIf { it.bytes() <= MAX_ENDING_BYTES && it.bytes() < maxBytes && it.length < maxChars }.orEmpty()
        return name.removeSuffix(ending).cut(maxBytes - ending.bytes(), maxChars - ending.length) + ending
    }

    private fun String.bytes() = toByteArray().size

    private fun String.cut(maxBytes: Int, maxChars: Int): String {
        var at = 0
        var bytes = 0
        while (at < length) {
            val cp = codePointAt(at)
            val width = Character.charCount(cp)
            bytes += String(Character.toChars(cp)).bytes()
            if (bytes > maxBytes || at + width > maxChars) break
            at += width
        }
        return substring(0, at)
    }
}
