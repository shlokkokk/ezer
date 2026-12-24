package com.shlok.ezer.chat.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/**
 * The last archived or deleted chat, for as long as it can be brought back. A delete is only carried out when that time
 * is over or the menu closes. If the app dies before, the chat is still there.
 */
@Stable
internal class DrawerUndo(first: ArchiveUndo? = null) {
    var last by mutableStateOf(first)
        private set

    /** Not shown any more, but not deleted yet. */
    val leaving: Set<String> get() = setOfNotNull(last?.takeIf { it.deleted }?.id)

    /** [delete] carries out an earlier delete that can no longer be undone. */
    fun put(next: ArchiveUndo, delete: (String) -> Unit) {
        finish(delete)
        last = next
    }

    fun finish(delete: (String) -> Unit) {
        val done = last ?: return
        last = null
        if (done.deleted) delete(done.id)
    }

    fun take(): ArchiveUndo? = last.also { last = null }
}

@Composable
internal fun rememberDrawerUndo(open: Boolean, delete: (String) -> Unit): DrawerUndo {
    val undo = rememberSaveable(saver = listSaver(
        save = { u -> u.last?.let { listOf(it.id, it.title, it.deleted.toString()) }.orEmpty() },
        restore = { DrawerUndo(it.takeIf { v -> v.size == 3 }?.let { v -> ArchiveUndo(v[0], v[1], v[2].toBoolean()) }) },
    )) { DrawerUndo() }
    val last = undo.last
    LaunchedEffect(last, open) {
        if (last == null) return@LaunchedEffect
        if (open) delay(if (last.deleted) DELETE_UNDO_MS else ARCHIVE_UNDO_MS)
        undo.finish(delete)
    }
    return undo
}

private const val ARCHIVE_UNDO_MS = 4_000L
private const val DELETE_UNDO_MS = 6_000L
