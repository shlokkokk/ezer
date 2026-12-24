package com.shlok.ezer.cap.phone.shell

import com.shlok.ezer.diag.EzerLog
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.UserHandle
import android.os.UserManager
import android.view.Display
import com.shlok.ezer.core.screen.uistate.AppCopies
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.TAG
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.PER_USER_RANGE
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.START_OK
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.START_IN_USE_ON_MAIN
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.START_NOT_FOUND
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.START_ERROR
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.START_OK_COLD_IGNORED
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.START_INVALID_LINK
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.START_IN_USE_BY_OTHER
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.START_UNRESOLVED
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.PROFILE_API_VISIBILITY_HIDDEN
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.TASK_INFO
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.USER_CURRENT
import com.shlok.ezer.cap.phone.shell.ShellService.Companion.sameCopy

internal fun ShellService.launchOptions(displayId: Int): ActivityOptions {
    awake.beforeUse(displayId)
    return ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
}

/** `am start` for phones without the direct call, also without Android's opening animation. */
private fun ShellService.amStart(vararg args: String): Int = exec("am", "start", "--activity-no-animation", *args)

internal fun ShellService.startAsShell(intent: Intent, resolvedType: String?, options: Bundle, userId: Int, what: String): Boolean {
    // The background of Android's opening animation is a grey layer over every screen that takes part, also the user's own.
    intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
    // (caller, callingPackage, callingFeatureId, intent, resolvedType, resultTo, resultWho,
    //  requestCode, flags, profilerInfo, options, userId)
    val result = startActivityAsUser.invoke(
        taskManager, null, ShellContext.SHELL_PACKAGE, null, intent, resolvedType, null, null,
        0, 0, null, options, userId,
    ) as Int
    if (result < 0) EzerLog.w(TAG, "startActivityAsUser($what) -> $result")
    return result >= 0
}

internal inline fun ShellService.inUseCode(packages: Collection<String>, displayId: Int, userId: Int? = null, onMain: () -> Boolean): Int? = try {
    when {
        onMain() -> START_IN_USE_ON_MAIN
        onOtherOwnDisplay(packages, displayId, userId) -> START_IN_USE_BY_OTHER
        else -> null
    }
} catch (t: Throwable) {
    EzerLog.e(TAG, "cannot inspect main-screen tasks", t)
    START_ERROR
}

internal fun ShellService.linkInUseOnMain(packages: List<String>): Boolean =
    ShellLinks.inUse(packages, tasksOn(Display.DEFAULT_DISPLAY).flatMap(::packagesOf).toSet())

internal fun ShellService.start(displayId: Int, packageName: String, userId: Int): Int =
    withParkedPages(displayId) { startMain(displayId, packageName, userId) }

private fun ShellService.startMain(displayId: Int, packageName: String, userId: Int): Int = synchronized(launchLock) {
    com.shlok.ezer.diag.traceSection("Ezer:Shell.launchStart") {
        if (!ownDisplay(displayId)) return@traceSection START_ERROR
        inUseCode(listOf(packageName), displayId, userId) { inUseOnMainScreen(packageName, userId) }?.let { return@traceSection it }
        if (resumeKept(displayId, packageName, userId)) return@traceSection START_OK
        val intent = launchIntent(packageName, userId) ?: return@traceSection START_NOT_FOUND
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val options = launchOptions(displayId).toBundle()
        val component = intent.component
        if (userId != myUser && component != null && startAsLauncher(component, userId, options)) return@traceSection START_OK
        val ok = try {
            startAsShell(intent, null, options, if (userId == myUser) USER_CURRENT else userId, "$packageName, user $userId")
        } catch (t: Throwable) {
            EzerLog.w(TAG, "startActivityAsUser unavailable, falling back to am start", t)
            val component = intent.component?.flattenToShortString() ?: return@traceSection START_NOT_FOUND
            val user = if (userId == myUser) emptyArray() else arrayOf("--user", "$userId")
            amStart(*user, "--display", "$displayId", "-n", component) == 0
        }
        if (ok) START_OK else START_ERROR
    }
}

internal fun ShellService.startAsLauncher(component: ComponentName, userId: Int, options: Bundle): Boolean = try {
    val la = launcherApps ?: throw IllegalStateException("no launcherapps service")
    val user = UserHandle.getUserHandleForUid(userId * PER_USER_RANGE)
    val m = la.javaClass.methods.first { it.name == "startActivityAsUser" && it.parameterTypes.size in 6..7 && ComponentName::class.java in it.parameterTypes }
    val args: Array<Any?> = if (m.parameterTypes.size == 7) arrayOf(null, ShellContext.SHELL_PACKAGE, null, component, null, options, user)
    else arrayOf(null, ShellContext.SHELL_PACKAGE, component, null, options, user)
    m.invoke(la, *args)
    true
} catch (t: Throwable) {
    EzerLog.w(TAG, "launcher-style start of ${component.flattenToShortString()} in user $userId failed", t)
    false
}

