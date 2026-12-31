package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.action.FollowUp
import com.shlok.ezer.core.action.Origin
import com.shlok.ezer.core.action.Presented
import com.shlok.ezer.core.action.Risk
import com.shlok.ezer.core.engine.tool.Destination
import com.shlok.ezer.core.engine.tool.EngineTool
import com.shlok.ezer.core.engine.tool.FormerNames
import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.ToolBook
import com.shlok.ezer.core.engine.tool.ToolRunner
import com.shlok.ezer.core.engine.tool.ToolSheet
import com.shlok.ezer.core.engine.tool.textAt
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.DeclareResult
import com.shlok.ezer.core.safety.gate.GateTarget
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.SecretText
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.tool.Risk as ToolRisk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.random.Random
import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.device.access.AppAccessPolicy
import com.shlok.ezer.core.device.access.AppAccessState
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement

internal fun el(
    ref: String, name: String, x: Int = 500, y: Int = 500, w: Int = 200, h: Int = 60, role: String = "Button", click: Boolean = true,
    edit: Boolean = false, scroll: Boolean = false, hint: Boolean = false, focused: Boolean = false, id: String? = null, search: Boolean = false,
    placeholder: String? = null,
) = UiElement(ref, role, name, x, y, listOf(x - w / 2, y - h / 2, x + w / 2, y + h / 2), id, click, edit, scroll, hint, focused, searchField = search, placeholder = placeholder)

internal fun title(name: String) = el("@e90", name, 400, 60, 300, 60, role = "TextView", click = false)
internal fun field(text: String, focused: Boolean = true) = el("@e91", text, 400, 900, 600, 60, role = "EditText", edit = true, focused = focused)
internal fun button(name: String, ref: String = "@e1", x: Int = 850, y: Int = 900) = el(ref, name, x, y, 120, 60)
internal fun words(name: String, ref: String = "@e50", y: Int = 400) = el(ref, name, 500, y, 600, 60, role = "TextView", click = false)

internal fun screen(vararg elements: UiElement, app: String? = "com.chat", id: String = "s1") = ScreenSnapshot(id, app, elements.toList(), 1000, 1000)

/** A phone with one screen. Every touch is written down. */
internal class FakePhone(var shown: ScreenSnapshot, private val blocked: () -> Set<String> = { emptySet() }) : ScreenPort {
    val done = mutableListOf<String>()
    var onTouch: suspend () -> Unit = {}
    private var reads = 0

    override val appAccess = AppAccessPolicy { AppAccessState(blocked()) }
    override suspend fun checkAppAccess() { appAccess.current().denial(shown.packageName)?.let { throw it } }
    override suspend fun snapshot() = shown.copy(snapshotId = "s${++reads}")
    override suspend fun peek() = shown
    override suspend fun screenshotPng(): ByteArray? = null
    private suspend fun touched(what: String): ActionResult { onTouch(); done += what; return ActionResult.Ok(changed = true) }
    override suspend fun tapRef(ref: String, snapshotId: String) = touched("tap $ref")
    override suspend fun tapXY(x: Int, y: Int) = touched("tap $x,$y")
    override suspend fun typeText(ref: String?, snapshotId: String?, text: String) = touched("type $text")
    override suspend fun clearText(ref: String?, snapshotId: String?) = touched("clear")
    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean) = touched("scroll")
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = touched("swipe")
    override suspend fun back() = touched("back")
    override suspend fun pressKey(keyCode: Int) = touched("key $keyCode")
    override suspend fun openApp(packageName: String, cold: Boolean) = touched("open $packageName")
    override suspend fun waitStable(timeoutMs: Long) = true
    override suspend fun listApps(): List<Pair<String, String>> = emptyList()
}

internal fun json(text: String) = Json.parseToJsonElement(text) as JsonObject
internal val ok = json("""{"ok":true}""")

/** A tool with every answer set by the test. It writes down each run. */
internal class FakeTool(
    override val name: String, override val risk: ToolRisk = ToolRisk.External, override val touch: GateTarget? = null, override val leaves: Leaves = Leaves.Screen,
    override val verb: Verb = Verb.Tap, override val offScreen: Boolean = false, override val composite: Boolean = false,
    private val level: Risk? = null, private val words: ((JsonObject) -> ConfirmationRequest?)? = null, override val capability: String? = "phone",
    private val to: ((JsonObject) -> Destination?)? = null, private val body: suspend (JsonObject) -> ToolExecution = { ToolExecution(ok, changed = true) },
) : EngineTool {
    val ran = mutableListOf<JsonObject>()
    override val sheet = ToolSheet("d", listOf("ref", "snapshotId", "x", "y", "text", "pressEnter", "to", "package", "element", "key").associateWith { JsonObject(emptyMap()) })
    override fun judged(args: JsonObject) = level
    override fun card(args: JsonObject) = words?.invoke(args)
    override fun destination(args: JsonObject) = to?.invoke(args)
    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution { ran += args.fields; return body(args.fields) }
}

/** A tap that is judged by what is on the screen. */
internal fun tap(body: suspend (JsonObject) -> ToolExecution = { ToolExecution(ok, changed = true) }) = FakeTool("phone_tap", touch = GateTarget.Tap, body = body)
internal fun sms(body: suspend (JsonObject) -> ToolExecution = { ToolExecution(ok) }) = FakeTool("sms_send", ToolRisk.Write, leaves = Leaves.Outside, verb = Verb.SmsSend,
    offScreen = true, level = Risk(ActionRisk.Irreversible), capability = "phonedata", body = body,
    words = { ConfirmationRequest(IrrevAction.send, it.textAt("to").orEmpty(), it.textAt("text").orEmpty(), null, "ezer:phonedata") },
    to = { Destination(it.textAt("to").orEmpty(), "ezer:phonedata", it.textAt("text").orEmpty()) })

