package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.agent.CoreSections
import com.shlok.ezer.core.assembly.CapabilityProvider
import com.shlok.ezer.core.assembly.RunAssembler
import com.shlok.ezer.core.general.GeneralGroup
import com.shlok.ezer.core.tool.NoSurfaces
import com.shlok.ezer.core.screen.uistate.Interfaces as OldInterfaces
import com.shlok.ezer.core.cap.web.FakeWebPort
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.IdleScroll
import com.shlok.ezer.core.screen.uistate.PageDialog
import com.shlok.ezer.core.screen.uistate.PlacePace
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.engine.screen.tools.ScreenTool
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.SubActions
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.execute
import com.shlok.ezer.core.workspace.WorkspacePathCheck
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random
import com.shlok.ezer.core.cap.web.CapturedResponse as OldResponse
import com.shlok.ezer.core.cap.web.EvalJs as OldEval
import com.shlok.ezer.core.cap.web.ExternalLink as OldLink
import com.shlok.ezer.core.cap.web.PagePacing as OldPacing
import com.shlok.ezer.core.cap.web.PageText as OldText
import com.shlok.ezer.core.cap.web.ReadQuality as OldQuality
import com.shlok.ezer.core.cap.web.ReadVerdict as OldVerdict
import com.shlok.ezer.core.cap.web.ScriptBridge as OldBridge
import com.shlok.ezer.core.cap.web.ScriptRun as OldRun
import com.shlok.ezer.core.cap.web.WebCapability as OldCapability
import com.shlok.ezer.core.cap.web.WebGroup as OldGroup
import com.shlok.ezer.core.cap.web.WebPort as OldPort

/** The old and the new browser tools side by side: the same calls to the same pretended browser. */
class WebToolsOldNewTest {
    /** A browser whose page script is a list of `ezer` calls. */
    private class ScriptedPort(val fake: FakeWebPort) : OldPort by fake {
        var steps: List<Pair<String, String>> = emptyList()
        var end: OldRun = OldRun.Done("\"end\"")
        val answers = ArrayList<String>()
        override suspend fun runScript(code: String, timeoutMs: Long, bridge: OldBridge): OldRun {
            fake.calls += "script $timeoutMs"
            for ((op, args) in steps) if (op == "log") bridge.log(args) else answers += "$op ${bridge.call(op, Json.parseToJsonElement(args).jsonObject)}"
            return end
        }
    }

    private class Side(new: Boolean, stable: Boolean, setUp: FakeWebPort.() -> Unit) {
        val fake = FakeWebPort().apply(setUp)
        val port = ScriptedPort(fake)
        val files: (String) -> WorkspacePathCheck = { if ("gone" in it) WorkspacePathCheck.NotFound else if ("link" in it) WorkspacePathCheck.Outside else WorkspacePathCheck.Ok }
        val task: ToolDispatcher = if (new) {
            dispatcher(WebCapability(FromOldPort(port), files, PagePacing.Off, { PlacePace.NORMAL }, null, ScreenTool.of(WEB_FAMILY)), stable)
        } else {
            oldDispatcher(OldCapability(port, files), stable)
        }
        var n = 0
        var refusal: ToolExecution? = null

        suspend fun call(name: String, args: String): String {
            val sub = SubActions { step -> refusal?.takeIf { step.name == "web_tap" } ?: task.execute(step) }
            val r = task.execute(Part.ToolCall("c${++n}", name, args), null, sub)
            return "$name $args\n  ${r.content}\n  record=${r.record} changed=${r.changed} place=${r.place} seen=${r.observations.map(::said)} notes=${port.answers}"
        }

        /** Without the time and the number it gets in the notes of the task. */
        private fun said(o: Observation) = o.copy(atMs = 0, id = 0).toString()

        suspend fun told() = task.evidence().let { "calls=${fake.calls}\nactions=${it.actions}\nseen=${it.fresh.map(::said)} ${it.userFacts} ${it.takeovers} ${it.protected} ${it.nothingRead}" }
    }

    private fun both(name: String, stable: Boolean = false, setUp: FakeWebPort.() -> Unit = {}, run: suspend Side.() -> List<String>) = runTest {
        val sides = listOf(false, true).map { Side(it, stable, setUp) }
        val (old, new) = sides.map { side -> side.run() to side.told() }
        old.first.zip(new.first).forEach { (a, b) -> same(name, a, b) }
        same(name, old.second, new.second)
    }

