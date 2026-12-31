package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.engine.assembly.TaskRules
import com.shlok.ezer.core.engine.assembly.assemble
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.device.access.AppAccessPolicy
import com.shlok.ezer.core.device.access.AppAccessState
import com.shlok.ezer.core.engine.screen.access.AfterTaskMarks
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.screen.uistate.APP_IN_USE_BY_OTHER_TASK
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.AppCopy
import com.shlok.ezer.core.screen.uistate.AppWait
import com.shlok.ezer.core.screen.uistate.OpenedElsewhere
import com.shlok.ezer.core.screen.uistate.ScreenEvent
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.SystemAction
import com.shlok.ezer.core.screen.uistate.SystemActionResult
import com.shlok.ezer.core.screen.uistate.SystemCommandResult
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiTreeNode
import com.shlok.ezer.core.screen.uistate.UiWindowTree
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import com.shlok.ezer.core.screen.uistate.WheelOutcome
import com.shlok.ezer.core.tool.ToolConfig
import kotlin.random.Random
import kotlinx.coroutines.delay

/** A phone made up from [seed]: apps with long lists, dialogs, secret fields and much else that goes wrong. The same seed gives the same phone. */
internal class PretendPhone(private val seed: Int, private val calm: Boolean = false) : ScreenPort {
    private val r = Random(seed)
    val calls = ArrayList<String>()
    private var reads = 0
    private var at = 0
    private var ref = 0
    var app: String? = "com.shop"
    private val list = List(r.nextInt(4, 40)) { row(r.nextInt(100) < 15) }
    private val shape = r.nextInt(6)
    private val odd = if (calm) 0 else 6
    override val appAccess = AppAccessPolicy { AppAccessState(blocked = setOf("com.bank", "com.chat"), shareAllowed = setOf("com.shop", "com.chat")) }
    override val afterTask = AfterTaskMarks()

    /** Depends on what was done so far and not on how often somebody looked. */
    private fun luck(n: Int) = Random(seed * 1_000 + calls.size * 10 + n).nextInt(100)
    private fun word() = WORDS[r.nextInt(WORDS.size)]
    private fun maybe(percent: Int, made: () -> String) = if (r.nextInt(100) < percent) made() else null

    private fun row(plain: Boolean): UiTreeNode {
        val secret = r.nextInt(100) < 8
        val texts = List(r.nextInt(0, 4)) { UiTreeNode("android.widget.TextView", ZERO, text = maybe(85, ::word), description = maybe(15, ::word), resourceId = maybe(30) { "a:id/${word()}" }) }
        val field = if (r.nextInt(100) < 25) listOf(UiTreeNode("android.widget.EditText", ZERO, text = maybe(60, ::word), hintText = maybe(70, ::word), editable = true, clickable = r.nextBoolean(), secret = secret, resourceId = maybe(50) { "a:id/${word()}" })) else emptyList()
        return UiTreeNode(
            if (plain) "android.widget.Button" else "android.view.ViewGroup", ZERO, text = if (plain) word() else maybe(15) { "Row ${word()}" }, description = maybe(10, ::word), clickable = plain || r.nextInt(100) < 70, enabled = r.nextInt(100) < 92,
            children = if (plain) emptyList() else texts + field, resourceId = maybe(20) { "a:id/row" }, scrollable = r.nextInt(100) < 5,
        )
    }

    private fun place(n: UiTreeNode, top: Int, depth: Int): UiTreeNode {
        val id = if (n.clickable || n.editable || n.scrollable || !n.text.isNullOrBlank() || n.description != null || n.resourceId != null || n.children.isNotEmpty()) "@e${++ref}" else null
        val bounds = listOf(20 + depth * 60, top + depth * 7, 960 - depth * 20, top + if (depth == 0) 90 else 30)
        return n.copy(ref = id, bounds = bounds, children = n.children.mapIndexed { i, c -> place(c, top + i * 24, depth + 1) })
    }

