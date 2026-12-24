package com.shlok.ezer.cap.phone.shell

import com.shlok.ezer.diag.EzerLog
import android.annotation.SuppressLint
import android.content.ComponentName
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Display
import com.shlok.ezer.cap.phone.shell.ShellService.Behind
import com.shlok.ezer.cap.phone.shell.ShellService.Sorting
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.TAG
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.MAX_TASKS
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.PER_USER_RANGE
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.TASK_INFO
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.WCT
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.ACTIVITY_TYPE_UNDEFINED
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.ACTIVITY_TYPE_STANDARD
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.resolveTargetUid
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.sameCopy

internal fun ShellService.inUseOnMainScreen(packageName: String, userId: Int? = null): Boolean {
    val visibleField = runCatching { TASK_INFO.getField("isVisible") }.getOrNull()
    return tasksOn(Display.DEFAULT_DISPLAY).withIndex().any { (index, task) ->
        isCopy(task, packageName, userId) && (visibleField?.getBoolean(task) ?: (index == 0))
    }
}

internal fun ShellService.tasksOn(displayId: Int): List<Any> {
    val methods = taskManager.javaClass.methods.filter { it.name == "getTasks" }
    val withDisplay = methods.firstOrNull { it.parameterTypes.size == 4 }
    val tasks = if (withDisplay != null) {
        withDisplay.invoke(taskManager, MAX_TASKS, false, false, displayId)
    } else {
        methods.first { it.parameterTypes.size == 3 }.invoke(taskManager, MAX_TASKS, false, false)
    } as List<*>
    val displayField = TASK_INFO.getField("displayId")
    return tasks.filterNotNull().filter { displayField.getInt(it) == displayId }
}

internal fun ShellService.allTasks(): List<Any> {
    val methods = taskManager.javaClass.methods.filter { it.name == "getTasks" }
    val withDisplay = methods.firstOrNull { it.parameterTypes.size == 4 }
    val tasks = if (withDisplay != null) {
        withDisplay.invoke(taskManager, MAX_TASKS, false, false, Display.INVALID_DISPLAY)
    } else {
        methods.first { it.parameterTypes.size == 3 }.invoke(taskManager, MAX_TASKS, false, false)
    } as List<*>
    return tasks.filterNotNull()
}

internal fun ShellService.task(taskId: Int): Any? {
    val idField = TASK_INFO.getField("taskId")
    return allTasks().firstOrNull { idField.getInt(it) == taskId }
}

internal fun ShellService.sortAndMove(displayId: Int, keep: Array<String>?, close: Array<String>?): Sorting {
    val closed = ArrayList<String>()
    val notes = LinkedHashSet<String>()
    val moved = ArrayList<AppsAfterTask.Fate>()
    val hidden = HashSet<Int>()
    val ids = HashSet<Int>()
    try {
        val playing = playingUids()
        if (playing == null) notes += AppsAfterTask.NOTE_PLAYBACK_UNKNOWN
        val rows = tasksOn(displayId)
        val idField = TASK_INFO.getField("taskId")
        val byId = rows.associateBy { idField.getInt(it) }
        ids += byId.keys
        val fates = AppsAfterTask.decide(rows.map { afterTaskRow(it, playing) },
            AppsAfterTask.normalize(keep, myUser), AppsAfterTask.normalize(close, myUser), untouched(rows).keys)
        var supported = true
        for (f in fates) {
            if (!f.keep) { closed += AppsAfterTask.closedEntry(f); continue }
            if (!supported) { closed += AppsAfterTask.closedEntry(f.copy(keep = false, why = AppsAfterTask.Why.MoveUnsupported)); continue }
            when (keepBehind(byId.getValue(f.task.id))) {
                Behind.OK -> moved += f
                Behind.HIDDEN -> { moved += f; hidden += f.task.id }
                Behind.UNSUPPORTED -> {
                    supported = false
                    notes += AppsAfterTask.NOTE_MOVE_UNSUPPORTED
                    closed += AppsAfterTask.closedEntry(f.copy(keep = false, why = AppsAfterTask.Why.MoveUnsupported))
                }
            }
        }
        val playingNow = if (moved.isEmpty()) null else playingUids()
        val nowLoud = moved.map { f -> AppsAfterTask.recheck(f, task(f.task.id)?.let { playingIn(it, playingNow) }) }.filter { !it.keep }
        for (f in nowLoud) {
            sendBackToClose(f.task.id, displayId)
            moved.removeAll { it.task.id == f.task.id }
            closed += AppsAfterTask.closedEntry(f)
        }
    } catch (t: Throwable) {
        EzerLog.e(TAG, "finishDisplay: cannot inspect tasks, closing the rest with the display", t)
        notes += "error ${t.javaClass.simpleName}"
    }
    return Sorting(moved, closed, notes, hidden, ids)
}

