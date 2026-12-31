package com.shlok.ezer.core.engine.screen.access

import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.device.access.AppAccessPolicy
import com.shlok.ezer.core.device.access.AppAccessState
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.SystemAction
import kotlinx.coroutines.delay

/**
 * [inner], but nothing of an app the user has blocked is read or touched, nor of a page of [ownPackage] that only the user may operate ([protectedUi]).
 * [packages]: the apps with a window on the screen now, null for one that cannot be told. [windowToken]: changes whenever the windows do; null when nobody can say.
 */
class AppAccessScreenPort(
    private val inner: ScreenPort,
    override val appAccess: AppAccessPolicy,
    private val packages: suspend () -> List<String?>,
    private val protectedUi: () -> Boolean = { false },
    private val ownPackage: String? = null,
    private val windowToken: (() -> Long)? = null,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) : ScreenPort {
    /** The last check that went well, good as long as nothing it looked at has changed. */
    private class Verified(val token: Long, val revision: Long, val guarded: Boolean, val at: Long)

    @Volatile private var verified: Verified? = null

    override suspend fun checkAppAccess() {
        val state = appAccess.current()
        val guarded = protectedUi()
        if (!state.limits && !guarded) return
        val token = windowToken?.invoke()
        if (!holds(state, guarded, token)) verify(state, guarded, token, packages())
    }

    private fun holds(state: AppAccessState, guarded: Boolean, token: Long?): Boolean {
        val v = verified ?: return false
        return token != null && v.token == token && v.revision == state.revision && v.guarded == guarded && clock() - v.at in 0..CHECK_TTL_MS
    }

    /** An app that cannot be told may only have been opening, so it is looked at once more. */
    private suspend fun verify(state: AppAccessState, guarded: Boolean, token: Long?, front: List<String?>) {
        verified = null
        var now = state
        var shown = front
        if (now.available && now.limits && shown.any(String?::isNullOrBlank)) {
            delay(RETRY_MS)
            shown = packages()
            now = appAccess.current()
        }
        for (app in shown) {
            if (guarded && app == ownPackage) throw AppAccessDenied("app_access_protected", app)
            now.denial(app)?.let { throw it }
        }
        if (token != null) verified = Verified(token, now.revision, guarded, clock())
    }

    /** What [read] gives is held back when it shows a blocked app. It is judged by its own windows, so it needs no second look at them. */
    private suspend fun observed(read: suspend () -> ScreenSnapshot): ScreenSnapshot {
        val token = if (appAccess.current().limits || protectedUi()) windowToken?.invoke() else null
        val seen = read()
        val state = appAccess.current()
        val guarded = protectedUi()
        if (state.limits || guarded) verify(state, guarded, token, if (seen.windows.isEmpty()) packages() else seen.windows.map { it.packageName })
        return seen
    }

    /** Nothing is read from a blocked app, and nothing that came up while reading gets out. */
    private suspend fun <T> checked(body: suspend () -> T): T {
        checkAppAccess()
        return body().also { checkAppAccess() }
    }

    private fun target(packageName: String?) {
        if (packageName != null) appAccess.current().denial(packageName)?.let { throw it }
    }

    override suspend fun snapshot() = observed(inner::snapshot)
    override suspend fun peek() = observed(inner::peek)
    override suspend fun screenshotPng() = checked { inner.screenshotPng() }
    override suspend fun readVisibleText() = checked { inner.readVisibleText() }
    override suspend fun frameGrid() = checked { inner.frameGrid() }
    override suspend fun skipScan(thorough: Boolean, ids: List<String>) = checked { inner.skipScan(thorough, ids) }
    override val splashMemory get() = inner.splashMemory
    override suspend fun pageContent(cap: Int) = checked { inner.pageContent(cap) }
    override suspend fun clickSkip(key: Int) = checked { inner.clickSkip(key) }
    override suspend fun tapSkip(x: Int, y: Int) = checked { inner.tapSkip(x, y) }
    override fun uiChanges() = inner.uiChanges()
    override suspend fun isProtected() = checked { inner.isProtected() }
    override suspend fun checkScreen() = checked { inner.checkScreen() }

    override suspend fun tapRef(ref: String, snapshotId: String) = checked { inner.tapRef(ref, snapshotId) }
    override suspend fun tapXY(x: Int, y: Int) = checked { inner.tapXY(x, y) }
    override suspend fun doubleTapRef(ref: String, snapshotId: String) = checked { inner.doubleTapRef(ref, snapshotId) }
    override suspend fun doubleTapXY(x: Int, y: Int) = checked { inner.doubleTapXY(x, y) }
    override suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long) = checked { inner.longPressRef(ref, snapshotId, holdMs) }
    override suspend fun longPressXY(x: Int, y: Int, holdMs: Long) = checked { inner.longPressXY(x, y, holdMs) }
    override suspend fun typeText(ref: String?, snapshotId: String?, text: String) = checked { inner.typeText(ref, snapshotId, text) }
    override suspend fun clearText(ref: String?, snapshotId: String?) = checked { inner.clearText(ref, snapshotId) }
    override suspend fun typeAt(x: Int, y: Int, text: String) = checked { inner.typeAt(x, y, text) }
    override suspend fun clearAt(x: Int, y: Int) = checked { inner.clearAt(x, y) }
    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean) = checked { inner.scroll(ref, snapshotId, down) }
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = checked { inner.swipe(x1, y1, x2, y2, durationMs) }
    override suspend fun idleScroll(fraction: Double) = checked { inner.idleScroll(fraction) }
    override suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long) = checked { inner.gesture(paths, durationMs) }
    override suspend fun back() = checked { inner.back() }
    override suspend fun pressKey(keyCode: Int) = checked { inner.pressKey(keyCode) }
    override suspend fun setWheel(ref: String, snapshotId: String, value: String) = checked { inner.setWheel(ref, snapshotId, value) }

    override suspend fun waitStable(timeoutMs: Long) = checked { inner.waitStable(timeoutMs) }
    override suspend fun awaitChange(timeoutMs: Long) = checked { inner.awaitChange(timeoutMs) }
    override suspend fun waitFor(condition: String, value: String?, timeoutMs: Long) = checked { inner.waitFor(condition, value, timeoutMs) }
    override suspend fun nextEvent(kind: String, packageName: String?, timeoutMs: Long) = checked { inner.nextEvent(kind, packageName, timeoutMs) }
    override suspend fun watchEvents(kind: String, packageName: String?, durationMs: Long, maxEvents: Int) = checked { inner.watchEvents(kind, packageName, durationMs, maxEvents) }

    // Going to another app is how a blocked one is left, so only where it goes counts.
    override suspend fun openApp(packageName: String, cold: Boolean) = target(packageName).let { inner.openApp(packageName, cold) }
    override suspend fun openAppCopy(packageName: String, userId: Int, cold: Boolean) = target(packageName).let { inner.openAppCopy(packageName, userId, cold) }
    override suspend fun awaitAppFree(packageName: String, userId: Int?, timeoutMs: Long) = target(packageName).let { inner.awaitAppFree(packageName, userId, timeoutMs) }
    override suspend fun openLink(action: String?, uri: String?, packageName: String?) = target(packageName).let { inner.openLink(action, uri, packageName) }
    override suspend fun shareText(packageName: String, text: String) = target(packageName).let { inner.shareText(packageName, text) }
    override val canShareAudio get() = inner.canShareAudio
    override suspend fun shareAudio(packageName: String, path: String, text: String?) = target(packageName).let { inner.shareAudio(packageName, path, text) }
    override val canShareImage get() = inner.canShareImage
    override suspend fun shareImage(packageName: String, path: String, text: String?) = target(packageName).let { inner.shareImage(packageName, path, text) }
    override val canShareVideo get() = inner.canShareVideo
    override suspend fun shareVideo(packageName: String, path: String, text: String?) = target(packageName).let { inner.shareVideo(packageName, path, text) }
    override suspend fun takeUserApp() = checked { inner.takeUserApp() }
    override suspend fun presentToUser() = inner.presentToUser()

    // These do not touch what is on the screen.
    override suspend fun systemAction(action: SystemAction) = inner.systemAction(action)
    override suspend fun bulkCalendarInsert(events: List<SystemAction.AddCalendarEvent>) = inner.bulkCalendarInsert(events)
    override suspend fun systemCommand(command: String) = inner.systemCommand(command)
    override suspend fun listApps() = inner.listApps()
    override suspend fun otherProfiles() = inner.otherProfiles()
    override suspend fun appCopies() = inner.appCopies()
    override val afterTask get() = inner.afterTask

    companion object {
        const val RETRY_MS: Long = 100
        const val CHECK_TTL_MS: Long = 1_000
    }
}