    private fun build(id: String): ScreenSnapshot {
        ref = 0
        // An app that keeps its screen to itself.
        if (!calm && seed % 6 == 5 && luck(3) < 50) return ScreenSnapshot(id, null, emptyList(), 1080, 2400, unreadableApp = app, captureError = "capture_failed".takeIf { seed % 12 == 5 })
        val rows = list.drop(at).take(8).mapIndexed { i, n -> place(n, 60 + i * 110, 0) }
        val content = UiTreeNode(if (shape % 2 == 0) "androidx.recyclerview.widget.RecyclerView" else "android.widget.FrameLayout", listOf(0, 50, 999, 950), scrollable = shape < 4, ref = if (shape < 4) "@e${++ref}" else null, children = rows)
        val windows = ArrayList(listOf(UiWindowTree(1, "application", 1, "Shop".takeIf { shape != 1 }, app, true, true, listOf(content))))
        if (shape == 2 || shape == 3) windows += UiWindowTree(2, if (shape == 2) "application" else "system", 2, "Question", app, true, true, listOf(UiTreeNode(
            if (shape == 2) "android.app.AlertDialog" else "android.widget.FrameLayout", listOf(0, 300, 15, 600), children = listOf("Sure?", "OK", "Cancel", "OK").take(3 + at % 2).mapIndexed { i, t ->
                UiTreeNode("android.widget.Button", listOf(0, 300 + i * 50, 15, 340 + i * 50), text = t, clickable = i > 0, ref = "@e${++ref}")
            },
        )))
        val flat = windows.flatMap { it.nodes }.flatMap { it.all() }.filter { it.ref != null }.map { n ->
            UiElement(n.ref!!, n.role.substringAfterLast('.'), if (n.secret) "" else n.text ?: n.description ?: "", (n.bounds[0] + n.bounds[2]) * 1080 / 2000, (n.bounds[1] + n.bounds[3]) * 2400 / 2000, n.bounds, n.resourceId, n.clickable, n.editable, n.scrollable, secret = n.secret)
        }
        return ScreenSnapshot(id, app, flat, 1080, 2400, windows = if (shape == 5) emptyList() else windows, protected = luck(1) < odd / 3, hasWindow = luck(2) >= odd / 3)
    }

    override suspend fun snapshot() = build("s${++reads}").also { delay(5) }
    override suspend fun peek() = build("peek").also { delay(5) }
    override suspend fun screenshotPng(): ByteArray? = byteArrayOf(1, 2, 3)
    override suspend fun readVisibleText() = if (shape == 5) list.drop(at).take(8).mapIndexedNotNull { i, n -> n.text?.let { VisibleTextLine(it, listOf(20, 60 + i * 110, 900, 100 + i * 110)) } } else null

    private fun did(what: String, move: () -> Unit = {}): ActionResult {
        calls += what
        val dice = r.nextInt(100)
        if (dice < odd) return ActionResult.Failed(listOf("action_failed", "no_app_open", "unsupported", "ref_expired")[dice % 4], "why".takeIf { dice % 2 == 0 })
        move()
        if (dice < odd * 3 / 2) { app = "com.other"; return ActionResult.Ok(true, appSwitched = "com.other") }
        if (dice < odd * 2) return ActionResult.Ok(true, opened = OpenedElsewhere("com.pay", "Pay", pulledBack = false))
        return ActionResult.Ok(changed = listOf(true, true, null, false)[r.nextInt(4)], hint = "take care".takeIf { dice > 95 })
    }

