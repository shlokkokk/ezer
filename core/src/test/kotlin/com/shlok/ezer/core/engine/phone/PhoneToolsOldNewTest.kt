package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.agent.CoreSections
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.device.access.AppAccessPolicy
import com.shlok.ezer.core.general.GeneralGroup
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.uistate.Interfaces as OldInterfaces
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.engine.screen.tools.ScreenTool
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.NoSurfaces
import com.shlok.ezer.core.tool.SubActions
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.execute
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import kotlin.random.Random
import com.shlok.ezer.core.cap.phone.PhoneAutomationEngine as OldSearch
import com.shlok.ezer.core.cap.phone.PhoneCapability as OldCapability

/** The old and the new phone tools side by side: the same calls to the same pretended phone. */
class PhoneToolsOldNewTest {
    private inner class Side(new: Boolean, seed: Int, calm: Boolean) {
        val phone = PretendPhone(seed, calm)
        val task = if (new) taskWith(PhoneCapability(phone, true, screenTools = ScreenTool.of(PHONE_FAMILY))) else oldTaskWith(OldCapability(phone, true))
        val parts = ArrayList<String>()
        private var n = 0

        private val sub: SubActions = SubActions { step -> parts += "${step.name} ${step.argsJson}"; task.execute(step, null, sub()) }
        private fun sub(): SubActions = sub

        suspend fun call(name: String, args: String): String {
            val r = task.execute(Part.ToolCall("c${++n}", name, args), null, sub)
            return "$name $args\n  ${sorted(r.content)}\n  record=${r.record} changed=${r.changed} place=${r.place} seen=${r.observations.map(::said)}"
        }

        private fun said(o: Observation) = o.copy(atMs = 0, id = 0).toString()
        suspend fun told() = task.evidence(fresh = false).let { "calls=${phone.calls}\nactions=${it.actions}\nseen=${it.fresh.map(::said)}" }
    }

    private fun known(text: String): String = MEANT.fold(text) { t, (from, to) -> t.replace(from, to) }
    private val differences = ArrayList<String>()

    private fun same(name: String, old: String, new: String) {
        if (old == new) return
        val (a, b) = known(old) to known(new)
        if (a == b) return
        val at = a.commonPrefixWith(b).length
        differences += "$name\n  old ...${a.drop(maxOf(0, at - 60)).take(200)}\n  new ...${b.drop(maxOf(0, at - 60)).take(200)}"
    }

    @After fun nothingDiffers() { if (differences.isNotEmpty()) fail("${differences.size} differ\n" + differences.shuffled(Random(1)).take(12).joinToString("\n")) }

