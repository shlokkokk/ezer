package com.shlok.ezer.core.engine.record

import com.shlok.ezer.core.device.access.AppAccessPolicy
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.AppCopy
import com.shlok.ezer.core.screen.uistate.AppWait
import com.shlok.ezer.core.screen.uistate.ScreenCheck
import com.shlok.ezer.core.screen.uistate.ScreenEvent
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.SkipScan
import com.shlok.ezer.core.screen.uistate.SystemAction
import com.shlok.ezer.core.screen.uistate.SystemActionResult
import com.shlok.ezer.core.screen.uistate.SystemCommandResult
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import com.shlok.ezer.core.screen.uistate.WheelOutcome
import com.shlok.ezer.core.screen.visual.FrameGrid
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** One question to the phone and its answer. The engine also looks at the screen outside of tools, so tool results alone do not replay a phone. */
interface PortEdge {
    /** [read] and [write] are null for an answer that is not kept. A replay then fails when it is needed. */
    suspend fun <T> call(port: String, name: String, args: JsonObject, write: ((T) -> JsonElement)?, read: ((JsonElement) -> T)?, run: suspend () -> T): T
}

/** The same screen, with every use of it going through [tape]. */
fun ScreenPort.through(tape: RunTape, label: String = "phone"): ScreenPort = ScreenTape(this, tape.ports, label)

/** A replay needs no phone: this one answers nothing itself. */
fun screenOf(replay: RunReplay, label: String = "phone"): ScreenPort = NoScreen.through(replay, label)

private class ScreenTape(private val inner: ScreenPort, private val edge: PortEdge, private val label: String) : ScreenPort by inner {
    private suspend fun <T> kept(name: String, args: JsonObject, write: (T) -> JsonElement, read: (JsonElement) -> T, run: suspend () -> T): T =
        edge.call(label, name, args, write, read, run)

    private suspend fun <T> passed(name: String, run: suspend () -> T): T = edge.call(label, name, args(), null, null, run)

    private suspend fun act(name: String, vararg args: Pair<String, Any?>, run: suspend () -> ActionResult) =
        kept(name, args(*args), PhoneJson::action, PhoneJson::action, run)

    private suspend fun yes(name: String, vararg args: Pair<String, Any?>, run: suspend () -> Boolean) =
        kept(name, args(*args), ::JsonPrimitive, { it.jsonPrimitive.booleanOrNull == true }, run)

    private suspend fun <T : Any> maybe(name: String, args: JsonObject, write: (T) -> JsonElement, read: (JsonElement) -> T, run: suspend () -> T?): T? =
        kept(name, args, { it?.let(write) ?: JsonNull }, { if (it is JsonNull) null else read(it) }, run)

    private fun args(vararg args: Pair<String, Any?>) = JsonObject(args.filter { it.second != null }.associate { (k, v) ->
        k to when (v) {
            is Boolean -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is JsonElement -> v
            else -> JsonPrimitive(v.toString())
        }
    })

    override suspend fun checkAppAccess() = kept("checkAppAccess", args(), { JsonNull }, { }) { inner.checkAppAccess() }
    override suspend fun snapshot(): ScreenSnapshot = kept("snapshot", args(), PhoneJson::snapshot, PhoneJson::snapshot) { inner.snapshot() }
    override suspend fun peek(): ScreenSnapshot = kept("peek", args(), PhoneJson::snapshot, PhoneJson::snapshot) { inner.peek() }
    override suspend fun screenshotPng(): ByteArray? =
        maybe("screenshotPng", args(), Pictures::mark, { Pictures.standIn(it.jsonObject) }) { inner.screenshotPng() }

    override suspend fun readVisibleText(): List<VisibleTextLine>? = maybe("readVisibleText", args(), { lines ->
        JsonArray(lines.map { l ->
            buildJsonObject { put("text", l.text); put("bounds", JsonArray(l.bounds.map(::JsonPrimitive))); l.confidence?.let { put("confidence", it) } }
        })
    }, { json ->
        json.jsonArray.map { it.jsonObject }.map { o ->
            VisibleTextLine(o.str("text").orEmpty(), o["bounds"]!!.jsonArray.map { it.jsonPrimitive.int }, o["confidence"]?.jsonPrimitive?.content?.toFloat())
        }
    }) { inner.readVisibleText() }