internal fun ShellService.closeOut(displayId: Int, sorting: Sorting, settled: SettleBehind.Plan.Done?): Bundle {
    val (moved, closed, notes) = Triple(sorting.moved, sorting.closed, sorting.notes)
    fun ofUser(f: AppsAfterTask.Fate) = f.why == AppsAfterTask.Why.CameAlong && synchronized(brought) { brought[f.task.id] }?.ofUser == true
    if (settled == null) notes += AppsAfterTask.NOTE_SETTLE_UNKNOWN
    else try {
        val ids = moved.mapTo(LinkedHashSet()) { it.task.id }
        val final = SettleBehind.closeOut(ids, settled.fallback, seenOnMain(ids))
        for (f in moved.filter { it.task.id in final.fallback && !ofUser(it) }) {
            EzerLog.w(TAG, "task ${f.task.id} is still in front on the main screen, closing it with display $displayId")
            sendBackToClose(f.task.id, displayId)
            closed += AppsAfterTask.closedEntry(f.copy(keep = false, why = AppsAfterTask.Why.StillInFront))
        }
        if (final.fallback.isNotEmpty()) notes += AppsAfterTask.NOTE_STILL_IN_FRONT
        if (final.gone.isNotEmpty()) Log.i(TAG, "tasks ${final.gone} left the main screen while settling; not keeping them")
        moved.removeAll { it.task.id !in final.kept }
    } catch (t: Throwable) {
        EzerLog.e(TAG, "finishDisplay: cannot recheck the main screen", t)
        notes += "error ${t.javaClass.simpleName}"
    }
    val hidden = moved.count { it.task.id in sorting.hidden }
    if (hidden > 0) notes += "$hidden ${AppsAfterTask.NOTE_LEFT_HIDDEN}"
    val keptAt = SystemClock.elapsedRealtime()
    // The pages the user had open are theirs again, and not something that this task left behind.
    // One that is still hidden stays noted, because the next start of the app shows it again.
    moved.removeAll { ofUser(it) && it.task.id !in sorting.hidden }
    synchronized(brought) { sorting.ids.forEach(brought::remove) }
    synchronized(kept) { moved.forEach { kept[it.task.id] = KeptTask(it.key, keptAt) } }
    releaseDisplay(displayId)
    return Bundle().apply {
        putStringArray(AppsAfterTask.KEY_KEPT, moved.map { it.key }.toTypedArray())
        putStringArray(AppsAfterTask.KEY_CLOSED, closed.toTypedArray())
        putString(AppsAfterTask.KEY_NOTE, notes.joinToString("; ").ifEmpty { null })
    }
}

internal fun ShellService.sendBackToClose(taskId: Int, displayId: Int) {
    if (!moveUnseen(taskId, displayId)) removeTask(taskId)
}

internal fun ShellService.afterTaskRow(t: Any, playing: Map<Int, Set<String>>?): AppsAfterTask.Task {
    val user = runCatching { TASK_INFO.getField("userId").getInt(t) }.getOrDefault(myUser)
    val pkgs = packagesOf(t).distinct()
    val type = runCatching { TASK_INFO.getField("topActivityType").getInt(t) }.getOrNull()
    return AppsAfterTask.Task(
        id = TASK_INFO.getField("taskId").getInt(t),
        keys = pkgs.map { AppsAfterTask.keyOf(it, user, myUser) },
        standard = type == null || type == ACTIVITY_TYPE_UNDEFINED || type == ACTIVITY_TYPE_STANDARD,
        own = pkgs.any { it in ownPackages },
        playing = playingIn(t, playing),
        muted = synchronized(muted) { pkgs.any { muted.contains(AppsAfterTask.keyOf(it, user, myUser)) } },
    )
}

internal fun ShellService.playingIn(task: Any, playing: Map<Int, Set<String>>?): Boolean? {
    playing ?: return null
    val user = runCatching { TASK_INFO.getField("userId").getInt(task) }.getOrNull()
    val pkgs = packagesOf(task)
    return playing.any { (uid, owners) -> (user == null || uid / PER_USER_RANGE == user) && pkgs.any { it in owners } }
}

internal fun ShellService.playingUids(): Map<Int, Set<String>>? {
    val uids = runCatching {
        val configs = context.getSystemService(AudioManager::class.java).activePlaybackConfigurations
        val uidOf = AudioPlaybackConfiguration::class.java.getMethod("getClientUid")
        val stateOf = AudioPlaybackConfiguration::class.java.getMethod("getPlayerState")
        val rows = configs.map { (uidOf.invoke(it) as Int) to (stateOf.invoke(it) as Int) }
        if (rows.any { it.first < 0 }) null
        else rows.filter { it.second == AppsAfterTask.PLAYER_STATE_STARTED }.map { it.first }.toSet()
    }.onFailure { EzerLog.w(TAG, "playback configurations unavailable", it) }.getOrNull()
        ?: sh("dumpsys", "audio").takeIf { it.first == 0 }?.second?.let(AppsAfterTask::playingUids)
        ?: return null
    return uids.associateWith { uid ->
        runCatching { context.packageManager.getPackagesForUid(uid)?.toSet() }.getOrNull().orEmpty()
    }
}