    /** The order of the fields does not matter. */
    private fun sorted(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.toSortedMap().mapValues { sorted(it.value) })
        is JsonArray -> JsonArray(e.map(::sorted))
        else -> e
    }

    @Test fun theToolsPresentThemselvesTheSame() {
        fun shape(t: AgentTool) = "${t.name} ${t.verb} ${t.label} ${t.risk} ${t.capability} ${t.batchable} ${t.routable} ${t.offScreen} ${t.approvalRisk} ${t.concurrency} ${t.gateTarget} ${t.composite} ${t.boundedInside} ${t.entry} " +
            "${t.withScreens} ${t.yieldsToSteer} ${t.promptFile} ${t.showsScreenAfter} ${t.reportsEffect} ${t.logged} ${t.wideTarget} ${t.sandboxCallable} ${t.def.description} ${t.def.spec().parametersJsonSchema}"
        val old = OldCapability.tools().filter { it.name in PhoneGroup.tools.map(AgentTool::name) }.associate { it.name to shape(it) }
        assertEquals(old.keys, PhoneGroup.tools.map { it.name }.toSet())
        for (t in PhoneGroup.tools) assertEquals(old.getValue(t.name), shape(t))
        fun asked(t: AgentTool, o: JsonObject) = "${t.readOnly(o)} ${t.approvalRisk(o)} ${t.askFirst(o)} ${t.recipient(o)} ${t.aimAt(o)}"
        val commands = listOf("ls", "rm -r /sdcard/x", "input tap 1 2", "", "  ", "getprop", "pm list packages", "settings put system x 1", "pm uninstall a.b", "  pm  clear a.b ", "sleep 1; pm clear a.b",
            "cmd package uninstall -k a.b", "sh -c 'pm clear a.b'", "am start -a android.intent.action.CALL tel:1", "am force-stop a.b", "echo pm clear", "PM CLEAR a.b", "pm uninstall --user 0 a.b", "reboot", "svc wifi disable")
        for (t in PhoneGroup.tools) {
            val before = OldCapability.tools().single { it.name == t.name }
            val given = CALLS[t.name].orEmpty().map { Json.parseToJsonElement(it).jsonObject } +
                listOf("{}", """{"command":null}""", """{"command":["pm clear a.b"]}""").map { Json.parseToJsonElement(it).jsonObject } + commands.map { buildJsonObject { put("command", it) } }
            for (o in given) assertEquals("${t.name} $o", runCatching { asked(before, o) }.getOrElse { it::class.toString() }, runCatching { asked(t, o) }.getOrElse { it::class.toString() })
        }
    }

    @Test fun thePromptIsTheSame() {
        val open = PretendPhone(1).let { phone -> object : ScreenPort by phone { override val appAccess = AppAccessPolicy.ALLOW } }
        val names = OldCapability.tools().map { it.name }
        for (screen in listOf(PretendPhone(1), open)) for (offered in listOf(names, names - "phone_find_visually", names + "phone_find_visually" + "phone_describe", listOf("phone_wait"), listOf("phone_observe"), listOf("web_tap"), emptyList())) {
            for (inline in listOf(true, false)) for (opened in listOf(null, setOf("phone"), setOf("web"), emptySet())) for (screens in 0..2) {
                val env = PromptEnv(offered.toSet(), inline, screens, opened)
                assertEquals("$offered $inline $opened $screens", OldCapability(screen, true).sections(env), PhoneCapability(screen, true, screenTools = ScreenTool.of(PHONE_FAMILY)).sections(env))
            }
        }
    }

    @Test fun appNamesAreCheckedTheSame() {
        val old = OldCapability(PretendPhone(1), true).surface; val new = PhoneCapability(PretendPhone(1), true).surface
        val r = Random(5)
        for (name in listOf("com.x", " com.x ", "x", "", "1bad.pkg", "a.1b", "a_b.c", "_a.b", "a..b", ".a.b", "a.b.", "A.B", "\u00FC.a", "a-b.c", "com.x\n", "android") + List(3_000) { List(r.nextInt(1, 7)) { "aB1._- "[r.nextInt(7)] }.joinToString("") })
            assertEquals("'$name'", runCatching { old.declaredTarget(name) }.getOrElse { it.toString() }, runCatching { new.declaredTarget(name) }.getOrElse { it.toString() })
    }

    @Test fun theSearchFindsTheSame() {
        for (seed in 0 until 1_500) runTest {
            val screen = PretendPhone(seed).snapshot()
            val r = Random(seed)
            repeat(8) {
                fun some(vararg all: String) = if (r.nextInt(3) == 0) all.random(r) else null
                val (text, id, role) = Triple(some("item", "o", "OK", "12", "zzz", " "), some("a:id", "row", "NAME"), some("Text", "button", "view"))
                val limit = r.nextInt(1, 40)
                val old = OldSearch.find(screen, OldSearch.Query(text, id, role), limit)
                same("$seed $text $id $role", sorted(old).toString(), sorted(ScreenSearch.find(screen, ScreenSearch.Query(text, id, role), limit)).toString())
            }
        }
    }

    @Test fun pagesAreJoinedTheSame() {
        val r = Random(3)
        repeat(20_000) {
            fun page() = List(r.nextInt(0, 7)) { "ABC"[r.nextInt(3)].toString() }
            val a = page(); val b = page()
            assertEquals("$a + $b", OldSearch.appendPage(a, b), ScreenSearch.appendPage(a, b))
            assertEquals("$b + $a", OldSearch.prependPage(a, b), ScreenSearch.prependPage(a, b))
        }
    }

    @Test fun everyCallGivesTheSame() {
        for ((name, all) in CALLS) for (args in all) for (seed in 0 until 12) compare("$name $args", seed, calm = seed < 4) { listOf(call("phone_list_elements", "{}"), call(name, args), call(name, args)) }
    }

    @Test fun longTasksGiveTheSame() {
        val all = CALLS.flatMap { (name, a) -> a.map { name to it } }
        // On 224 the old do_each ends at an item without a name. On 369 a run starts with a ref nobody has seen yet, and only the old one looks for its name.
        for (seed in (0 until 400) - 224 - 369) {
            val r = Random(seed)
            val picked = List(14) { all[r.nextInt(all.size)] }
            compare("seed $seed", seed, calm = false) { picked.map { (t, a) -> call(t, a) } }
        }
    }

    private fun compare(name: String, seed: Int, calm: Boolean, run: suspend Side.() -> List<String>) = runTest {
        val sides = listOf(false, true).map { Side(it, seed, calm) }
        val (old, new) = sides.map { it.run() to it.told() + "\nparts=${it.parts}" }
        // Two texts that belong to the same row are one place to tap. From there on the two phones differ.
        // And a list whose last item was the last one allowed is finished, not cut short.
        if (listOf("ambiguous_target", "max_items_reached").any { it in old.first.toString() && old.first.toString().split(it).size > new.first.toString().split(it).size }) return@runTest
        // After the first difference the two phones are no longer the same.
        old.first.zip(new.first).firstOrNull { (a, b) -> known(a) != known(b) }?.let { (a, b) ->
            if (!sameWithoutDoubles(a, b)) same("$name, phone $seed", a, b)
            return@runTest
        }
        same("$name, phone $seed", old.second, new.second)
        sides.forEach { it.task.taskEnded() }
    }

    /** Where the same words lie on top of each other with other words in between the old one wrote them down twice. */
    private fun sameWithoutDoubles(old: String, new: String): Boolean {
        if (!old.startsWith("phone_collect")) return false
        fun lines(t: String) = Json.parseToJsonElement(t.lines()[1].trim()).jsonObject.getValue("text").toString().split("\\n")
        val (a, b) = lines(old) to lines(new)
        var at = 0
        for (line in a) if (at < b.size && b[at] == line) at++
        return at == b.size && a.toSet() == b.toSet()
    }

    private fun oldTaskWith(vararg all: Capability): ToolDispatcher {
        val capabilities = all.toList()
        val config = ToolConfig(false, null, false, null, false, false, null, null, null, null, null)
        return ToolDispatcher(
            capabilities, GeneralGroup.tools + capabilities.flatMap { it.tools() }, listOf(CoreSections) + capabilities, config,
            { ctx -> capabilities.mapNotNull { it.surface }.takeIf { it.isNotEmpty() }?.let {
                com.shlok.ezer.core.engine.screen.session.Interfaces.attach(ctx, it, false, null)
                OldInterfaces.attach(ctx, it, false)
            } ?: NoSurfaces },
            emptyMap(), emptyMap(), emptyMap(), emptyMap(),
            dynamicCapabilities = capabilities.filter { it.dynamicAvailability }.map { it.id }.toSet(),
        )
    }

    private companion object {
        val MEANT: List<Pair<Regex, String>> = listOf(
            // The file that is shared and not the app a second time.
            "(opened the share sheet for \\w+) \\S+" to "$1",
            // Full only when something was left out, not when the last one just fits.
            "(\"items\":\\[\\{.*\"mode\".*\"truncated\"):(true|false)" to "$1:",
            // An alarm on other days than today is looked for on those days.
            "\"check\":\"(not_seen|earlier_alarm_first)\"(.*?)\"hint\":\".*?\"(.*\"days\")" to "$2$3",
            "paths(\\[\\d+])+: (coordinates must be 0-999|must be \\[x,y])" to "paths",
            // Two buttons with the same words are both in the list.
            "(\\{\"ref\":\"@e\\d+\",\"text\":\"OK\"}.*?),\\{\"ref\":\"@e\\d+\",\"text\":\"OK\"}" to "$1",
            // The old one looks once more before it gives up.
            "\\bs\\d+\\b" to "s", "\"screenshotId\":\\d+" to "",
            // Of a parent with a long text the beginning is enough.
            "x{90,}" to "x",
        ).map { (from, to) -> Regex(from) to to }

        val AT = """"ref":"@e2","snapshotId":"p1""""
        val CALLS: Map<String, List<String>> = linkedMapOf(
            "phone_query" to listOf("{}", """{"text":"item"}""", """{"text":"OK","limit":1}""", """{"role":"Button","limit":101}""", """{"resourceId":"row","role":"view"}""", """{"text":3}""", """{"text":""}""", """{"text":"${"x".repeat(201)}"}"""),
            "phone_find" to listOf("{}", """{"direction":"down"}""", """{"text":"zzz","direction":"down"}""", """{"text":"D","direction":"down"}""", """{"text":"Total","direction":"up","maxScrolls":1}""", """{"text":" ","direction":"up"}""", """{"role":"EditText","direction":"left"}""", """{"role":"EditText","direction":"down","maxScrolls":0}""", """{"resourceId":"Search","direction":"down"}"""),
            "phone_extract" to listOf("{}", """{"mode":"text"}""", """{"mode":"text","maxItems":2}""", """{"mode":"list"}""", """{"mode":"list","maxItems":1}""", """{"mode":"form"}""", """{"mode":"form","maxItems":1}""", """{"mode":"text","maxItems":201}"""),
            "phone_collect" to listOf("{}", """{"direction":"down"}""", """{"direction":"up"}""", """{"direction":"left"}""", """{"direction":"down","pages":2}""", """{"direction":"down","maxItems":3}""", """{"direction":"up","maxItems":3,"pages":30}""", """{"direction":"down","fromY":500,"toY":400}""", """{"direction":"down","fromY":200,"toY":600}""", """{"direction":"down","pages":31}"""),
            "phone_wait" to listOf("{}", """{"condition":"appear"}""", """{"condition":"appear","value":"x"}""", """{"condition":"stable"}""", """{"condition":"stable","timeoutMs":0}""", """{"condition":"activity","value":"a.B","timeoutMs":30001}"""),
            "phone_event" to listOf("{}", """{"kind":"any"}""", """{"kind":"notification","packageName":"com.a","timeoutMs":5}""", """{"kind":"window","mode":"watch"}""", """{"kind":"window","mode":"watch","maxEvents":2,"packageName":"com.a"}""", """{"kind":"window","mode":"watch","maxEvents":0}"""),
            "phone_dialog" to listOf("{}", """{"buttonText":"ok"}""", """{"buttonText":"zzz"}""", """{"buttonText":"Item one"}""", """{"buttonText":""}"""),
            "phone_gesture" to listOf("{}", """{"paths":[]}""", """{"paths":[[[1,2],[3,4]]]}""", """{"paths":[[[1,2],[3,999]],[[0,0],[999,999]]],"durationMs":50}""", """{"paths":[[[1,2]]]}""", """{"paths":[[[1,2],[3]]]}""", """{"paths":[[[1,2],[3,1000]]]}""", """{"paths":[[[1,2],["3",4]]]}""", """{"paths":[[[1,2],[3.5,4]]]}""", """{"paths":[1]}""", """{"paths":"x"}""", """{"paths":[[[1,2],[3,4]]],"durationMs":49}""", """{"paths":[[[1,2],[3,4]],[[1,2],[3,4]],[[1,2],[3,4]]]}"""),
            "phone_set_wheel" to listOf("{}", """{"value":"9"}""", """{$AT,"value":" 9 "}""", """{$AT,"value":"PM"}""", """{$AT,"value":""}""", """{"ref":"@e2","value":"9"}""", """{"ref":"@v2","snapshotId":"p1","value":"9"}""", """{"ref":"@e2","snapshotId":"p9","value":"9"}"""),
            "phone_run" to (listOf("{}", """{"commands":[]}""", """{"commands":[3]}""", """{"commands":"x"}""", run("""{"op":"observe"}"""), run("""{"op":"dance"}"""), run("""{"x":1}"""),
                run("""{"op":"type"}"""), run("""{"op":"scroll"}"""), run("""{"op":"scroll","direction":"down","amount":21}"""), run("""{"op":"swipe","startX":1,"startY":900}"""), run("""{"op":"launch"}"""), run("""{"op":"wait"}"""), run("""{"op":"wait","targetText":"a","timeoutMs":10001}""")) + STEPS.map { run(it) } + STEPS.zipWithNext { a, b -> run("$a,$b") } + run(List(31) { """{"op":"back"}""" }.joinToString(","))),
            "do_each" to listOf("{}", """{"item":{},"body":[{"op":"back"}]}""", """{"item":{"role":"ViewGroup"},"body":[]}""", each("""{"text":"Row"}""", ""","reveal":"none""""), each("""{"resourceId":"row"}""", ""","reveal":"none""""), each("""{"text":"Item"}""", ""","on_error":"skip","reveal":"none""""), each("""{"text":"Item"}""", ""","on_error":"skip","reveal":"none","max_items":3"""),
                each("""{"text":"o"}""", ""","on_error":"x""""), each("""{"text":"o"}""", ""","reveal":"x""""), each("""{"text":"o"}""", ""","max_items":51"""), each("""{"text":" "}"""), """{"item":{"text":"Search"},"body":[{"op":"assert","targetText":"OK"}],"on_error":"skip","reveal":"none"}"""),
            "phone_system_command" to listOf("{}", """{"command":"ls"}""", """{"command":"input tap 1 2"}""", """{"command":"am start com.x"}""", """{"command":"uiautomator dump"}""", """{"command":"screencap -p"}""", """{"command":"${"x".repeat(4_001)}"}"""),
            "phone_list_apps" to listOf("{}"),
            "phone_launch_app" to listOf("""{"package":"1bad.pkg"}""", """{"package":"a.1b"}""", """{"package":"_a.b"}""", """{"package":" com.shop "}""", "{}", """{"package":"com.shop"}""", """{"package":"shop"}""", """{"package":"com.shop","cold":true}""", """{"package":"com.shop","user":10}""", """{"package":"com.shop","user":11}""", """{"package":"com.busy"}""", """{"package":"com.busy","wait":5}""", """{"package":"com.busy","wait":181}""", """{"package":"com.busy","user":11,"wait":180}"""),
            "phone_take_user_app" to listOf("{}"), "phone_present_to_user" to listOf("{}"),
            "phone_app_after_task" to listOf("{}", """{"package":"com.a","action":"keep","reason":"music"}""", """{"package":"com.a","action":"close","reason":"done"}""", """{"package":"com.a","action":"keep","reason":"x","user":10}""", """{"package":"a","action":"keep","reason":"x"}""", """{"package":"com.a","action":"x","reason":"x"}""", """{"package":"com.a","action":"keep"}"""),
            "phone_share_text" to listOf("{}", """{"package":"com.chat","text":"hi"}""", """{"package":"chat","text":"hi"}""", """{"package":"com.chat","text":""}""", """{"package":"com.chat","text":"hi","reason":"asked"}"""),
            "phone_share_audio" to files("audio/a.wav"), "phone_share_image" to files("images/a.png"), "phone_share_video" to files("video/a.mp4"),
            "phone_open_link" to listOf("{}", """{"uri":"package:com.x","action":"android.settings.APPLICATION_DETAILS_SETTINGS"}""", """{"action":"android.settings.WIFI_SETTINGS"}""", """{"action":"android.intent.action.CALL"}""", """{"uri":"https://a.example/x","package":"com.x"}""", """{"uri":"https://a.example/x"}""", """{"uri":"tel:1"}"""),
            "phone_set_alarm" to listOf("{}", """{"hour":7,"minute":5}""", """{"hour":24,"minute":5}""", """{"hour":7,"minute":5,"label":"Up","days":["MON","fri","MON"],"vibrate":true}""", """{"hour":7,"minute":5,"days":["Monday"]}""", """{"hour":7,"minute":5,"vibrate":false}""", """{"hour":7,"minute":5,"days":[]}""", """{"hour":7,"minute":5,"vibrate":"yes"}"""),
            "phone_set_timer" to listOf("{}", """{"seconds":60}""", """{"seconds":60,"label":"Tea"}""", """{"seconds":0}""", """{"seconds":86401}"""),
            "phone_show_alarms" to listOf("{}"),
            "phone_add_calendar_event" to EVENTS, "phone_calendar_bulk_insert" to EVENTS.map { """{"events":[$it]}""" } + listOf("{}", """{"events":[]}""", """{"events":[3]}""", """{"events":[${EVENTS[1]},${EVENTS[4]}]}"""),
        )

        private fun run(steps: String) = """{"commands":[$steps]}"""
        private fun each(item: String, more: String = "") = """{"item":$item,"body":[{"op":"tap","targetText":"@item"},{"op":"back"}]$more}"""
        private fun files(path: String) = listOf("{}", """{"package":"com.chat","path":"/workspace/out/$path"}""", """{"package":"com.chat","path":"/workspace/out/$path","text":"look"}""", """{"package":"com.chat","path":"/etc/x"}""", """{"package":"com.chat","path":"/workspace/../x"}""", """{"package":"chat","path":"/workspace/a"}""", """{"package":"com.chat","path":"/workspace//a"}""")
        private val EVENTS get() = listOf("{}", """{"title":"Lunch","start":"2026-11-02T14:30"}""", """{"title":"Lunch","start":"2026-11-02T14:30","end":"2026-11-02T15:00","location":"Cafe","description":"x"}""", """{"title":"Trip","start":"2026-11-02","allDay":true}""", """{"title":"Lunch","start":"2026-11-02T14:30","end":"2026-11-02T14:00"}""",
            """{"title":"Lunch","start":"tomorrow"}""", """{"title":"Lunch","start":"2026-11-02"}""", """{"title":"Lunch","start":"2026-11-02T14:30:15+02:00"}""", """{"title":"Lunch","start":"2026-11-02T14:30Z"}""", """{"title":"","start":"2026-11-02T14:30"}""", """{"title":"Trip","start":"2026-11-02","end":"2026-11-02","allDay":true}""", """{"title":"L","start":"2026-02-30T10:00"}""")
        private val STEPS get() = listOf(
            """{"op":"tap","targetText":"OK"}""", """{"op":"tap","targetText":"item"}""", """{"op":"tap","x":3,"y":4}""", """{"op":"tap"}""", """{"op":"tap","x":3}""", """{"op":"tap","role":"Button","targetText":"Cancel"}""", """{"op":"type","text":"hey"}""", """{"op":"type","text":"hey","role":"EditText"}""", """{"op":"type","text":"hey","targetText":"Search","pressEnter":true}""",
 """{"op":"clear"}""", """{"op":"clear","role":"EditText"}""", """{"op":"scroll","direction":"down"}""", """{"op":"scroll","direction":"up","amount":2}""", """{"op":"swipe","startX":1,"startY":900,"endX":1,"endY":100}""", """{"op":"swipe","startX":1,"startY":900,"endX":1,"endY":100,"durationMs":300}""",
            """{"op":"key","key":"enter"}""", """{"op":"key","key":"nokey"}""", """{"op":"back"}""", """{"op":"launch","packageName":"com.shop"}""", """{"op":"launch","packageName":"com.shop","cold":true}""", """{"op":"wait","targetText":"OK"}""", """{"op":"wait","targetText":"zzz","timeoutMs":600}""", """{"op":"wait","targetText":"zzz","present":false}""", """{"op":"assert","targetText":"OK"}""", """{"op":"assert","targetText":"zzz","present":false}""",
            """{"op":"back","whenText":"zzz"}""", """{"op":"back","whenText":"OK"}""", """{"op":"observe","whenText":"o"}""", """{"op":"tap","ref":"@e2","snapshotId":"p1"}""",
        )
    }
}