    override suspend fun tapRef(ref: String, snapshotId: String) = act("tapRef", "ref" to ref, "snapshotId" to snapshotId) { inner.tapRef(ref, snapshotId) }
    override suspend fun tapXY(x: Int, y: Int) = act("tapXY", "x" to x, "y" to y) { inner.tapXY(x, y) }
    override suspend fun doubleTapRef(ref: String, snapshotId: String) =
        act("doubleTapRef", "ref" to ref, "snapshotId" to snapshotId) { inner.doubleTapRef(ref, snapshotId) }
    override suspend fun doubleTapXY(x: Int, y: Int) = act("doubleTapXY", "x" to x, "y" to y) { inner.doubleTapXY(x, y) }
    override suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long) =
        act("longPressRef", "ref" to ref, "snapshotId" to snapshotId, "holdMs" to holdMs) { inner.longPressRef(ref, snapshotId, holdMs) }
    override suspend fun longPressXY(x: Int, y: Int, holdMs: Long) = act("longPressXY", "x" to x, "y" to y, "holdMs" to holdMs) { inner.longPressXY(x, y, holdMs) }
    override suspend fun typeText(ref: String?, snapshotId: String?, text: String) =
        act("typeText", "ref" to ref, "snapshotId" to snapshotId, "text" to text) { inner.typeText(ref, snapshotId, text) }
    override suspend fun clearText(ref: String?, snapshotId: String?) = act("clearText", "ref" to ref, "snapshotId" to snapshotId) { inner.clearText(ref, snapshotId) }
    override suspend fun typeAt(x: Int, y: Int, text: String) = act("typeAt", "x" to x, "y" to y, "text" to text) { inner.typeAt(x, y, text) }
    override suspend fun clearAt(x: Int, y: Int) = act("clearAt", "x" to x, "y" to y) { inner.clearAt(x, y) }
    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean) =
        act("scroll", "ref" to ref, "snapshotId" to snapshotId, "down" to down) { inner.scroll(ref, snapshotId, down) }
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) =
        act("swipe", "x1" to x1, "y1" to y1, "x2" to x2, "y2" to y2, "durationMs" to durationMs) { inner.swipe(x1, y1, x2, y2, durationMs) }
    override suspend fun idleScroll(fraction: Double) = yes("idleScroll", "fraction" to fraction) { inner.idleScroll(fraction) }
    override suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long) =
        act("gesture", "paths" to JsonArray(paths.map { p -> JsonArray(p.map { (x, y) -> JsonArray(listOf(JsonPrimitive(x), JsonPrimitive(y))) }) }),
            "durationMs" to durationMs) { inner.gesture(paths, durationMs) }
    override suspend fun back() = act("back") { inner.back() }
    override suspend fun pressKey(keyCode: Int) = act("pressKey", "keyCode" to keyCode) { inner.pressKey(keyCode) }
    override suspend fun openApp(packageName: String, cold: Boolean) = act("openApp", "packageName" to packageName, "cold" to cold) { inner.openApp(packageName, cold) }
    override suspend fun openAppCopy(packageName: String, userId: Int, cold: Boolean) =
        act("openAppCopy", "packageName" to packageName, "userId" to userId, "cold" to cold) { inner.openAppCopy(packageName, userId, cold) }
    override suspend fun awaitAppFree(packageName: String, userId: Int?, timeoutMs: Long): AppWait =
        kept("awaitAppFree", args("packageName" to packageName, "userId" to userId, "timeoutMs" to timeoutMs), { JsonPrimitive(it.name) },
            { enumValueOf<AppWait>(it.jsonPrimitive.content) }) { inner.awaitAppFree(packageName, userId, timeoutMs) }
    override suspend fun openLink(action: String?, uri: String?, packageName: String?) =
        act("openLink", "action" to action, "uri" to uri, "packageName" to packageName) { inner.openLink(action, uri, packageName) }
    override suspend fun shareText(packageName: String, text: String) = act("shareText", "packageName" to packageName, "text" to text) { inner.shareText(packageName, text) }
    override suspend fun shareAudio(packageName: String, path: String, text: String?) =
        act("shareAudio", "packageName" to packageName, "path" to path, "text" to text) { inner.shareAudio(packageName, path, text) }
    override suspend fun shareImage(packageName: String, path: String, text: String?) =
        act("shareImage", "packageName" to packageName, "path" to path, "text" to text) { inner.shareImage(packageName, path, text) }
    override suspend fun shareVideo(packageName: String, path: String, text: String?) =
        act("shareVideo", "packageName" to packageName, "path" to path, "text" to text) { inner.shareVideo(packageName, path, text) }
    override suspend fun setWheel(ref: String, snapshotId: String, value: String): WheelOutcome =
        kept("setWheel", args("ref" to ref, "snapshotId" to snapshotId, "value" to value), { w ->
            args("reached" to w.reached, "value" to w.value, "from" to w.from, "attempts" to w.attempts, "method" to w.method, "error" to w.error, "hint" to w.hint)
        }, { json ->
            json.jsonObject.let { o ->
                WheelOutcome(o.bool("reached") == true, o.str("value"), o.str("from"), o.int("attempts") ?: 0, o.str("method").orEmpty(), o.str("error"), o.str("hint"))
            }
        }) { inner.setWheel(ref, snapshotId, value) }
    override suspend fun waitStable(timeoutMs: Long) = yes("waitStable", "timeoutMs" to timeoutMs) { inner.waitStable(timeoutMs) }
    override suspend fun awaitChange(timeoutMs: Long) = yes("awaitChange", "timeoutMs" to timeoutMs) { inner.awaitChange(timeoutMs) }
    override suspend fun waitFor(condition: String, value: String?, timeoutMs: Long) =
        yes("waitFor", "condition" to condition, "value" to value, "timeoutMs" to timeoutMs) { inner.waitFor(condition, value, timeoutMs) }
    override suspend fun systemCommand(command: String): SystemCommandResult? =
        maybe("systemCommand", args("command" to command), { args("exitCode" to it.exitCode, "output" to it.output) },
            { json -> json.jsonObject.let { SystemCommandResult(it.int("exitCode") ?: 0, it.str("output").orEmpty()) } }) { inner.systemCommand(command) }
    override suspend fun listApps(): List<Pair<String, String>> =
        kept("listApps", args(), { apps -> JsonArray(apps.map { (id, name) -> args("packageName" to id, "app" to name) }) },
            { json -> json.jsonArray.map { it.jsonObject }.map { it.str("packageName").orEmpty() to it.str("app").orEmpty() } }) { inner.listApps() }
    override suspend fun otherProfiles(): Map<String, List<String>> =
        kept("otherProfiles", args(), { m -> JsonObject(m.mapValues { (_, v) -> JsonArray(v.map(::JsonPrimitive)) }) },
            { json -> json.jsonObject.mapValues { (_, v) -> v.jsonArray.map { it.jsonPrimitive.content } } }) { inner.otherProfiles() }
    override suspend fun appCopies(): List<AppCopy> =
        kept("appCopies", args(), { l -> JsonArray(l.map { args("packageName" to it.packageName, "userId" to it.userId, "username" to it.userName) }) },
            { json -> json.jsonArray.map { it.jsonObject }.map { AppCopy(it.str("packageName").orEmpty(), it.int("userId") ?: 0, it.str("username").orEmpty()) } }) {
            inner.appCopies()
        }
    override suspend fun takeUserApp() = act("takeUserApp") { inner.takeUserApp() }
    override suspend fun presentToUser() = act("presentToUser") { inner.presentToUser() }
    override suspend fun checkScreen(): ScreenCheck? = maybe("checkScreen", args(), PhoneJson::check, PhoneJson::check) { inner.checkScreen() }
    override suspend fun isProtected() = yes("isProtected") { inner.isProtected() }
    override suspend fun pageContent(cap: Int): Int? =
        maybe("pageContent", args("cap" to cap), { JsonPrimitive(it) }, { it.jsonPrimitive.int }) { inner.pageContent(cap) }
    override suspend fun clickSkip(key: Int) = yes("clickSkip", "key" to key) { inner.clickSkip(key) }
    override suspend fun tapSkip(x: Int, y: Int) = yes("tapSkip", "x" to x, "y" to y) { inner.tapSkip(x, y) }

    // Not kept. An empty answer is, because most phones and all fakes give one.
    override suspend fun skipScan(thorough: Boolean, ids: List<String>): SkipScan? = nothing("skipScan") { inner.skipScan(thorough, ids) }
    override suspend fun nextEvent(kind: String, packageName: String?, timeoutMs: Long): ScreenEvent? = nothing("nextEvent") { inner.nextEvent(kind, packageName, timeoutMs) }
    override suspend fun frameGrid(): FrameGrid? = nothing("frameGrid") { inner.frameGrid() }
    override suspend fun watchEvents(kind: String, packageName: String?, durationMs: Long, maxEvents: Int): List<ScreenEvent> =
        passed("watchEvents") { inner.watchEvents(kind, packageName, durationMs, maxEvents) }
    override suspend fun systemAction(action: SystemAction): SystemActionResult = passed("systemAction") { inner.systemAction(action) }
    override suspend fun bulkCalendarInsert(events: List<SystemAction.AddCalendarEvent>): SystemActionResult =
        passed("bulkCalendarInsert") { inner.bulkCalendarInsert(events) }

    private suspend fun <T : Any> nothing(name: String, run: suspend () -> T?): T? =
        maybe(name, args(), { buildJsonObject { put("notKept", true) } }, { throw ReplayMismatch("The phone answered $name, and that answer is not kept in recordings") }, run)
}

private object NoScreen : ScreenPort {
    private fun none(): Nothing = throw ReplayMismatch("There is no phone in a replay")

    override val appAccess get() = AppAccessPolicy.ALLOW
    override suspend fun snapshot() = none()
    override suspend fun screenshotPng() = none()
    override suspend fun tapRef(ref: String, snapshotId: String) = none()
    override suspend fun tapXY(x: Int, y: Int) = none()
    override suspend fun typeText(ref: String?, snapshotId: String?, text: String) = none()
    override suspend fun clearText(ref: String?, snapshotId: String?) = none()
    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean) = none()
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = none()
    override suspend fun back() = none()
    override suspend fun pressKey(keyCode: Int) = none()
    override suspend fun openApp(packageName: String, cold: Boolean) = none()
    override suspend fun waitStable(timeoutMs: Long) = none()
    override suspend fun listApps() = none()
}