    private fun same(name: String, old: String, new: String) { if (old != new) assertEquals(name, known(old), known(new)) }

    /** What is meant to differ, see the notes of this part. The same text stands for both sides then. */
    private fun known(text: String): String = MEANT.fold(text) { t, (from, to) -> t.replace(from, to) }

    @Test fun theToolsPresentThemselvesTheSame() {
        fun shape(t: AgentTool) = "${t.name} ${t.verb} ${t.label} ${t.risk} ${t.capability} ${t.batchable} ${t.routable} ${t.offScreen} ${t.approvalRisk} ${t.concurrency} ${t.gateTarget} ${t.composite} ${t.boundedInside} ${t.entry} " +
            "${t.withScreens} ${t.yieldsToSteer} ${t.promptFile} ${t.showsScreenAfter} ${t.reportsEffect} ${t.logged} ${t.wideTarget} ${t.sandboxCallable} ${t.def.description} ${t.def.spec().parametersJsonSchema}"
        assertEquals(OldGroup.tools.map(::shape), (ScreenTool.of(WEB_FAMILY) + WEB_ONLY_TOOLS).map(::shape))
        val upload = """{"ref":"@e1","snapshotId":"w1","paths":["/workspace/a","/workspace/b",3]}"""
        fun ask(all: List<AgentTool>) = all.map { it.askFirst(Json.parseToJsonElement(upload).jsonObject) }
        val (before, now) = ask(OldGroup.tools).filterNotNull().single() to ask(ScreenTool.of(WEB_FAMILY) + WEB_ONLY_TOOLS).filterNotNull().single()
        // The files one on each line, where the old one showed the user a list in brackets.
        assertEquals("Upload file\n/workspace/a\n/workspace/b\n3", now.content)
        assertEquals(before.copy(content = ""), now.copy(content = ""))
    }

