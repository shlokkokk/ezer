package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.model.TokenEstimate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

fun interface DeskBackground {
    suspend fun render(lastUserText: String): String?

    companion object {
        const val TASKS_HEADING = "Current tasks:"
        const val MEMORY_HEADING = "Relevant memories:"

        fun miniAppsHeading(): String = "Mini-apps:"
    }
}

private class RecallOncePerText(
    private val fetch: suspend (String) -> String?,
) {
    private val mutex = Mutex()
    private var lastKey: String? = null
    private var lastValue: String? = null

    suspend fun get(text: String): String? = mutex.withLock {
        val key = text.trim()
        if (key.isEmpty()) return@withLock null
        if (key == lastKey) return@withLock lastValue
        val value = try {
            fetch(key)?.trim()?.takeIf { it.isNotEmpty() }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            // Do not cache transient failures so the next call retries.
            return@withLock null
        }
        lastKey = key
        lastValue = value
        value
    }
}

fun deskBackground(
    tasks: () -> List<DeskTaskView>,
    memory: suspend (String) -> String?,
    miniApps: suspend (String) -> String?,
): DeskBackground {
    val memCache = RecallOncePerText(memory)
    val appCache = RecallOncePerText(miniApps)
    return DeskBackground { lastUserText ->
        val sections = mutableListOf<String>()
        val board = DeskBoard.render(tasks())
        if (!board.isNullOrBlank()) {
            sections += "${DeskBackground.TASKS_HEADING}\n$board"
        }
        val mem = memCache.get(lastUserText)
        if (!mem.isNullOrBlank()) {
            sections += "${DeskBackground.MEMORY_HEADING}\n$mem"
        }
        val apps = appCache.get(lastUserText)
        if (!apps.isNullOrBlank()) {
            sections += "${DeskBackground.miniAppsHeading()}\n$apps"
        }
        sections.joinToString("\n\n").takeIf { it.isNotBlank() }
    }
}

fun deskBackground(
    tasks: () -> List<DeskTaskView>,
    memory: suspend (String) -> String?,
): DeskBackground = deskBackground(tasks = tasks, memory = memory, miniApps = { null })

suspend fun DeskBackground.opening(prior: List<Turn>): String? {
    val lastUser = prior.lastOrNull { it.userText.isNotBlank() }?.userText.orEmpty()
    val body = render(lastUser) ?: return null
    return if (TokenEstimate.of(body) <= 2_000) body else TokenEstimate.clip(body, 2_000, "...")
}
