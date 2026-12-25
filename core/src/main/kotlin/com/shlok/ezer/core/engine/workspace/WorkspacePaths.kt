package com.shlok.ezer.core.engine.workspace

import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Where the folders of the sandbox are, and which of its paths Ezer accepts. */
object WorkspacePaths {
    const val WORKSPACE = "/workspace"
    const val SKILLS = "/opt/ezer/skills"
    const val MCP_CACHE = "/opt/ezer/mcp-cache"
    const val HOME = "/root"

    private const val LINE_SEPARATOR = 0x2028
    private const val PARAGRAPH_SEPARATOR = 0x2029

    /** Can [n] be the name of one file, and does it look like what it is? */
    fun plainName(n: String): Boolean =
        n.isNotEmpty() && n != "." && n != ".." && '/' !in n && '\\' !in n && n.codePoints().noneMatch(::hiddenChar)

    /** Characters nobody sees, or that turn the direction of the text around them. */
    fun hiddenChar(cp: Int): Boolean = when (Character.getType(cp).toByte()) {
        Character.CONTROL, Character.FORMAT -> true
        else -> cp == LINE_SEPARATOR || cp == PARAGRAPH_SEPARATOR
    }

    /** The clean absolute path, or null when it does not end in a folder Ezer may read. Text only, the disk is not asked. */
    fun normalize(path: String, cwd: String = WORKSPACE): String? {
        if (path.isEmpty()) return null
        val full = if (path.startsWith("/")) path else "$cwd/$path"
        if (NUL in full) return null
        val parts = ArrayList<String>()
        for (part in full.split('/')) when (part) {
            "", "." -> Unit
            ".." -> if (parts.removeLastOrNull() == null) return null
            else -> parts += part
        }
        return parts.joinToString("/", prefix = "/").takeIf { it.isAtOrBelow(WORKSPACE) || it.isAtOrBelow(SKILLS) }
    }

    /** For results of [normalize]: skills are read only. */
    fun isWritable(normalized: String): Boolean = normalized.isAtOrBelow(WORKSPACE)

    /**
     * The real file on the phone behind [sandboxRel], or null when a link or `..` leads out of [root].
     * True for this moment only: opening still goes through [FileGate].
     */
    fun resolveHost(root: File, sandboxRel: String): File? {
        val parts = sandboxRel.split('/').filter { it.isNotEmpty() && it != "." }
        if (NUL in sandboxRel || ".." in parts) return null
        val top = root.canonicalFile
        var at = top
        for (part in parts) {
            val next = File(at, part)
            at = if (Files.isSymbolicLink(next.toPath())) targetOf(next) ?: return null else next
            if (!at.isAtOrBelow(top)) return null
        }
        return at.canonicalFile.takeIf { it.isAtOrBelow(top) }
    }

    /** Null for a dead link and for links in a circle. */
    private fun targetOf(link: File): File? = try {
        link.toPath().toRealPath().toFile()
    } catch (_: IOException) {
        null
    }
}

private fun File.isAtOrBelow(folder: File) = invariantSeparatorsPath.isAtOrBelow(folder.invariantSeparatorsPath)

internal const val NUL = '\u0000'

/** `/a` is not at or below `/ab`, and nothing counts as below `/`. */
internal fun String.isAtOrBelow(folder: String): Boolean = this == folder || startsWith("$folder/")