internal fun ShellService.keepBehind(row: Any): Behind = moveBehind(row, Display.DEFAULT_DISPLAY)

internal fun ShellService.moveBehind(row: Any, displayId: Int): Behind {
    val id = TASK_INFO.getField("taskId").getInt(row)
    val token = runCatching { TASK_INFO.getField("token").get(row) }.getOrNull() ?: return Behind.UNSUPPORTED
    val kept = UnseenMove.behind(
        setHidden = { hidden -> transact { wct -> wctCall(wct, "setHidden", token, hidden) } },
        move = { moveRoot(id, displayId) },
        toBack = { transact { wct -> wctCall(wct, "reorder", token, false) } },
    )
    return when (kept) {
        UnseenMove.Behind.Kept -> Behind.OK
        UnseenMove.Behind.NotMoved -> Behind.UNSUPPORTED
        UnseenMove.Behind.LeftHidden -> {
            EzerLog.w(TAG, "task $id is still hidden on display $displayId; its next move will unhide it")
            Behind.HIDDEN
        }
    }
}

internal fun ShellService.seenOnMain(ids: Set<Int>): List<SettleBehind.Seen> {
    if (ids.isEmpty()) return emptyList()
    val idField = TASK_INFO.getField("taskId")
    val visibleField = runCatching { TASK_INFO.getField("isVisible") }.getOrNull()
    return tasksOn(Display.DEFAULT_DISPLAY).withIndex().mapNotNull { (index, row) ->
        val id = idField.getInt(row)
        if (id !in ids) null else SettleBehind.Seen(id, onMain = true, visible = visibleField?.getBoolean(row) ?: (index == 0))
    }
}

internal fun ShellService.settleBehind(moved: Set<Int>): SettleBehind.Plan.Done? = try {
    val start = SystemClock.uptimeMillis()
    var lastReorder: Long? = null
    var watching = moved
    val gone = LinkedHashSet<Int>()
    var done: SettleBehind.Plan.Done? = null
    while (done == null) {
        val now = SystemClock.uptimeMillis()
        when (val plan = SettleBehind.plan(watching, seenOnMain(watching), now - start, lastReorder?.let { now - it })) {
            is SettleBehind.Plan.Done -> done = plan.copy(gone = plan.gone + gone)
            is SettleBehind.Plan.Wait -> {
                gone += plan.gone
                watching = watching - plan.gone
                if (plan.reorder.isNotEmpty()) {
                    lastReorder = now
                    sendToBack(plan.reorder)
                }
                Thread.sleep(SettleBehind.POLL_MS)
            }
        }
    }
    if (done.fallback.isNotEmpty()) EzerLog.w(TAG, "moved tasks ${done.fallback} are still visible on the main screen after ${SettleBehind.TIMEOUT_MS}ms")
    done
} catch (t: Throwable) {
    EzerLog.e(TAG, "cannot watch moved tasks settle on the main screen", t)
    null
}

internal fun ShellService.sendToBack(ids: Set<Int>) {
    val idField = TASK_INFO.getField("taskId")
    for (row in tasksOn(Display.DEFAULT_DISPLAY)) {
        val id = idField.getInt(row)
        if (id !in ids) continue
        EzerLog.w(TAG, "moved task $id is still visible on the main screen, sending it back")
        val token = runCatching { TASK_INFO.getField("token").get(row) }.getOrNull() ?: continue
        transact { wct -> wctCall(wct, "reorder", token, false) }
    }
}

internal fun ShellService.moveRoot(taskId: Int, displayId: Int): Boolean = try {
    taskManager.javaClass.getMethod("moveRootTaskToDisplay", Int::class.java, Int::class.java).invoke(taskManager, taskId, displayId)
    true
} catch (t: Throwable) {
    EzerLog.w(TAG, "moveRootTaskToDisplay unavailable, falling back to am", t)
    exec("am", "display", "move-stack", "$taskId", "$displayId") == 0
}

internal fun ShellService.removeTask(taskId: Int): Boolean = try {
    taskManager.javaClass.getMethod("removeTask", Int::class.java).invoke(taskManager, taskId) as Boolean
} catch (t: Throwable) {
    EzerLog.w(TAG, "removeTask unavailable, falling back to am", t)
    exec("am", "stack", "remove", "$taskId") == 0
}

