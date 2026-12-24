package com.shlok.ezer.cap.phone.shell

import android.os.SystemClock
import android.util.Log
import android.view.Display
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.START_OK
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.START_OK_COLD_IGNORED
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.TAG
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.TASK_INFO
import com.shlok.ezer.diag.EzerLog

/** Opens an app with [open], then brings its other page stacks. A failure here never spoils the start itself. */
internal fun ShellService.withParkedPages(displayId: Int, open: () -> Int): Int = synchronized(launchLock) {
    val result = open()
    if (result == START_OK || result == START_OK_COLD_IGNORED) {
        try {
            bringParked(displayId)
        } catch (t: Throwable) {
            EzerLog.w(TAG, "cannot bring the other pages of the app to display $displayId", t)
        }
    }
    result
}

private fun ShellService.bringParked(displayId: Int) {
    val opened = tasksOn(displayId).firstOrNull() ?: return
    val packages = packagesOf(opened).distinct()
    val user = runCatching { TASK_INFO.getField("userId").getInt(opened) }.getOrDefault(myUser)
    val visible = runCatching { TASK_INFO.getField("isVisible") }.getOrNull()
    val onMain = tasksOn(Display.DEFAULT_DISPLAY)
    val rows = onMain.withIndex().associate { (index, task) -> afterTaskRow(task, null).let { row ->
        row.id to (task to ParkedPages.Page(row.id, packages.any { isCopy(task, it, user) }, row.standard, row.own, visible?.getBoolean(task) ?: (index == 0)))
    } }
    for (id in ParkedPages.toBring(rows.values.map { it.second })) {
        if (moveBehind(rows.getValue(id).first, displayId) == ShellService.Behind.UNSUPPORTED) return
        val left = synchronized(kept) { kept.remove(id) }
        synchronized(brought) { brought[id] = ParkedPages.Brought(SystemClock.elapsedRealtime(), ofUser = left == null) }
        Log.i(TAG, "task $id came along to display $displayId")
    }
}

/** The page stacks among [tasks] that came along and were not opened since. */
internal fun ShellService.untouched(tasks: List<Any>): Map<Int, ParkedPages.Brought> {
    if (synchronized(brought) { brought.isEmpty() }) return emptyMap()
    val active = runCatching { TASK_INFO.getField("lastActiveTime") }.getOrNull()
    val id = TASK_INFO.getField("taskId")
    return tasks.mapNotNull { t ->
        val b = synchronized(brought) { brought[id.getInt(t)] } ?: return@mapNotNull null
        if (b.untouched(runCatching { active?.getLong(t) }.getOrNull())) id.getInt(t) to b else null
    }.toMap()
}

/** A hidden screen closes everything on it when it goes. What the user had open goes back first, also when a task ended badly. */
internal fun ShellService.giveBack(displayId: Int) {
    try {
        val rows = tasksOn(displayId)
        val mine = untouched(rows).filterValues { it.ofUser }.keys
        val id = TASK_INFO.getField("taskId")
        rows.filter { id.getInt(it) in mine }.forEach { moveBehind(it, Display.DEFAULT_DISPLAY) }
        synchronized(brought) { rows.forEach { brought.remove(id.getInt(it)) } }
    } catch (t: Throwable) {
        EzerLog.w(TAG, "cannot give back the pages on display $displayId", t)
    }
}

/** Every move of an app between two screens that is not part of [UnseenMove.behind]. The app ends up in front on [displayId]. */
internal fun ShellService.moveUnseen(taskId: Int, displayId: Int): Boolean {
    val token = runCatching { task(taskId)?.let { TASK_INFO.getField("token").get(it) } }.getOrNull() ?: return moveRoot(taskId, displayId)
    val moved = UnseenMove.run(
        setHidden = { hidden -> transact { wct -> wctCall(wct, "setHidden", token, hidden) } },
        move = { moveRoot(taskId, displayId) },
        stillHidden = { EzerLog.w(TAG, "task $taskId is still hidden after moving it to display $displayId") },
    )
    if (moved && displayId == Display.DEFAULT_DISPLAY) runCatching {
        // It could not take the focus while it was hidden.
        taskManager.javaClass.getMethod("setFocusedTask", Int::class.java).invoke(taskManager, taskId)
    }.onFailure { EzerLog.w(TAG, "cannot focus task $taskId", it) }
    return moved
}
