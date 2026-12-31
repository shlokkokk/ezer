package com.shlok.ezer.core.engine.agent.talk

import java.util.Locale

/** One line for each attached file, below the user's words. Saved chats hold this text, so its form must not change. */
object AttachmentLines {
    private val LINE = Regex("Attachment: ?(/workspace/.+?) ?\\((\\d+(?:\\.\\d+)? (?:B|KB|MB))\\)")
    private const val KB = 1024L
    private const val MB = KB * KB

    data class Parsed(val files: List<Pair<String, String>>, val words: String)

    /** What would round to 1024 KB is said in MB. */
    fun sizeLabel(bytes: Long): String = when {
        bytes < KB -> "$bytes B"
        bytes < MB - KB / 2 -> "${(bytes + KB / 2) / KB} KB"
        else -> "%.1f MB".format(Locale.ROOT, bytes.toDouble() / MB)
    }

    fun line(path: String, size: String): String = "Attachment: $path ($size)"

    fun compose(text: String, files: List<Pair<String, String>>): String {
        val list = files.joinToString("\n") { (path, size) -> line(path, size) }
        return if (text.isEmpty() || list.isEmpty()) text + list else "$text\n$list"
    }

    fun composeBytes(text: String, files: List<Pair<String, Long>>): String = compose(text, files.map { (path, bytes) -> path to sizeLabel(bytes) })

    fun parse(text: String): Parsed {
        val rows = text.lines().map { it to LINE.matchEntire(it.trim())?.destructured?.let { (path, size) -> path to size } }
        val said = rows.filter { it.second == null }.joinToString("\n") { it.first }
        val files = rows.mapNotNull { it.second }
        return Parsed(files, (if (files.isEmpty()) text else said).trim())
    }

    fun words(text: String): String = parse(text).let { if (it.files.isEmpty()) text else it.words }
}
