package com.shlok.ezer.core.export

object ExportNames {
    const val MAX_NAME = 120
    const val MAX_NAME_BYTES = 240

    /** A name that every computer can unpack: Windows takes none of these signs, no dot or space at the end, and has names of its own. */
    fun safeFileName(name: String, fallback: String = "attachment"): String {
        val cleaned = clean(name).replace(NOT_IN_NAMES, "_").trimEnd(' ', '.').ifEmpty { fallback }
        return fit(if (WINDOWS_DEVICE.containsMatchIn(cleaned)) "_$cleaned" else cleaned)
    }

    /** Redacted again after cleaning: a key with an invisible sign inside is only a key once that sign is gone. */
    fun redacted(name: String, level: RedactionLevel, fallback: String = "attachment"): String =
        safeFileName(ExportRedactor.apply(clean(ExportRedactor.apply(name, level)), level), fallback)

    private fun clean(name: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < name.length) {
            val cp = name.codePointAt(i)
            i += Character.charCount(cp)
            if (cp == '/'.code || cp == '\\'.code) continue
            if (Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT.toInt()) continue
            sb.appendCodePoint(cp)
        }
        return sb.toString().trim().trimStart('.')
    }

    /** The same for a folder, with spaces in place of the signs. */
    fun folder(name: String, fallback: String): String =
        safeFileName(name.replace(NOT_IN_NAMES, " ").replace(SPACES, " "), fallback).codePoints().limit(FOLDER_MAX)
            .collect(::StringBuilder, StringBuilder::appendCodePoint, StringBuilder::append).toString().trimEnd(' ', '.').ifEmpty { fallback }

    private val NOT_IN_NAMES = Regex("[:*?\"<>|]+")
    private val WINDOWS_DEVICE = Regex("^(?:con|prn|aux|nul|com[0-9\u00B9\u00B2\u00B3]|lpt[0-9\u00B9\u00B2\u00B3]|conin\\$|conout\\$) *(?:\\.|$)", RegexOption.IGNORE_CASE)
    private val SPACES = Regex("\\s+")
    private const val FOLDER_MAX = 60L

    fun fit(name: String): String = fit(name, "")

    private fun fit(name: String, suffix: String): String {
        val suffixBytes = suffix.toByteArray(Charsets.UTF_8).size
        val suffixChars = suffix.codePointCount(0, suffix.length)
        if (suffix.isEmpty() && name.codePointCount(0, name.length) <= MAX_NAME &&
            name.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES) return name
        val dot = name.lastIndexOf('.')
        val extension = if (dot > 0 && name.length - dot <= 16) name.substring(dot) else ""
        val ext = extension.takeIf {
            it.toByteArray(Charsets.UTF_8).size <= 32 &&
            it.codePointCount(0, it.length) + suffixChars < MAX_NAME &&
            it.toByteArray(Charsets.UTF_8).size + suffixBytes < MAX_NAME_BYTES }.orEmpty()
        val base = if (ext.isEmpty()) name else name.substring(0, dot)
        val roomChars = (MAX_NAME - suffixChars - ext.codePointCount(0, ext.length)).coerceAtLeast(0)
        val roomBytes = (MAX_NAME_BYTES - suffixBytes - ext.toByteArray(Charsets.UTF_8).size).coerceAtLeast(0)
        val prefix = basePrefix(base, roomChars, roomBytes)
        return prefix.trimEnd(' ', '.') + suffix + ext
    }

    /** Two names that differ only in case would be one file on some computers, so [used] also holds each name in lower case. */
    fun unique(name: String, used: MutableSet<String>): String {
        fun take(candidate: String): Boolean {
            if (candidate in used || candidate.lowercase() in used) return false
            used += listOf(candidate, candidate.lowercase())
            return true
        }
        val fitted = fit(name)
        if (take(fitted)) return fitted
        var n = 2
        while (true) {
            val candidate = fit(fitted, " ($n)")
            if (take(candidate)) return candidate
            n += 1
        }
    }

    private fun basePrefix(text: String, maxChars: Int, maxBytes: Int): String {
        val out = StringBuilder()
        var chars = 0
        var bytes = 0
        var i = 0
        while (i < text.length && chars < maxChars) {
            val cp = text.codePointAt(i)
            val size = when {
                cp <= 0x7f -> 1
                cp <= 0x7ff -> 2
                cp <= 0xffff -> 3
                else -> 4
            }
            if (bytes + size > maxBytes) break
            out.appendCodePoint(cp)
            chars++
            bytes += size
            i += Character.charCount(cp)
        }
        return out.toString()
    }

    
    fun entryPath(path: String): String {
        require(path.isNotBlank()) { "empty entry path" }
        require(!path.startsWith("/") && !path.startsWith("\\")) { "absolute entry path: $path" }
        require('\\' !in path) { "backslash in entry path: $path" }
        require(':' !in path.substringBefore('/')) { "drive or scheme in entry path: $path" }
        for (part in path.split('/')) {
            require(part.isNotEmpty() && part != "." && part != "..") { "bad entry path: $path" }
        }
        return path
    }
}