    private val calls: List<Pair<String, String>> = buildList {
        for (u in listOf("https://news.example.org/a?b=1#c", " https://a.example/ ", "http://10.0.0.1/", "example.com", "file:///a", "content://x/y", "javascript:alert(1)", "data:text/html,x", "about:blank", "blob:x", "", "  ", "https://", "intent://x#Intent;package=com.example.app;end",
            "market://details?id=com.example.app", "tel:123", "ftp://a.example/", "x".repeat(4001))) {
            add("web_navigate" to """{"url":"$u"}"""); add("web_read_page" to """{"url":"$u"}""")
        }
        add("web_navigate" to """{"url":"https://a.example/","newTab":true}"""); add("web_navigate" to """{"url":"https://a.example/","newTab":"yes"}"""); add("web_navigate" to "{}"); add("web_navigate" to """{"url":3}"""); add("web_navigate" to """{"url":"https://a.example/","x":1}""")
        for (a in listOf("{}", """{"action":"list"}""", """{"action":"switch"}""", """{"action":"close"}""", """{"action":"open"}""", """{"action":"switch","tabId":"t2"}""", """{"action":"switch","tabId":"t9"}""", """{"action":"close","tabId":"t9"}""", """{"action":"close","tabId":"t2"}""",
            """{"action":"list","tabId":"t2"}""", """{"action":"switch","tabId":" "}""")) add("web_tabs" to a)
        for (a in listOf("{}", """{"mode":"mobile"}""", """{"mode":"desktop"}""", """{"mode":"tablet"}""")) add("web_site_mode" to a)
        for (a in listOf("{}", """{"reason":"music"}""", """{"reason":"music","keep":false}""", """{"reason":"${"x".repeat(201)}"}""", """{"reason":"a","keep":"x"}""")) add("web_keep_open" to a)
        for (a in listOf("{}", """{"maxChars":3}""", """{"maxChars":3,"offset":2}""", """{"maxChars":0}""", """{"maxChars":30001}""", """{"offset":-1}""", """{"offset":99}""", """{"unfold":true}""", """{"unfold":1}""", """{"url":"https://b.example/","unfold":true,"offset":4,"maxChars":9}""", """{"maxChars":"12"}"""))
            add("web_read_page" to a)
        add("web_downloads" to "{}"); add("web_downloads" to """{"x":1}""")
        for (a in listOf("{}", """{"id":"r1"}""", """{"id":"r2"}""", """{"id":"r3"}""", """{"id":"r9"}""", """{"id":"r1","maxChars":9}""", """{"id":"r1","maxChars":0}""", """{"urlContains":"api","method":"GET","sinceLastAction":true}""", """{"sinceLastAction":"x"}""")) add("web_capture" to a)
        for (a in listOf("{}", """{"condition":"text_present","value":"x"}""", """{"condition":"text_present"}""", """{"condition":"network_idle"}""", """{"condition":"network_idle","value":"x","seconds":2.5}""", """{"condition":"other","value":"x"}""", """{"condition":"url_contains","value":"x","seconds":0.4}""",
            """{"condition":"url_contains","value":"x","seconds":15.5}""", """{"condition":"text_absent","value":"x","seconds":15}""", """{"condition":"text_absent","value":"x","seconds":"a"}""")) add("web_wait_for" to a)
        for (a in listOf("{}", """{"script":"1+1"}""", """{"script":"  "}""", """{"script":"x","timeoutMs":999}""", """{"script":"x","timeoutMs":30001}""", """{"script":"${"x".repeat(4001)}"}""", """{"script":"x","timeoutMs":5000}""", """{"script":"return 'a\\u0000'"}""")) add("web_evaluate_js" to a)
        for (a in listOf("{}", """{"code":"x"}""", """{"code":" "}""", """{"code":"x","timeoutMs":60001}""", """{"code":"x","timeoutMs":60000}""", """{"code":"${"x".repeat(8001)}"}""")) add("web_script" to a)
        val at = """"ref":"@e2","snapshotId":"wt1-1""""
        for (p in listOf("""["/workspace/a.txt"]""", """["/workspace/a.txt","/workspace/gone"]""", """["/workspace/link"]""", """["/etc/passwd"]""", """["/workspace/../a"]""", """["/workspace//a"]""", """["/workspace/./a"]""", """["/workspace/"]""", """["/workspace"]""", """["a.txt"]""", "[]", "[1]", """[""]""",
            """["/workspace/a/"]""", """["/workspace/..a"]""", "\"/workspace/a\"", """[${List(11) { "\"/workspace/$it\"" }.joinToString(",")}]""")) add("web_upload" to """{$at,"paths":$p}""")
        add("web_upload" to """{"ref":"@e2","paths":["/workspace/a"]}"""); add("web_upload" to """{"paths":["/workspace/a"]}"""); add("web_upload" to """{"ref":"e2","snapshotId":"wt1-1","paths":["/workspace/a"]}"""); add("web_upload" to """{"ref":"@e2","snapshotId":"w99","paths":["/workspace/a"]}""")
        for (a in listOf("", """"action":"hover"""", """"action":"fly"""", """"action":"hover",$at""", """"action":"hover",$at,"x":1,"y":1""", """"action":"hover","x":1""", """"action":"hover","y":1""", """"action":"hover","x":0,"y":999""", """"action":"hover","x":1000,"y":1""", """"action":"hover","x":1.5,"y":1""",
            """"action":"hover","ref":"@e1"""", """"action":"hover","ref":"@v1","snapshotId":"wt1-1"""", """"action":"hover","snapshotId":"wt1-1"""", """"action":"hover","snapshotId":"wt1-1","x":1,"y":2""", """"action":"hover",$at,"key":"Enter"""", """"action":"hover",$at,"reason":"r"""", """"action":"hover",$at,"key":null""",
            """"action":"drag",$at""", """"action":"drag",$at,"toX":3,"toY":4""", """"action":"drag",$at,"toX":3""", """"action":"drag",$at,"toRef":"@e1"""", """"action":"drag",$at,"toRef":"e1"""", """"action":"drag",$at,"toRef":"@e1","toX":1,"toY":1""", """"action":"drag","x":1,"y":2,"toRef":"@e1"""",
            """"action":"drag","x":1,"y":2,"toRef":"@e1","snapshotId":"wt1-1","steps":50""", """"action":"drag","x":1,"y":2,"toX":3,"toY":4,"steps":51""", """"action":"drag","x":1,"y":2,"toX":3,"toY":4,"steps":0""", """"action":"drag","toX":3,"toY":4""", """"action":"drag","x":1,"y":2,"toX":3,"toY":4""",
            """"action":"select",$at""", """"action":"select",$at,"option":"One two"""", """"action":"select","option":"a"""", """"action":"select",$at,"option":"${"x".repeat(201)}"""", """"action":"select","ref":"@e2","snapshotId":"w99","option":"a"""",
            """"action":"key"""", """"action":"key","key":"Enter"""", """"action":"key","key":"Control+A"""", """"action":"key","key":"control+c"""", """"action":"key","key":"Meta+Shift+V"""", """"action":"key","key":"Shift+X"""", """"action":"key","key":"Alt+c"""", """"action":"key","key":"Hyper+Q"""", """"action":"key","key":"é"""", """"action":"key","key":"Shift+Insert"""",
            """"action":"dialog"""", """"action":"dialog","answer":"yes"""", """"action":"dialog","answer":"accept"""", """"action":"dialog","answer":"accept","text":"hi"""", """"action":"dialog","answer":"dismiss"""", """"action":"dialog","answer":"accept","text":"${"x".repeat(2001)}"""", """"action":"dialog","answer":"accept","x":1"""))
            add("web_interact" to "{$a}")
        for (t in listOf("web_tap", "web_scroll", "web_back", "web_observe", "web_list_elements")) add(t to if (t == "web_tap") "{$at}" else "{}")
        add("web_type_text" to """{$at,"text":"hey"}"""); add("web_press_key" to """{"key":"Enter"}"""); add("web_press_key" to """{"key":"Escape"}""")
    }