@SuppressLint("PrivateApi")
internal fun ShellService.launchIntent(packageName: String, userId: Int): Intent? {
    if (userId == myUser) return context.packageManager.getLaunchIntentForPackage(packageName)
    val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
    val found = try {
        val pm = context.packageManager
        val m = pm.javaClass.getMethod("queryIntentActivitiesAsUser", Intent::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        (m.invoke(pm, query, 0, userId) as List<*>).filterIsInstance<ResolveInfo>().map { it.activityInfo.packageName to it.activityInfo.name }
    } catch (t: Throwable) {
        EzerLog.w(TAG, "queryIntentActivitiesAsUser failed, asking the package service", t)
        val args = ActivityQuery.args(Intent.ACTION_MAIN, category = Intent.CATEGORY_LAUNCHER, packageName = packageName, user = "$userId")
        sh(*args.toTypedArray()).takeIf { it.first == 0 }?.second?.let(ActivityQuery::parse)
    }
    val (pkg, cls) = found?.firstOrNull { it.first == packageName } ?: return null
    return Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(ComponentName(pkg, cls))
}

internal fun ShellService.onOtherOwnDisplay(packages: Collection<String>, displayId: Int, userId: Int? = null): Boolean {
    val others = synchronized(displays) { displays.keys.toSet() } - displayId
    if (others.isEmpty()) return false
    val displayField = TASK_INFO.getField("displayId")
    return allTasks().any { t -> displayField.getInt(t) in others && packages.any { isCopy(t, it, userId) } }
}

internal fun ShellService.isCopy(task: Any, packageName: String, userId: Int?): Boolean =
    sameCopy(packagesOf(task), runCatching { TASK_INFO.getField("userId").getInt(task) }.getOrNull(), packageName, userId)

internal fun ShellService.restart(displayId: Int, packageName: String, userId: Int): Int = synchronized(launchLock) {
    com.shlok.ezer.diag.traceSection("Ezer:Shell.launchRestart") {
        if (!ownDisplay(displayId)) return@traceSection START_ERROR
        val decision = try {
            if (onOtherOwnDisplay(listOf(packageName), displayId, userId)) return@traceSection START_IN_USE_BY_OTHER
            dropKept(packageName, userId)
            val displayField = TASK_INFO.getField("displayId")
            val copies = allTasks().filter { isCopy(it, packageName, userId) }
            val ofUser = untouched(copies).filterValues { it.ofUser }.keys
            val idField = TASK_INFO.getField("taskId")
            // Closing the app would also close the pages of the user that only came along.
            val taskDisplays = copies.map { if (idField.getInt(it) in ofUser) Display.DEFAULT_DISPLAY else displayField.getInt(it) }
            ColdStart.decide(taskDisplays, displayId, inUseOnMainScreen(packageName, userId))
        } catch (t: Throwable) {
            EzerLog.e(TAG, "cannot inspect tasks", t)
            return@traceSection START_ERROR
        }
        if (launchIntent(packageName, userId) == null) return@traceSection START_NOT_FOUND
        when (decision) {
            ColdStart.IN_USE -> START_IN_USE_ON_MAIN
            ColdStart.WARM -> start(displayId, packageName, userId).let { if (it == START_OK) START_OK_COLD_IGNORED else it }
            ColdStart.RESTART -> {
                val user = if (userId == myUser) "current" else "$userId"
                if (exec("am", "force-stop", "--user", user, packageName) != 0) return@traceSection START_ERROR
                start(displayId, packageName, userId)
            }
        }
    }
}

@SuppressLint("PrivateApi")
internal fun ShellService.users(): List<AppCopies.User>? {
    val um = runCatching { context.getSystemService(UserManager::class.java) }.getOrNull()
        ?: UserManager::class.java.getMethod("get", Context::class.java).invoke(null, context) as UserManager
    val list = (runCatching { um.javaClass.getMethod("getAliveUsers").invoke(um) }.getOrNull()
        ?: runCatching { um.javaClass.getMethod("getUsers").invoke(um) }.getOrNull()) as? List<*> ?: return null
    val info = Class.forName("android.content.pm.UserInfo")
    val flagsToString = runCatching { info.getMethod("flagsToString", Int::class.javaPrimitiveType) }.getOrNull()
    val dumped by lazy { sh("dumpsys", "user").takeIf { it.first == 0 }?.second?.let(AppCopies::parseDumpsys).orEmpty() }
    return list.filterNotNull().map { u ->
        val id = info.getField("id").getInt(u)
        val flags = info.getField("flags").getInt(u)
        val handle = UserHandle.getUserHandleForUid(id * PER_USER_RANGE)
        val props = runCatching { um.javaClass.getMethod("getUserProperties", UserHandle::class.java).invoke(um, handle) }.getOrNull()
        fun prop(name: String): Any? = props?.let { p -> runCatching { p.javaClass.getMethod(name).invoke(p) }.getOrNull() }
        val names = flagsToString?.let { m -> runCatching { (m.invoke(null, flags) as? String)?.let(::flagNames) }.getOrNull() }
            ?: dumped[id]?.flagNames
        val group = runCatching { info.getField("profileGroupId").getInt(u) }.getOrDefault(AppCopies.NO_PROFILE_GROUP)
        val running = runCatching { um.isUserRunning(handle) }.getOrDefault(false)
        AppCopies.User(
            id = id,
            flags = flags,
            type = runCatching { info.getField("userType").get(u) as? String }.getOrNull(),
            profileGroupId = group,
            running = running,
            unlocked = running && runCatching { um.isUserUnlocked(handle) }.getOrDefault(false),
            quiet = runCatching { um.isQuietModeEnabled(handle) }.getOrDefault(false),
            mediaShared = prop("isMediaSharedWithParent") as? Boolean,
            hidden = (prop("getProfileApiVisibility") as? Int)?.let { it == PROFILE_API_VISIBILITY_HIDDEN },
            flagNames = names,
            parentId = group.takeIf { it != id && it != AppCopies.NO_PROFILE_GROUP } ?: if (flagsToString == null) dumped[id]?.parentId else null,
        )
    }
}

internal fun ShellService.flagNames(s: String): List<String> = s.trim('{', '}', ' ').split('|', ' ', ',').map(String::trim).filter(String::isNotEmpty)

internal fun ShellService.startOwnPage(displayId: Int, intent: Intent): Int {
    val component = intent.component ?: return START_INVALID_LINK
    val mine = runCatching { context.packageManager.getPackagesForUid(allowedUid)?.toList() }.getOrNull().orEmpty()
    if (component.className != SystemIntents.OWN_PAGE_CLASS || (mine.isNotEmpty() && component.packageName !in mine)) return START_INVALID_LINK
    val page = Intent().setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    val options = launchOptions(displayId).toBundle()
    val ok = try {
        startAsShell(page, null, options, USER_CURRENT, "own page")
    } catch (t: Throwable) {
        EzerLog.w(TAG, "startActivityAsUser unavailable, falling back to am start", t)
        amStart("--display", "$displayId", "--activity-clear-task", "-n", component.flattenToShortString()) == 0
    }
    return if (ok) START_OK else START_ERROR
}

internal fun ShellService.activitiesFor(intent: Intent, type: String?): List<Pair<String, String>>? = try {
    context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        .filter { it.activityInfo.exported }
        .map { it.activityInfo.packageName to it.activityInfo.name }
} catch (t: Throwable) {
    EzerLog.w(TAG, "queryIntentActivities failed, asking the package service", t)
    val args = ActivityQuery.args(intent.action!!, type, intent.dataString, intent.categories?.firstOrNull(), intent.`package`)
    sh(*args.toTypedArray()).takeIf { it.first == 0 }?.second?.let(ActivityQuery::parse)
        .also { if (it == null) EzerLog.e(TAG, "cannot resolve ${intent.action}") }
}

internal fun ShellService.packagesOf(task: Any): List<String> = listOf("baseActivity", "topActivity").mapNotNull {
    (TASK_INFO.getField(it).get(task) as? ComponentName)?.packageName
}

internal fun ShellService.launchView(displayId: Int, action: String?, uri: String?, packageName: String?): Int = synchronized(launchLock) {
    com.shlok.ezer.diag.traceSection("Ezer:Shell.launchView") {
        if (!ownDisplay(displayId)) return@traceSection START_ERROR
        ShellLinks.refuse(action, uri, packageName)?.let { return@traceSection it }
        val intent = Intent(action ?: Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        uri?.let { intent.data = Uri.parse(it) }
        packageName?.let { intent.setPackage(it) }
        if (action == null) intent.addCategory(Intent.CATEGORY_BROWSABLE)
        val candidates = activitiesFor(intent, null) ?: return@traceSection START_ERROR
        if (candidates.isEmpty()) return@traceSection START_UNRESOLVED
        val handlers = candidates.map { it.first }.distinct()
        inUseCode(handlers, displayId) { linkInUseOnMain(handlers) }?.let { return@traceSection it }
        candidates.singleOrNull()?.let { (pkg, cls) -> intent.component = ComponentName(pkg, cls) }
        val options = launchOptions(displayId).toBundle()
        val ok = try {
            startAsShell(intent, null, options, USER_CURRENT, "link")
        } catch (t: Throwable) {
            EzerLog.w(TAG, "startActivityAsUser unavailable, falling back to am start", t)
            val target = intent.component?.let { listOf("-n", it.flattenToShortString()) }
                ?: (listOf("-a", intent.action!!) + listOfNotNull(uri?.let { "-d" }, uri) + listOfNotNull(packageName?.let { "-p" }, packageName) +
                    (if (action == null) listOf("-c", Intent.CATEGORY_BROWSABLE) else emptyList()))
            amStart("--display", "$displayId", *target.toTypedArray()) == 0
        }
        if (ok) START_OK else START_ERROR
    }
}

internal fun ShellService.launchShare(displayId: Int, packageName: String, text: String): Int = synchronized(launchLock) {
    if (!ownDisplay(displayId)) return START_ERROR
    val intent = ShareIntent.of(packageName, text)
    val candidates = activitiesFor(intent, ShareIntent.TYPE) ?: return START_ERROR
    if (candidates.isEmpty()) return START_UNRESOLVED
    inUseCode(listOf(packageName), displayId) { inUseOnMainScreen(packageName) }?.let { return it }
    candidates.singleOrNull()?.let { (pkg, cls) -> intent.component = ComponentName(pkg, cls) }
    val options = launchOptions(displayId).toBundle()
    val ok = try {
        startAsShell(intent, ShareIntent.TYPE, options, USER_CURRENT, "share")
    } catch (t: Throwable) {
        EzerLog.w(TAG, "startActivityAsUser unavailable, falling back to am start", t)
        amStart(*ShareIntent.amArgs(displayId, packageName, text, intent.component?.flattenToShortString()).drop(2).toTypedArray()) == 0
    }
    if (ok) START_OK else START_ERROR
}

internal fun ShellService.launchShareFile(displayId: Int, packageName: String, uri: String, mime: String, text: String): Int = synchronized(launchLock) {
    if (!ownDisplay(displayId)) return START_ERROR
    val target = Uri.parse(uri)
    val intent = ShareIntent.ofFile(packageName, target, mime, text)
    val candidates = activitiesFor(intent, mime) ?: return START_ERROR
    if (candidates.isEmpty()) return START_UNRESOLVED
    inUseCode(listOf(packageName), displayId) { inUseOnMainScreen(packageName) }?.let { return it }
    candidates.singleOrNull()?.let { (pkg, cls) -> intent.component = ComponentName(pkg, cls) }
    val options = launchOptions(displayId).toBundle()
    val ok = try {
        startAsShell(intent, mime, options, USER_CURRENT, "share file")
    } catch (t: Throwable) {
        EzerLog.w(TAG, "startActivityAsUser unavailable, falling back to am start", t)
        amStart(*ShareIntent.amArgsFile(displayId, packageName, target, mime, text, intent.component?.flattenToShortString()).drop(2).toTypedArray()) == 0
    }
    if (ok) START_OK else START_ERROR
}

internal fun ShellService.launchSystemAction(displayId: Int, intent: Intent, asEzer: PendingIntent?): Int = synchronized(launchLock) {
    if (!ownDisplay(displayId)) return START_ERROR
    if (intent.component?.className == SystemIntents.OWN_PAGE_CLASS) return startOwnPage(displayId, intent)
    if (!SystemIntents.allowed(intent.action, intent.dataString)) return START_INVALID_LINK
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val candidates = activitiesFor(intent, intent.type) ?: return START_ERROR
    if (candidates.isEmpty()) return START_UNRESOLVED
    val handlers = candidates.map { it.first }.distinct()
    inUseCode(handlers, displayId) { linkInUseOnMain(handlers) }?.let { return it }
    val options = launchOptions(displayId)
    val asShell = try {
        startAsShell(intent, intent.type, options.toBundle(), USER_CURRENT, "${intent.action}")
    } catch (t: Throwable) {
        EzerLog.w(TAG, "startActivityAsUser(${intent.action}) refused as shell", t)
        false
    }
    if (asShell) return START_OK
    if (asEzer == null) return START_ERROR
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
    }
    return try {
        asEzer.send(context, 0, null, null, null, null, options.toBundle())
        START_OK
    } catch (t: Throwable) {
        EzerLog.w(TAG, "sending ${intent.action} as Ezer failed", t)
        START_ERROR
    }
}