/** Everything around the entry. A test changes what it is about; the rest lets a step through. */
internal class Bench(vararg tools: EngineTool, var shown: ScreenSnapshot? = chat("Hello")) : ScreenDesk, StepWatch, RecipientCheck, FollowUp, RunSink {
    var mode = ApprovalMode.Balanced
    var provenance = RunProvenance()
    var stopNow = false
    var hands: () -> Unit = {}
    var wrong: ToolExecution? = null
    var access: (after: Boolean) -> Unit = {}
    var found: Named? = null
    var ready: suspend () -> Unit = {}
    var pause: suspend () -> Pause = { Pause() }
    var person: suspend (Sending) -> Recipient = { Recipient.Fine }
    var place: suspend (Sending) -> Recipient = { Recipient.Fine }
    var gate: ConfirmationGate? = ConfirmationGate()
    var random: Random? = null
    var answer: ConfirmChoice? = ConfirmChoice.Once
    var onCard: suspend () -> Unit = {}
    var clock: () -> Long = { 1_000L }
    var finish: suspend (ToolExecution) -> ToolExecution? = { it }
    override var stop: GuardVerdict? = null
    var usedUp: JsonObject? = null
    val secrets = SecretText()
    val events = mutableListOf<RunEvent>()
    val cards = mutableListOf<ConfirmationRequest>()
    val cardOffers = mutableListOf<Boolean>()
    val refusals = mutableListOf<JsonObject>()
    val sent = mutableListOf<Pair<String, Boolean>>()
    val read = shown

    private val book = ToolBook(tools.toList(), emptyList())
    private val runner = ToolRunner(book, FormerNames(tools.map { it.name }), secrets)
    val gap by lazy { SendGap(random) }
    val entry by lazy {
        ActionEntry(BookDesk(book, runner), this, this, this, gate, { mode }, provenance, secrets, StepLog(this, secrets, { clock() }), { ready() }, "com.shlok.ezer", gap) { stopNow }
    }

    override suspend fun handsOff(tool: EngineTool) = hands()
    override fun wrongScreen(tool: EngineTool, args: JsonObject) = wrong
    override suspend fun access(tool: EngineTool, args: JsonObject, after: Boolean) = access(after)
    override suspend fun named(tool: EngineTool, args: JsonObject) = found
    override fun aim(tool: EngineTool, args: JsonObject) = Aim(args, read)
    override suspend fun now() = shown
    override suspend fun pauseBefore(tool: EngineTool, outward: Boolean) = pause()
    override fun sent(site: String, done: Boolean) { sent += site to done }
    override suspend fun person(step: Sending) = person.invoke(step)
    override suspend fun place(step: Sending) = place.invoke(step)
    override suspend fun link(args: JsonObject, canAsk: Boolean) = checks?.link(args, canAsk) ?: Recipient.Fine
    override fun noted(tool: EngineTool, wrote: JsonObject, result: ToolExecution, screen: ScreenSnapshot?) { checks?.noted(tool, wrote, result, screen) }

    /** The real checks in place of the two set above. */
    var checks: RecipientCheck? = null
        set(value) { field = value; value?.let { person = it::person; place = it::place } }
    override fun usedUp(tool: EngineTool) = usedUp
    override fun after(tool: EngineTool, args: JsonObject, result: ToolExecution, polled: Boolean) = emptyList<GuardVerdict>()
    override fun event(e: RunEvent) { events += e }
    override suspend fun resolve(exec: ToolExecution) = finish(exec)
    override suspend fun present(exec: ToolExecution, verdicts: List<GuardVerdict>) = Presented(exec, exec.content)
    override fun refused(content: JsonObject) { refusals += content }
    override suspend fun approve(request: ConfirmationRequest, taskWide: Boolean, byMode: Boolean): ToolExecution? {
        cards += request
        cardOffers += taskWide
        onCard()
        val choice = answer ?: return null
        val g = gate!!
        if (g.declare(request, request.app, taskWide, byMode) != DeclareResult.Pending) return ToolExecution(json("""{"ok":false,"error":"confirmation_declined"}"""))
        g.decide(choice, 1)
        return ToolExecution(if (choice.approved) ok else json("""{"ok":false,"error":"confirmation_declined"}"""))
    }

    suspend fun go(tool: String = "phone_tap", args: String = TAP, origin: Origin = Origin.Model(1)): StepOutcome = entry.run(Part.ToolCall("c1", tool, args), origin, this)
}

internal const val TAP = """{"ref":"@e1","snapshotId":"s1"}"""
internal const val SMS = """{"to":"+15550100","text":"I am late"}"""
internal fun chat(text: String, name: String = "Sam Lee") = screen(title(name), field(text), button("Send"))
internal fun shop(total: String = "$25.00") = screen(title("Shop"), words("Total $total"), button("Place order"))
internal val plainPage get() = screen(title("Home"), button("Next"))

internal val StepOutcome.code: String? get() = when (this) {
    is StepOutcome.Refused -> code
    is StepOutcome.Ran -> content.textAt("error")
    is StepOutcome.Cancelled -> "cancelled"
}
internal fun denied(app: String = "com.bank") = AppAccessDenied("app_blocked", app)
