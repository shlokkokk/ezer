package com.shlok.ezer.core.agent

object AttachmentLines {
    private const val PREFIX = "Attachment: "

    
    private val LINE = Regex("^Attachment: ?(/workspace/.+?) ?\\((\\d+(?:\\.\\d+)? (?:B|KB|MB))\\)$")

    
    data class Parsed(val files: List<Pair<String, String>>, val words: String)

    fun sizeLabel(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 - 512 -> "${(bytes + 512) / 1024} KB"
        else -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    fun composeBytes(text: String, files: List<Pair<String, Long>>): String =
        compose(text, files.map { (path, bytes) -> path to sizeLabel(bytes) })

    fun line(path: String, size: String): String = "$PREFIX$path ($size)"

    
    fun compose(text: String, files: List<Pair<String, String>>): String =
        (listOf(text).filter { it.isNotEmpty() } + files.map { (p, s) -> line(p, s) }).joinToString("\n")

    fun parse(text: String): Parsed {
        val files = mutableListOf<Pair<String, String>>()
        val rest = mutableListOf<String>()
        for (l in text.lines()) {
            val m = LINE.matchEntire(l.trim())
            if (m != null) files += m.groupValues[1] to m.groupValues[2] else rest += l
        }
        if (files.isEmpty()) return Parsed(emptyList(), text.trim())
        return Parsed(files, rest.joinToString("\n").trim())
    }

    
    fun words(text: String): String = parse(text).let { if (it.files.isEmpty()) text else it.words }
}
