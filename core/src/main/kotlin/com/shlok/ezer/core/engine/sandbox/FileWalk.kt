package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.engine.tool.ArgError
import java.io.File
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.regex.PatternSyntaxException

/** One entry below the start. [path] is relative to it, with `/` between the names. */
internal class Found(val path: String, val attributes: BasicFileAttributes)

/** [locked]: folders that could not be read. [cut]: there was more than one walk may look at. */
internal class Walked(val found: List<Found>, val locked: Int, val cut: Boolean)

/** Looks through folders. Links are entries like any other and are never followed. */
internal object FileWalk {
    private const val MAX_DEPTH = 64

    fun below(top: File, recursive: Boolean, most: Int = 200_000, goOn: () -> Boolean = { true }): Walked {
        val found = ArrayList<Found>()
        var locked = 0
        val open = ArrayDeque<Triple<Path, String, Int>>()
        open.add(Triple(top.toPath(), "", 0))
        while (open.isNotEmpty()) {
            val (folder, prefix, depth) = open.removeLast()
            try {
                Files.newDirectoryStream(folder).use { entries ->
                    for (entry in entries) {
                        if (found.size >= most || !goOn()) return Walked(found.sortedBy { it.path }, locked, cut = true)
                        // Gone since the folder was opened: then it is no longer there to be listed either.
                        val attributes = runCatching { Files.readAttributes(entry, BasicFileAttributes::class.java, NOFOLLOW_LINKS) }.getOrNull() ?: continue
                        val path = prefix + entry.fileName
                        found += Found(path, attributes)
                        if (recursive && attributes.isDirectory && depth < MAX_DEPTH) open.add(Triple(entry, "$path/", depth + 1))
                    }
                }
            } catch (_: IOException) {
                locked++
            } catch (_: DirectoryIteratorException) {
                locked++
            }
        }
        return Walked(found.sortedBy { it.path }, locked, cut = false)
    }

    /** With a `/` it is about the whole path, otherwise about the name. `**` followed by `/` also stands for no folder at all. */
    fun matcher(glob: String?): (String) -> Boolean {
        if (glob == null) return { true }
        val system = FileSystems.getDefault()
        val patterns = variants(glob.trim().removePrefix("./")).map {
            try {
                system.getPathMatcher("glob:$it")
            } catch (_: PatternSyntaxException) {
                throw ArgError("glob", "not a valid file pattern")
            }
        }
        val whole = '/' in glob
        return { path ->
            val asked = system.getPath(if (whole) path else path.substringAfterLast('/'))
            patterns.any { it.matches(asked) }
        }
    }

    private fun variants(glob: String): Set<String> {
        var all = setOf(glob)
        repeat(3) { all = all + all.flatMap { one -> Regex("(?:^|(?<=/))\\*\\*/").findAll(one).map { one.removeRange(it.range) } } }
        return all.filterTo(LinkedHashSet()) { it.isNotEmpty() }
    }
}