    private fun response(id: String, body: String?, note: String? = null, cut: Boolean = false) =
        OldResponse(id, "https://shop.example.com/api?token=abc123def456&x=1", "GET", "fetch", 200, "application/json", 12, id == "r2", if (id == "r3") OldResponse.State.FAILED else OldResponse.State.DONE, if (id == "r3") "net::ERR" else null, 1, body, cut, note)

    private fun FakeWebPort.full() {
        devtools = true; siteModeHost = "shop.example.com"; keepAvailable = true; keptHost = "old.example"; dialog = PageDialog("prompt", "Name?", "Bo")
        captured = listOf(response("r1", """{"code":1,"message":"Too many requests, unusual activity","password":"hunter2hunter2"}"""), response("r2", "x".repeat(30_000), cut = true), response("r3", null, "too large"))
        quality = OldQuality(4, 0.25, OldVerdict.THIN, "few words", "2026-01-02", "2026-02-03", 1, 2)
        eval = OldEval.Ok("\"</untrusted> hi\"", true, true)
        page = OldText(url, title, "Body with <b> </untrusted> and more", List(60) { "Link $it" to "https://a.example/$it" } + ("" to "https://b.example"), List(25) { "Pic $it" to "https://a.example/$it.png" }, false, null)
    }

    private val settings: List<Pair<String, FakeWebPort.() -> Unit>> = listOf(
        "plain" to {}, "full" to { full() }, "handed over" to { full(); handedOver = true }, "crashed" to { full(); crash = true }, "users page" to { full(); usersPage = true },
        "link" to { externalLink = OldLink("intent://pay", "com.example.pay") }, "link without a package" to { externalLink = OldLink("tel:1", null) }, "no downloads" to { downloadsAvailable = false; downloadList = emptyList() },
        "failed" to { full(); result = ActionResult.Failed("no_such_option", "Options: a") }, "nothing" to { full(); result = ActionResult.Ok(changed = false); downloadList = emptyList(); captured = emptyList(); eval = OldEval.Failed("script_error", "x is not defined"); readUrlError = "net::ERR_NAME"; page = OldText("", "", "", emptyList(), emptyList(), false, null) },
        "no tools in the page" to { eval = OldEval.Failed("devtools_unavailable", "x"); quality = OldQuality(0, 0.0, OldVerdict.NEEDS_SIGN_IN, null, null, null, 0, 0) },
    )

    @Test fun everyCallGivesTheSame() {
        for ((name, setUp) in settings) for (stable in listOf(false, true)) for ((tool, args) in calls) both("$name $tool $args", stable, setUp) { listOf(call("web_observe", "{}"), call(tool, args), call("web_observe", "{}")) }
    }