@SuppressLint("PrivateApi")
internal fun ShellService.transact(build: (Any) -> Unit): Boolean = try {
    val wct = WCT.getConstructor().newInstance()
    build(wct)
    val controller = taskManager.javaClass.getMethod("getWindowOrganizerController").invoke(taskManager)!!
    controller.javaClass.methods.first { it.name == "applyTransaction" && it.parameterTypes.size == 1 }.invoke(controller, wct)
    true
} catch (t: Throwable) {
    EzerLog.w(TAG, "window container transaction failed", t)
    false
}

@SuppressLint("PrivateApi")
internal fun ShellService.wctCall(wct: Any, method: String, token: Any, flag: Boolean) {
    WCT.getMethod(method, Class.forName("android.window.WindowContainerToken"), Boolean::class.javaPrimitiveType).invoke(wct, token, flag)
}

internal fun ShellService.keptOnMain(packageName: String, userId: Int): List<Any> {
    if (synchronized(kept) { kept.isEmpty() }) return emptyList()
    val idField = TASK_INFO.getField("taskId")
    val displayField = TASK_INFO.getField("displayId")
    val visibleField = runCatching { TASK_INFO.getField("isVisible") }.getOrNull()
    val activeField = runCatching { TASK_INFO.getField("lastActiveTime") }.getOrNull()
    val all = allTasks()
    val ids = synchronized(kept) {
        val alive = all.associateBy { idField.getInt(it) }
        kept.entries.removeAll { (id, k) ->
            val t = alive[id] ?: return@removeAll true
            k.userTookOver(runCatching { activeField?.getLong(t) }.getOrNull())
                .also { if (it) Log.i(TAG, "kept task $id was used by the user since; leaving it alone") }
        }
        kept.keys.toSet()
    }
    return all.filter { t ->
        idField.getInt(t) in ids && displayField.getInt(t) == Display.DEFAULT_DISPLAY && isCopy(t, packageName, userId) &&
            visibleField?.getBoolean(t) != true
    }
}

internal fun ShellService.resumeKept(displayId: Int, packageName: String, userId: Int): Boolean {
    val row = runCatching { keptOnMain(packageName, userId).firstOrNull() }.getOrNull() ?: return false
    val id = TASK_INFO.getField("taskId").getInt(row)
    val token = runCatching { TASK_INFO.getField("token").get(row) }.getOrNull()
    val moved = if (token == null) moveRoot(id, displayId) else UnseenMove.run(
        setHidden = { hidden -> transact { wct -> wctCall(wct, "setHidden", token, hidden) } },
        move = { moveRoot(id, displayId) },
        stillHidden = { EzerLog.w(TAG, "task $id is still hidden after moving it to display $displayId") },
    )
    if (!moved) return false
    synchronized(kept) { kept.remove(id) }
    return true
}

internal fun ShellService.dropKept(packageName: String, userId: Int) {
    keptOnMain(packageName, userId).forEach { t ->
        val id = TASK_INFO.getField("taskId").getInt(t)
        if (removeTask(id)) synchronized(kept) { kept.remove(id) }
    }
}

internal fun ShellService.taskRows(): List<MainScreenLog.Task> {
    val id = TASK_INFO.getField("taskId")
    val display = TASK_INFO.getField("displayId")
    val user = runCatching { TASK_INFO.getField("userId") }.getOrNull()
    val type = runCatching { TASK_INFO.getField("topActivityType") }.getOrNull()
    return allTasks().map { t ->
        val top = TASK_INFO.getField("topActivity").get(t) as? ComponentName
        MainScreenLog.Task(
            taskId = id.getInt(t),
            displayId = display.getInt(t),
            packageName = top?.packageName ?: (TASK_INFO.getField("baseActivity").get(t) as? ComponentName)?.packageName,
            userId = user?.getInt(t) ?: -1,
            topActivity = top?.className,
            standard = type?.getInt(t)?.let { it == ACTIVITY_TYPE_UNDEFINED || it == ACTIVITY_TYPE_STANDARD } ?: true,
        )
    }
}

internal fun ShellService.topTaskUid(displayId: Int): Int? = try {
    val task = tasksOn(displayId).firstOrNull() ?: return null
    val top = TASK_INFO.getField("topActivity").get(task) as? ComponentName
    val packageName = top?.packageName ?: return null
    val userId = TASK_INFO.getField("userId").getInt(task)
    resolveTargetUid(Build.VERSION.SDK_INT, packageName, userId) { pkg, user ->
        val pm = context.packageManager
        pm.javaClass.getMethod("getPackageUidAsUser", String::class.java, Int::class.java, Int::class.java)
            .invoke(pm, pkg, 0, user) as Int
    }
} catch (t: Throwable) {
    EzerLog.w(TAG, "resolve top task uid on display $displayId failed", t)
    null
}