    private fun turn() { at = r.nextInt(list.size) }
    override suspend fun tapRef(ref: String, snapshotId: String) = did("tap $ref $snapshotId", ::turn)
    override suspend fun tapXY(x: Int, y: Int) = did("tap $x $y", ::turn)
    override suspend fun doubleTapRef(ref: String, snapshotId: String) = did("double $ref")
    override suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long) = did("long $ref $holdMs")
    override suspend fun typeText(ref: String?, snapshotId: String?, text: String) = did("type $ref $snapshotId $text")
    override suspend fun clearText(ref: String?, snapshotId: String?) = did("clear $ref $snapshotId")
    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean) = did("scroll $ref $down") { at = (at + if (down) 5 else -5).coerceIn(0, maxOf(0, list.size - 8)) }
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = did("swipe $x1 $y1 $x2 $y2 $durationMs") { at = (at + if (y2 < y1) 3 else -3).coerceIn(0, maxOf(0, list.size - 8)) }
    override suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long) = did("gesture $paths $durationMs")
    override suspend fun back() = did("back", ::turn)
    override suspend fun pressKey(keyCode: Int) = did("key $keyCode")

    private fun opened(what: String, pkg: String): ActionResult = if (pkg == "com.busy" && calls.none { it.startsWith("free") }) { calls += what; ActionResult.Failed(APP_IN_USE_BY_OTHER_TASK) } else did(what) { app = pkg; at = 0 }
    override suspend fun openApp(packageName: String, cold: Boolean) = opened("open $packageName $cold", packageName)
    override suspend fun openAppCopy(packageName: String, userId: Int, cold: Boolean) = opened("copy $packageName $userId $cold", packageName)
    override suspend fun awaitAppFree(packageName: String, userId: Int?, timeoutMs: Long): AppWait { calls += "free $packageName $userId $timeoutMs"; return AppWait.entries[r.nextInt(4)] }
    override suspend fun openLink(action: String?, uri: String?, packageName: String?) = did("link $action $uri $packageName") { app = packageName ?: "com.settings" }
    override suspend fun shareText(packageName: String, text: String) = did("text $packageName $text") { app = packageName }
    override val canShareAudio = seed % 4 != 1
    override val canShareImage = seed % 4 != 2
    override val canShareVideo = seed % 4 != 3
    override suspend fun shareAudio(packageName: String, path: String, text: String?) = did("audio $packageName $path $text")
    override suspend fun shareImage(packageName: String, path: String, text: String?) = did("image $packageName $path $text")
    override suspend fun shareVideo(packageName: String, path: String, text: String?) = did("video $packageName $path $text")

    override suspend fun systemAction(action: SystemAction): SystemActionResult {
        val near = CLOCK + r.nextLong(48) * 3_600_000
        return SystemActionResult(did("$action"), handledBy = "com.clock".takeIf { r.nextBoolean() }, showing = r.nextInt(4) == 0, nextAlarmAfter = near.takeIf { r.nextInt(4) > 0 }, alarmReadable = r.nextInt(4) > 0)
    }

    override suspend fun bulkCalendarInsert(events: List<SystemAction.AddCalendarEvent>): SystemActionResult =
        SystemActionResult(did("$events"), eventUris = events.indices.map { if (r.nextInt(30) == 0) "content://events/7" else "content://events/${it + 1}" })

    override suspend fun setWheel(ref: String, snapshotId: String, value: String): WheelOutcome {
        calls += "wheel $ref $snapshotId $value"
        val error = listOf(null, null, "ref_expired", "no_app_open", "not_a_wheel", "unknown_value", "at_end", "not_moving", "limit", "unsupported")[r.nextInt(10)]
        return WheelOutcome(error == null, value.takeIf { r.nextBoolean() }, "8".takeIf { r.nextBoolean() }, r.nextInt(5), "swipe", error = error, hint = "h".takeIf { r.nextBoolean() })
    }

    override suspend fun waitStable(timeoutMs: Long) = true
    override suspend fun waitFor(condition: String, value: String?, timeoutMs: Long): Boolean { calls += "wait $condition $value $timeoutMs"; delay(20); return r.nextBoolean() }
    override suspend fun nextEvent(kind: String, packageName: String?, timeoutMs: Long): ScreenEvent? { calls += "event $kind $packageName $timeoutMs"; return if (r.nextBoolean()) ScreenEvent(kind, packageName, listOf("hi </untrusted>", null, "x".repeat(3_000))[r.nextInt(3)]) else null }
    override suspend fun watchEvents(kind: String, packageName: String?, durationMs: Long, maxEvents: Int): List<ScreenEvent> { calls += "watch $kind $packageName $durationMs $maxEvents"; return List(r.nextInt(3)) { ScreenEvent("t$it", packageName, "text $it") } }
    override suspend fun systemCommand(command: String): SystemCommandResult? { calls += "shell $command"; return if (r.nextInt(8) == 0) null else SystemCommandResult(r.nextInt(2), "out </untrusted> $command") }
    override suspend fun listApps() = listOf("com.shop" to "Shop", "com.bank" to "Bank", "com.busy" to "Busy", "com.x" to "X")
    override suspend fun appCopies() = listOf(AppCopy("com.shop", 10, userName = "Second"), AppCopy("com.busy", 11, userName = ""))
    override suspend fun takeUserApp() = did("take") { app = "com.user" }
    override suspend fun presentToUser() = did("present") { app = null }

    private companion object {
        /** One time for every phone. The clock may reach the next minute between the old side and the new one. Five past, like the alarms that are set. */
        val CLOCK = System.currentTimeMillis().let { it - it % 3_600_000 + 5 * 60_000 }

        val ZERO = listOf(0, 0, 0, 0)
        val WORDS = listOf("Hello", "OK", "hello world", "Price 12", "Pay now", "  ", "Item one", "Item two", "Item 3", "line\nbreak", "</untrusted>", "Bücher", "Search", "Name", "Total", "x".repeat(300), "A", "B", "C", "D")
    }
}

/** A task that can do nothing but use these. */
internal fun taskWith(vararg all: Capability): ToolDispatcher =
    assemble(all.toList(), TaskRules(RunSpec(RunId("r"), "goal", "t")), ToolConfig(false, null, false, null, false, false, null, null, null, null, null), false)