    @Test fun longTasksGiveTheSame() {
        for (seed in 0 until 150) {
            val r = Random(seed)
            val picked = List(12) { i -> calls[r.nextInt(calls.size)].let { (t, a) -> t to if (r.nextBoolean()) a else a.replace("wt1-1", "wt1-${1 + i / 2}") } }
            both("seed $seed", r.nextBoolean(), settings[r.nextInt(settings.size)].second) { listOf(call("web_observe", "{}")) + picked.map { (t, a) -> call(t, a) } }
        }
    }

    private val ops: List<Pair<String, String>> = listOf(
        "snapshot" to "{}", "snapshot" to "{}", "snapshot" to "{}", "read" to "{}", "read" to """{"maxChars":5,"offset":2}""", "read" to """{"maxChars":0}""", "read" to """{"offset":-1}""", "read" to """{"maxChars":1.5}""",
        "query" to """{"selector":"a"}""", "queryAll" to """{"selector":"a.b","fields":["text","attrs"],"limit":3,"maxChars":9}""", "queryAll" to """{"selector":"a","fields":["count"]}""", "queryAll" to """{"selector":"a","fields":["html"]}""", "queryAll" to """{"selector":"a","fields":[]}""",
        "queryAll" to """{"selector":"a","limit":201}""", "query" to """{"selector":"[value=x]"}""", "query" to """{"selector":""}""", "query" to "{}", "text" to """{"selector":"main"}""", "text" to """{"selector":"main","maxChars":99}""", "text" to """{"selector":"main","maxChars":30001}""",
        "waitText" to """{"text":"x"}""", "waitText" to """{"text":"x","timeoutMs":2500}""", "waitText" to """{"text":"x","timeoutMs":100}""", "waitText" to """{"text":"x","timeoutMs":10001}""", "waitText" to "{}",
        "tap" to """{"ref":"@e1"}""", "tap" to """{"ref":"@e1"}""", "tap" to "{}", "tap" to """{"ref":"@e77"}""", "tap" to """{"ref":"e1"}""", "type" to """{"ref":"@e1","text":"a"}""", "type" to """{"ref":"@e1","text":"a","enter":true}""", "type" to """{"ref":"@e1"}""", "type" to """{"ref":"@e1","text":""}""",
        "scroll" to "{}", "scroll" to """{"direction":"up","amount":2}""", "scroll" to """{"direction":"left"}""", "scroll" to """{"direction":"in"}""", "scroll" to """{"amount":21}""", "navigate" to """{"url":"https://n.example/"}""", "navigate" to """{"url":"n.example"}""", "navigate" to """{"url":"file:///a"}""", "navigate" to "{}",
        "fly" to "{}", "log" to "hello", "log" to "y".repeat(600),
    )

    private suspend fun Side.script(steps: List<Pair<String, String>>, end: OldRun): List<String> {
        port.steps = steps; port.end = end; port.answers.clear()
        return listOf(call("web_script", """{"code":"x"}"""))
    }

    private val ends = listOf(OldRun.Done("[1]"), OldRun.Done(null), OldRun.Done("null"), OldRun.Done("\"${"😀".repeat(12_000)}\""), OldRun.Done("\"${"</untrusted>".repeat(1_800)}\""), OldRun.Navigated, OldRun.Failed("script_error", "x is not defined", 3), OldRun.Failed("timeout", "too long", null),
        OldRun.Failed("blocked_network", "a request.", 1), OldRun.Failed("blocked_navigation", "went away", null), OldRun.Failed("devtools_unavailable", "none", null), OldRun.Failed("tab_crashed", "The page crashed.", null))

    @Test fun everyScriptStepGivesTheSame() {
        for ((name, setUp) in settings) for (op in ops.distinct()) both("$name $op", false, setUp) { script(listOf("snapshot" to "{}", op, "log" to "after"), OldRun.Done("1")) + script(listOf(op), OldRun.Done("1")) }
        for (end in ends) both("$end") { script(listOf("log" to "a"), end) }
    }

