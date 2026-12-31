package com.shlok.ezer.core.voice

import java.io.File

/**
 * Native code can end the whole app without an exception. When that happens in something that starts by itself, the app dies at
 * every start and cannot be opened again. This writes down that such code is running, so the next start knows how it ended.
 * [version] is the installed app: an update may have fixed it and tries again.
 */
class LoadGuard(private val file: File, private val version: String) {
    /** True when it ended the app [MOST] times in a row. One time can be the system or the user who closed the app at that moment. */
    fun broken(): Boolean = failures() >= MOST

    /** Runs [load], or gives null without trying when it is [broken]. An exception is no crash and does not count. */
    fun <T> run(load: () -> T): T? {
        val before = failures()
        if (before >= MOST) return null
        // Without the note there is no way back from a crash, so then it is not tried.
        if (runCatching { file.writeText("$version\n${before + 1}") }.isFailure) return null
        try {
            return load()
        } finally {
            file.delete()
        }
    }

    private fun failures(): Int = runCatching { file.readLines() }.getOrNull()
        ?.takeIf { it.firstOrNull() == version }?.getOrNull(1)?.toIntOrNull() ?: 0

    private companion object { const val MOST = 2 }
}
