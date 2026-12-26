package com.shlok.ezer.core.engine.agent

/**
 * Parses and formats `Attachment: /workspace/... (<size> B|KB|MB)` lines.
 */
object AttachmentLines {
    private val LINE_RE = Regex("^Attachment:\\s+(/workspace/\\S+)\\s+\\((\\d+(?:\\.\\d+)?)\\s+(B|KB|MB)\\)$")

    data class Entry(val path: String, val sizeLabel: String)

    fun format(path: String, bytes: Long): String {
        val safeBytes = bytes.coerceAtLeast(0L)
        val label = when {
            safeBytes >= 1024L * 1024L -> {
                val mb = safeBytes / (1024.0 * 1024.0)
                if (mb % 1.0 == 0.0) "${mb.toLong()} MB" else String.format(java.util.Locale.US, "%.1f MB", mb)
            }
            safeBytes >= 1024L -> {
                val kb = safeBytes / 1024.0
                if (kb % 1.0 == 0.0) "${kb.toLong()} KB" else String.format(java.util.Locale.US, "%.1f KB", kb)
            }
            else -> "$safeBytes B"
        }
        return "Attachment: $path ($label)"
    }

    fun parseLine(line: String): Entry? {
        val match = LINE_RE.matchEntire(line.trim()) ?: return null
        val path = match.groupValues[1]
        val size = "${match.groupValues[2]} ${match.groupValues[3]}"
        return Entry(path, size)
    }

    fun isAttachmentLine(line: String): Boolean = LINE_RE.matches(line.trim())

    fun parseAll(text: String): List<Entry> =
        text.lineSequence().mapNotNull(::parseLine).toList()

    /** Returns text with all Attachment lines removed. */
    fun words(text: String): String =
        text.lineSequence()
            .filterNot(::isAttachmentLine)
            .joinToString("\n")
            .trim()
}