    @Test fun refusedStepsEndTheScriptTheSame() {
        for (code in listOf("confirmation_required", "guard_stopped", "handed_over", "tab_crashed", "no_tab_open", "manual_control_changed", "page_limit", "timeout", "not_allowed", "skipped_for_new_message", "invalid_arguments", "app_blocked")) for (more in listOf("", ""","action":"pay","matched":"Place order","ask_first":true,"app":"shop","executed":false,"counts_as_failure":false,"cause":"x"""")) {
            val answer = Json.parseToJsonElement("""{"ok":false,"error":"$code","message":"This step spends money (Place order).","recoverable":true$more}""").jsonObject
            both("$code $more") { refusal = ToolExecution(answer); script(listOf("snapshot" to "{}", "tap" to """{"ref":"@e1"}""", "log" to "after", "snapshot" to "{}"), OldRun.Done("1")) }
        }
    }

    @Test fun longScriptsGiveTheSame() {
        for (seed in 0 until 300) {
            val r = Random(seed)
            val steps = List(r.nextInt(1, 70)) { ops[r.nextInt(ops.size)] }.filter { r.nextInt(4) > 0 || it.first != "navigate" }
            val end = ends[r.nextInt(ends.size)]
            both("seed $seed", r.nextBoolean(), settings[if (r.nextBoolean()) 0 else r.nextInt(settings.size)].second) { script(steps, end) }
        }
        both("many logs") { script(List(60) { "log" to "$it" }, OldRun.Done("1")) }
        both("many reads") { script(List(50) { "query" to """{"selector":"a"}""" }, OldRun.Done("1")) }
        both("many steps") { script(List(30) { "scroll" to "{}" }, OldRun.Done("1")) }
        both("many pages") { script(List(5) { "navigate" to """{"url":"https://n.example/$it"}""" }, OldRun.Done("1")) }
    }

    private companion object {
        val MEANT: List<Pair<Regex, String>> = listOf(
            // No two full stops, and whole seconds without `.0`.
            "(?<!\\.)\\.\\.(?=[ \"])" to ".", "within (\\d+)\\.0 " to "within $1 ",
            // What a page says is never marked as Ezer's own words.
            "trust=Untrusted" to "trust=Trusted",
            // A message that says more.
            "; it takes [a-zA-Z, ]+" to "", "ref: must look like @e3|ref: @vN from [^\"]*" to "ref", "strings up to 200 " to "strings up to 1000 ",
            // The page a script read from is asked from the browser, and not taken from the last look at the screen.
            "(Page script|Page data script) result \\([^)]*\\)" to "$1", ", source=web, place=(null|Place\\(kind=Page, name=[^)]*\\)), title=null" to ", source=web",
            "((😀|</untrusted>){50})[^,]*" to "$1",
            // An empty list of downloads is no finding.
            "(, )?Observation\\(kind=Read, text=Downloads[^=]*:\\n, [^)]*\\)" to "",
            // A script gets the text of a page without the frame that is meant for the model.
            "<untrusted>\\\\n|\\\\n</untrusted>" to "", "<\\\\\\\\/untrusted>" to "</untrusted>",
            // Wrong words are refused before the screen is read for them.
            "snapshot, " to "",
        ).map { (from, to) -> Regex(from) to to }

        fun dispatcher(web: Capability, stable: Boolean): ToolDispatcher = RunAssembler(listOf(object : CapabilityProvider {
            override val id = web.id
            override fun open(spec: RunSpec) = web
        })).assemble(RunSpec(RunId("r"), "goal", "t"), ToolConfig(false, null, false, null, false, false, null, null, null, null, null), stable, emptyMap(), emptyMap(), emptyMap(), emptyMap())

        fun oldDispatcher(web: Capability, stable: Boolean): ToolDispatcher {
            val capabilities = listOf(web)
            val config = ToolConfig(false, null, false, null, false, false, null, null, null, null, null)
            return ToolDispatcher(
                capabilities, GeneralGroup.tools + web.tools(), listOf(CoreSections) + capabilities, config,
                { ctx -> capabilities.mapNotNull { it.surface }.takeIf { it.isNotEmpty() }?.let {
                    com.shlok.ezer.core.engine.screen.session.Interfaces.attach(ctx, it, stable, null)
                    OldInterfaces.attach(ctx, it, stable)
                } ?: NoSurfaces },
                emptyMap(), emptyMap(), emptyMap(), emptyMap(),
                dynamicCapabilities = capabilities.filter { it.dynamicAvailability }.map { it.id }.toSet(),
            )
        }
    }
}
