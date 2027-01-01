package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.assembly.toolDispatcher
import com.shlok.ezer.core.engine.web.FakeWebPort
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.ChildPhase
import com.shlok.ezer.core.run.ChildResult
import com.shlok.ezer.core.run.ChildRunHost
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.search.WebFetch
import com.shlok.ezer.core.search.WebFetchResult
import com.shlok.ezer.core.search.WebPage
import com.shlok.ezer.core.search.WebSearch
import com.shlok.ezer.core.search.WebSearchHit
import com.shlok.ezer.core.search.WebSearchResult
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class TalkAndWebOldNewTest {
    private val fetch = object : WebFetch {
        override suspend fun fetch(url: String): WebFetchResult = when {
            "bad" in url -> WebFetchResult.Failure("http_404", "HTTP 404", 7)
            "thin" in url -> WebFetchResult.Success(WebPage(url, url, "T", "", emptyList()))
            "cut" in url -> WebFetchResult.Success(WebPage(url, "$url/end", "", "Some </untrusted> text. ".repeat(100), listOf("https://a.example"), cut = true))
            else -> WebFetchResult.Success(WebPage(url, "https://x.example/final", "A title", "Words 😀 ".repeat(5000), (1..40).map { "https://l.example/$it" }))
        }
    }
    private val search = object : WebSearch {
        override suspend fun search(query: String, count: Int): WebSearchResult = when (query) {
            "none" -> WebSearchResult.Success(emptyList())
            "bad" -> WebSearchResult.Failure("rate_limited", "Too many", 30)
            "plain" -> WebSearchResult.Success(listOf(WebSearchHit("", "https://s.example/", "")))
            else -> WebSearchResult.Success((1..count).map { WebSearchHit("Title $it", "https://s.example/$it", "Snippet $it </untrusted>") })
        }
    }
    private val asked = ArrayList<Pair<RunSpec, String?>>()
    private val host = ChildRunHost { spec, format ->
        asked += spec.copy(id = RunId("child")) to format
        ChildResult(RunId("child"), if ("fail" in spec.goal) ChildPhase.Failed else ChildPhase.Completed, if ("long" in spec.goal) "y".repeat(9000) else "result of ${spec.goal.take(20)}")
    }

    private class Screens(override val kinds: List<String>) : ScreenChoice {
        override val current get() = "phone"
        override suspend fun inFront(kind: String?) = if (kind == "web") "shop.example.com" else "com.x" }

    private fun both(screens: List<String> = listOf("phone"), run: RunSpec = RunSpec(RunId("p"), "g", "t")): OldNew {
        val old = toolDispatcher(FakeScreen(), web = if ("web" in screens) FakeWebPort() else null, webFetch = fetch, webSearch = search, childHost = host, runSpec = run)
        val choice = Screens(screens)
        val wanted = WantedPayment()
        return OldNew(old, listOf(WaitTool(), AskUserTool(), RequestConfirmationTool(choice, wanted, { it }), HandToUserTool(choice, wanted), HandleObstacleTool(choice), EndNotDoneTool(),
            WebSearchTool(search), WebFetchTool(fetch), HelperTool(run, host) { "child" }))
    }

    /** Several run at once, in no order. */
    private fun List<Pair<RunSpec, String?>>.byGoal() = sortedBy { it.first.goal }

    @Test fun `sheets are letter by letter the same`() {
        // Several searches or pages in one call are new. All else is as it was.
        val added = mapOf("web_search" to setOf("more"), "web_fetch" to setOf("more"))
        both().sheets(added); both(listOf("phone", "web")).sheets(added)
    }

    @Test fun `talking to the user gives the same answers`() = runTest {
        val x = "x".repeat(1200)
        for (screens in listOf(listOf("phone"), listOf("phone", "web"))) {
            val b = both(screens)
            for (a in listOf("{}", """{"seconds":0.1}""", """{"seconds":0.2}""", """{"seconds":"3"}""", """{"seconds":11}""")) b.call("wait", a)
            for (o in listOf("", ""","options":["A"," B "]""", ""","options":["Yes"," Yes"]""", ""","options":["A"]""", ""","options":["A","","B"]""", ""","options":["A","A","B"]""",
                ""","options":["1","2","3","4","5","6","7","8","9"]""", ""","options":"A"""", ""","options":[1,2]""", ""","options":null""")) b.call("ask_user", """{"prompt":" Which? "$o}""")
            b.call("ask_user", """{"prompt":"$x"}"""); b.call("ask_user", """{"prompt":" "}""")
            for (r in listOf("payment", "login")) b.call("hand_to_user", """{"reason":"$r","message":"Do it"}""")
            for (act in listOf("send", "delete", "order", "submit", "other", "pay", "fly")) for (am in listOf(",\"amount\":\"₹500\"", ",\"amount\":\"free\"", ",\"amount\":\"0\"", ",\"amount\":\"$x\"", ""))
                for (app in listOf("com.x", "com.other", "x")) b.call("request_confirmation", """{"action":"$act","target":"Shop","content":"Lamp"$am,"app":"$app"}""")
            for (s in listOf("", ",\"surface\":\"web\"", ",\"surface\":\"phone\"", ",\"surface\":\"zz\"")) for (app in listOf("com.x", "shop.example.com", "my-shop.example.com", "https://shop.example.com", "shop.example.com:80", "localhost"))
                b.call("request_confirmation", """{"action":"order","target":"Shop","content":"Lamp","amount":"5","app":"$app"$s}""")
            b.call("request_confirmation", """{"action":"order","target":"$x","content":"$x","amount":"5","app":"com.x"}""")
            for (r in listOf("captcha", "login", "access_blocked", "payment", "payment", "decision", "other", "password_required", "2fa", "manual_review", "risk_control", "zz")) b.call("hand_to_user", """{"reason":"$r","message":"Do it"}""")
            b.call("hand_to_user", """{"reason":"payment","message":"Do it","item":"${"i".repeat(250)}","amount":"₹1","address":"A"}""")
            b.call("hand_to_user", """{"reason":"login","message":"$x"}"""); b.call("hand_to_user", """{"reason":"login","message":" m ","item":"i"}""")
            for (s in listOf("web", "zz")) { b.call("hand_to_user", """{"reason":"login","message":"m","surface":"$s"}"""); b.call("handle_obstacle", """{"kind":"popup","surface":"$s"}""") }
            for (k in listOf("popup", "login", "captcha", "access_blocked", "payment", "zz")) b.call("handle_obstacle", """{"kind":"$k","reason":"seen"}""")
            b.call("handle_obstacle", """{"kind":"popup","reason":"${"r".repeat(301)}"}""")
            for (a in listOf("""{"message":" m "}""", """{"message":"m","subtype":"blocked","recoverable":true}""", """{"message":"m","subtype":"zz"}""", """{"message":"${"m".repeat(8001)}"}""")) b.call("end_not_done", a)
            b.expect()
        }
    }

    @Test fun `the web and helpers give the same answers`() = runTest {
        val b = both()
        for (a in listOf("""{"query":" cats "}""", """{"query":"cats","count":2}""", """{"query":"cats","count":11}""", """{"query":"none"}""", """{"query":"plain"}""", """{"query":"bad"}""", """{"query":"${"q".repeat(501)}"}""")) b.call("web_search", a)
        for (a in listOf("https://x.example", "https://x.example/thin", "https://x.example/cut", "https://x.example/bad", "ftp://x", "nothing", "https://u:p@x.example")) b.call("web_fetch", """{"url":"$a"}""")
        for (a in listOf(""","maxChars":1""", ""","maxChars":30000""", ""","maxChars":0""", ""","maxChars":30001""", ""","offset":99""", ""","offset":999999""", ""","offset":7,"maxChars":3""")) b.call("web_fetch", """{"url":"https://x.example"$a}""")
        b.call("web_fetch", """{"url":"https://x.example/cut","maxChars":50}"""); b.call("web_fetch", """{"url":"https://x.example/cut","offset":50}""")
        for (a in listOf("{}", """{"goal":"find"}""", """{"goal":"find fail"}""", """{"goal":"long"}""", """{"tasks":["one","two fail"]}""", """{"tasks":["one"]}""", """{"tasks":[]}""", """{"goal":"g","tasks":["one"]}""",
            """{"goal":"g","maxSteps":99,"maxResultChars":10,"format":"json"}""", """{"goal":"long","maxResultChars":600}""", """{"goal":"g","format":"xml"}""", """{"tasks":["a"," "]}""", """{"tasks":["long","b"]}""", """{"goal":"${"g".repeat(4001)}"}""")) {
            asked.clear()
            b.call("spawn_agent", a)
            // Before, an unknown format went to the helper as it was.
            if ("xml" !in a) assertEquals(a, asked.take(asked.size / 2).byGoal(), asked.drop(asked.size / 2).byGoal())
        }
        // Emoji are not cut in two any more, a wrong format is refused, and a missing goal has the usual code.
        b.expect("xml", "spawn_agent {}", "\"offset\":7,", "\uD83D, source")
    }

    @Test fun `a helper gets the same limits as before`() = runTest {
        for (parent in listOf(RunProvenance(), RunProvenance(RunOrigin.Trigger, Attendance.Unattended), RunProvenance(groupChat = true), RunProvenance(RunOrigin.Mcp)))
            for (parts in listOf(null, setOf("web"), setOf("phone", "sandbox"))) for (a in listOf("""{"goal":"a"}""", """{"tasks":["a","b"]}""")) {
                val run = RunSpec(RunId("p"), "g", "t", provenance = parent, capabilities = parts, sendsAllowed = true)
                asked.clear()
                HelperTool(run, host) { "child" }.let { OldNew(toolDispatcher(FakeScreen(), web = FakeWebPort(), childHost = host, runSpec = run), listOf(it)) }.call("spawn_agent", a)
                // Before, a helper of a task that may only use some parts could still use all of them.
                val before = asked.take(asked.size / 2).byGoal().map { (s, f) -> s.copy(capabilities = s.capabilities!!.filter { parts == null || it in parts }.toSet()) to f }
                assertEquals("$run $a", before, asked.drop(asked.size / 2).byGoal())
            }
    }

    /** Before, one that broke down took the answers of all others with it. */
    @Test fun `one helper that breaks down costs only its own answer`() = runTest {
        val tool = HelperTool(RunSpec(RunId("p"), "g", "t"), { s, _ -> if (s.goal == "bad") error("broken") else ChildResult(s.id, ChildPhase.Completed, "fine") }) { "child" }
        val sheet = tool.sheet
        val r = tool.run(com.shlok.ezer.core.engine.tool.ToolArgs("spawn_agent", sheet, com.shlok.ezer.core.engine.tool.ToolArgs.parse("""{"tasks":["bad","good"]}""")),
            com.shlok.ezer.core.engine.tool.RunningCall("c", 1, com.shlok.ezer.core.model.Part.ToolCall("c", "spawn_agent", "{}")))
        assertEquals(JsonPrimitive(false), r.content["ok"])
        assertEquals(listOf("Subtask failed to start: broken", "fine"), r.observations.map { it.text })
    }
}
