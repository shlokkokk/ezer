package com.shlok.ezer.core.engine.screen.session

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.device.access.AppAccessPolicy
import com.shlok.ezer.core.device.access.AppAccessState
import com.shlok.ezer.core.engine.phone.PHONE_FAMILY
import com.shlok.ezer.core.engine.screen.sight.VisionService
import com.shlok.ezer.core.engine.screen.tools.ScreenTool
import com.shlok.ezer.core.engine.web.WEB_FAMILY
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.OpenedElsewhere
import com.shlok.ezer.core.screen.uistate.PageDialog
import com.shlok.ezer.core.engine.screen.ScreenCheck
import com.shlok.ezer.core.screen.uistate.ScreenDiagnosis
import com.shlok.ezer.core.engine.screen.ScreenState
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.Surface
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiStates
import com.shlok.ezer.core.screen.uistate.Verification
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import com.shlok.ezer.core.screen.uistate.WebInfo
import com.shlok.ezer.core.screen.vision.FRAME_A
import com.shlok.ezer.core.screen.vision.FRAME_B
import com.shlok.ezer.core.screen.vision.JvmTestImageOps
import com.shlok.ezer.core.screen.visual.FrameGrid
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.SurfaceLayer
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Until
import com.shlok.ezer.core.tool.execute
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.screen.uistate.Described as OldDescribed
import com.shlok.ezer.core.screen.uistate.Interfaces as OldInterfaces
import com.shlok.ezer.core.screen.uistate.tools.ScreenTool as OldScreenTool
import com.shlok.ezer.core.screen.vision.VisionService as OldVisionService

/** The same screens and the same calls through the engine as it was and as it is. What the model gets and what the phone is asked have to be the same, in the same order and at the same time. */
class ScreenOldNewTest {
    private class World(seed: Int, val now: () -> Long, val log: MutableList<String>, val web: Boolean, name: String) {
        val r = Random(seed)
        private val tag = name
        private val sluggish = seed % 5 == 0
        var shown = screen()
        private var picture = FRAME_A
        private var count = 0
        var access: AppAccessState = AppAccessState()

        private fun element(i: Int): UiElement {
            val x = r.nextInt(0, 800)
            val y = r.nextInt(0, 900)
            val edit = r.nextInt(6) == 0
            return UiElement(
                "@e${i + 1}", if (edit) "edit" else listOf("button", "Button", "text", "list").random(r), WORDS.random(r), (x + 80) * 1080 / 1000, (y + 30) * 2400 / 1000, listOf(x, y, x + 160, y + 60),
                listOf(null, null, "a:id/x", "a:id/y").random(r), r.nextInt(3) > 0, edit, r.nextInt(12) == 0, hint = edit && r.nextInt(3) == 0, focused = edit && r.nextBoolean(), secret = r.nextInt(25) == 0,
                placeholder = if (edit) listOf(null, "Search", "Message").random(r) else null, states = if (r.nextInt(8) == 0) setOf(UiStates.DISABLED) else emptySet(), href = if (web && r.nextInt(4) == 0) "https://a.example/${r.nextInt(3)}" else null,
                longClickable = r.nextInt(6) == 0,
            ).let { if (it.secret && "limit" in it.name) it.copy(name = "Pin") else it }
        }

        fun screen(): ScreenSnapshot {
            val pkg = if (web) "a.example" else listOf("com.a", "com.a", "com.b").random(r)
            val s = ScreenSnapshot("x", pkg, List(listOf(0, 1, 2, 3, 6, 8, 12).random(r), ::element), 1080, 2400, changedDuringRead = r.nextInt(8) == 0)
            if (web) return s.copy(web = WebInfo("https://a.example/${r.nextInt(3)}", listOf("Title", "", "Two\nlines").random(r), "t1", 200, dialog = if (r.nextInt(12) == 0) PageDialog("prompt", "Your\nname?", "x") else null).let { w -> listOf(0, 0, 0, 4).random(r).let { w.copy(truncated = it > 0, omitted = it) } })
            return when (r.nextInt(20)) {
                0 -> s.copy(protected = true)
                1 -> s.copy(hasWindow = false, packageName = null, elements = emptyList())
                2 -> s.copy(unreadableApp = "com.b", packageName = null, elements = emptyList())
                3 -> s.copy(captureError = "display_capture_unavailable")
                5 -> s.copy(unreadableApp = "com.b")
                6 -> s.copy(unreadableApp = "com.b", captureError = "display_capture_unavailable", elements = emptyList())
                7 -> s.copy(hasWindow = false, packageName = s.packageName.takeIf { r.nextBoolean() })
                4 -> s.copy(opened = OpenedElsewhere("com.c", "C", pulledBack = r.nextBoolean()))
                else -> s
            }
        }

        fun step() {
            when (r.nextInt(6)) {
                0 -> { shown = screen(); picture = if (r.nextBoolean()) FRAME_A else FRAME_B }
                1 -> if (shown.elements.isNotEmpty()) shown = shown.copy(elements = shown.elements.dropLast(1) + element(20))
                2 -> shown = shown.copy(changedDuringRead = r.nextBoolean())
                else -> Unit
            }
        }

        private fun outcome(): ActionResult = when (r.nextInt(8)) {
            0 -> ActionResult.Failed(listOf("ref_expired", "no_focus", "Something broke", "own_app").random(r), listOf(null, "Try later.").random(r))
            1 -> ActionResult.Ok(changed = true, appSwitched = "com.b", switchedByTarget = r.nextBoolean())
            2 -> ActionResult.Ok(changed = listOf(null, true, false).random(r), opened = OpenedElsewhere("com.c", listOf(null, "C").random(r), r.nextBoolean(), picker = r.nextInt(3) == 0, needsUser = r.nextInt(3) == 0, closed = r.nextInt(5) == 0, byUser = r.nextInt(5) == 0))
            3 -> ActionResult.Ok(changed = r.nextBoolean(), relocated = true, relocatedTo = listOf(null, "Other").random(r), hint = listOf(null, "By the way.").random(r), settled = listOf(null, true, false).random(r), coveredBy = listOf(null, "com.z").random(r))
            4 -> ActionResult.Ok(verification = Verification.entries.random(r), secret = r.nextBoolean(), changed = listOf(null, true).random(r))
            5 -> ActionResult.Ok(inProfile = listOf(null, "main", "other").random(r), profileUser = listOf(null, 0, 10).random(r), requestedUser = listOf(null, 0, 10).random(r))
            else -> ActionResult.Ok(changed = listOf(null, true, false).random(r))
        }

        private suspend fun act(what: String): ActionResult { say(what); return outcome().also { if (it is ActionResult.Ok) step() } }
        private fun say(what: String) { log += "$tag ${now()} $what" }
        private suspend fun slow() { if (sluggish && r.nextInt(6) == 0) delay(r.nextLong(200, 4_000)) }
        private fun fails(what: String) { say(what); if (r.nextInt(60) == 0) error("broken") }
        private fun ScreenSnapshot.told() = "$packageName $unreadableApp $protected $captureError ${elements.map { "${it.role}:${it.name}" + if (it.secret) "*" else "" }}"

        val port: ScreenPort = object : ScreenPort by FakeScreen() {
            override val appAccess = AppAccessPolicy { access }
            override suspend fun checkAppAccess() { say("access"); if (r.nextInt(80) == 0) throw AppAccessDenied("app_blocked", "com.b") }
            override suspend fun snapshot(): ScreenSnapshot { fails("snapshot ${shown.told()}"); return shown.copy(snapshotId = "port${++count}") }
            override suspend fun peek(): ScreenSnapshot { fails("peek ${shown.told()}"); slow(); return shown.copy(snapshotId = "peek${++count}") }
            override suspend fun screenshotPng(): ByteArray? { say("png"); return picture.takeIf { r.nextInt(15) > 0 } }
            override suspend fun isProtected(): Boolean { say("isProtected"); return shown.protected || r.nextInt(30) == 0 }
            override suspend fun checkScreen(): ScreenCheck? {
                say("check")
                if (r.nextInt(3) == 0) return null
                return ScreenCheck(
                    ScreenState.entries.random(r), listOf(null, "com.a").random(r), r.nextBoolean(), listOf(null, "access_blocked", "captcha", ScreenDiagnosis.UNSUPPORTED_BROWSER).random(r),
                    listOf(null, ScreenDiagnosis.NO_WINDOW, ScreenDiagnosis.UNREADABLE_WINDOW, ScreenDiagnosis.DISPLAY_CAPTURE).random(r),
                )
            }
            override suspend fun frameGrid(): FrameGrid? { say("grid"); slow(); return if (r.nextInt(3) == 0) null else FrameGrid(24, 48, IntArray(24 * 48) { shown.elements.size * 9 }) }
            override suspend fun readVisibleText(): List<VisibleTextLine>? {
                fails("ocr")
                if (r.nextInt(10) == 0) delay(6_000)
                if (r.nextInt(5) == 0) return null
                return List(r.nextInt(5)) { i -> VisibleTextLine(WORDS.random(r), listOf(10 * i, 100 * i, 10 * i + 200, 100 * i + 40), 0.9f) }
            }
            override suspend fun waitStable(timeoutMs: Long): Boolean { say("waitStable $timeoutMs"); step(); delay(if (r.nextInt(6) == 0) timeoutMs else 100); return true }
            override suspend fun awaitChange(timeoutMs: Long): Boolean { say("awaitChange $timeoutMs"); step(); delay(timeoutMs); return true }
            override suspend fun tapRef(ref: String, snapshotId: String) = act("tapRef $ref $snapshotId")
            override suspend fun tapXY(x: Int, y: Int) = act("tapXY $x $y")
            override suspend fun doubleTapRef(ref: String, snapshotId: String) = act("doubleTapRef $ref $snapshotId")
            override suspend fun doubleTapXY(x: Int, y: Int) = act("doubleTapXY $x $y")
            override suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long) = act("longPressRef $ref $snapshotId $holdMs")
            override suspend fun longPressXY(x: Int, y: Int, holdMs: Long) = act("longPressXY $x $y $holdMs")
            override suspend fun typeText(ref: String?, snapshotId: String?, text: String) = act("typeText $ref $snapshotId $text")
            override suspend fun typeAt(x: Int, y: Int, text: String) = act("typeAt $x $y $text")
            override suspend fun clearText(ref: String?, snapshotId: String?) = act("clearText $ref $snapshotId")
            override suspend fun clearAt(x: Int, y: Int) = act("clearAt $x $y")
            override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean) = act("scroll $ref $snapshotId $down")
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = act("swipe $x1 $y1 $x2 $y2 $durationMs")
            override suspend fun back() = act("back")
            override suspend fun pressKey(keyCode: Int) = act("key $keyCode")
        }
    }

    /** What the old and the new layer have in common, under one name. */
    private class Side(
        val tools: List<AgentTool>, val layer: (ToolContext, List<Surface>, Boolean) -> SurfaceLayer, val vision: OldVisionService?,
        val described: suspend SurfaceLayer.(AgentTool, JsonObject) -> Pair<JsonObject, String>, val report: suspend SurfaceLayer.(AgentTool, JsonObject) -> String, val access: suspend SurfaceLayer.(AgentTool, Boolean) -> Unit,
        val aside: suspend SurfaceLayer.(Int) -> String, val textOnly: suspend SurfaceLayer.(suspend () -> ToolExecution) -> ToolExecution,
    )

    private fun replies(seed: Int): FakeModel {
        val r = Random(seed)
        return FakeModel(*Array(80) {
            val text = when (r.nextInt(6)) {
                0 -> "null"
                1 -> "Yes"
                2 -> "No"
                else -> r.nextInt(800).let { x -> r.nextInt(900).let { y -> """{"bbox_2d":[$x,$y,${x + 160},${y + 60}],"seen":"${WORDS.random(r)}"}""" } }
            }
            ModelReply(listOf(Part.Text(text)), StopReason.EndTurn, null)
        }, groundingVerified = r.nextBoolean())
    }

    private fun show(t: ToolExecution): String = "${t.content} changed=${t.changed} frame=${t.frame?.size} images=${t.images.map { it.size }} ids=${t.imageIds} record=${t.record} elements=${t.screenElements} place=${t.place} " +
        "observations=${t.observations} wait=${t.waitMs} follow=${t.followUpTools} played=${t.playback?.let { "${it.before?.size} ${it.after?.size} ${it.mark}" }}"

    private suspend fun play(seed: Int, side: Side, now: () -> Long): List<String> {
        val r = Random(seed)
        val log = ArrayList<String>()
        val start = now()
        val worlds = listOf(World(seed, { now() - start }, log, false, "phone"), World(seed + 1, { now() - start }, log, true, "web"))
        val vision = r.nextInt(3) > 0
        val seen = r.nextBoolean()
        val inline = r.nextInt(3) > 0
        val config = ToolConfig(
            seen, null, r.nextInt(3) == 0, side.vision.takeIf { vision }, inline, seen && r.nextInt(3) == 0, null, null, null, null, JvmTestImageOps,
            saveScreenshot = if (r.nextBoolean()) ({ path, _ -> path }) else null,
        )
        val stable = r.nextBoolean()
        lateinit var layer: SurfaceLayer
        val surfaces = worlds.zip(listOf(PHONE_FAMILY, WEB_FAMILY)).map { (w, f) -> Surface(f, w.port, { "$it!" }, "") }
        val d = ToolDispatcher(emptyList(), side.tools, emptyList(), config, { ctx -> side.layer(ctx, surfaces, stable).also { layer = it } })
        d.captureTargets = r.nextBoolean()
        val refs = ArrayList<Pair<String, String>>()
        repeat(7) { i ->
            d.ctx.shots.step = i
            val tool = side.tools.random(r)
            var args = Json.parseToJsonElement(arguments(tool.def.name.substringAfter('_'), refs, r)).jsonObject
            log += "== ${tool.def.name} $args"
            if (r.nextInt(5) == 0) worlds.forEach { it.shown = it.screen() }
            if (r.nextInt(12) == 0) worlds.forEach { it.access = AppAccessState(revision = r.nextLong(3)) }
            try {
                side.access(layer, tool, false)
                val (resolved, note) = side.described(layer, tool, args)
                log += "described $note"
                if (note.startsWith("failed")) { layer.skip(); return@repeat }
                args = resolved
                d.misaimed(tool.def.name, args)?.let { log += "misaimed ${it.content}"; return@repeat }
                log += "target ${side.report(layer, tool, args)}"
                d.aim(tool.def.name, args)
                val act = suspend { d.execute(Part.ToolCall("c$i", tool.def.name, args.toString())) }
                // The steps of phone_run and phone_do_each run like this.
                val t = if (r.nextInt(4) == 0) side.textOnly(layer) { log += "text only"; act() } else act()
                d.release(t.content["ok"].toString() == "true")
                log += show(t)
                log += "last ${side.report(layer, tool, args)} ${d.portRecord(tool.def.name, args)}"
                PAIR.findAll(t.content.toString()).forEach { refs += it.groupValues[1] to it.groupValues[2] }
                SNAPSHOT.findAll(t.content.toString()).lastOrNull()?.let { s -> REF.findAll(t.content.toString()).take(3).forEach { refs += it.groupValues[1] to s.groupValues[1] } }
                if (r.nextInt(4) == 0) r.nextInt(8).takeIf { n -> n != 2 || worlds.none { w -> w.shown.elements.any { it.secret } } }?.let { n -> log += "aside $n"; log += side.aside(layer, n) }
            } catch (e: AppAccessDenied) {
                log += "denied ${e.code}"
            }
            log += "at ${now() - start}"
        }
        return log + d.ctx.shots.recalls.map { "${it.id} ${it.step} ${it.app} ${it.png?.size} ${it.elementsText}" } + d.ctx.evidence.actionLog
    }

    private fun arguments(base: String, refs: List<Pair<String, String>>, r: Random): String {
        val ref = if (refs.isEmpty() || r.nextInt(8) == 0) "@e${r.nextInt(1, 5)}" to "port${r.nextInt(1, 5)}" else refs.takeLast(6).random(r)
        val byRef = """"ref":"${ref.first}","snapshotId":"${ref.second}""""
        val point = """"x":${r.nextInt(1000)},"y":${r.nextInt(1000)}"""
        val words = """"element":"${WORDS.random(r)}"""" + if (r.nextInt(4) == 0) ""","role":"button"""" else ""
        fun pick(vararg s: String) = s.toList().random(r)
        return when (base) {
            "screenshot" -> pick("{}", """{"savePath":"/workspace/a.png"}""")
            "describe" -> """{"task":"look","reason":"why"}"""
            "find_visually" -> pick("""{"target":"the ${WORDS.random(r)} button"}""", """{"target":"it","text":"${WORDS.random(r).ifBlank { "Send" }}"}""")
            "tap" -> pick("{$byRef}", "{$byRef}", "{$point}", """{$point,"target":"Thing"}""", "{$words}", "{$words}", """{$byRef,"clicks":2}""", """{$point,"holdMs":600}""", """{"x":5}""", "{}", """{$byRef,$point}""", """{$byRef,"holdMs":700}""", """{"role":"button"}""", """{$words,$point}""")
            "scroll" -> pick("""{"direction":"down"}""", """{"direction":"up","amount":2}""", """{"direction":"left"}""", """{"direction":"down","amount":3}""", """{"direction":"right","amount":9,$point}""", """{"direction":"down",$point}""", """{"direction":"over"}""", """{"direction":"down","x":4}""")
            "swipe" -> """{"startX":${r.nextInt(1000)},"startY":10,"endX":500,"endY":${r.nextInt(1000)}}"""
            "type_text" -> pick("""{"text":"Hello"}""", """{"text":"Send","pressEnter":true}""", """{"text":"Hello",$byRef}""", """{"text":"Hello","pressEnter":true,$byRef}""", """{"text":"Hello",$point}""", """{"text":"Hello",$words}""", """{"text":"Hello",$words}""", """{"text":""}""", """{"text":" "}""")
            "clear_text" -> pick("{}", "{$byRef}", "{$point}")
            "press_key" -> pick("""{"key":"KEYCODE_ENTER"}""", """{"key":"66"}""", """{"key":"KEYCODE_VOLUME_UP"}""", """{"key":"nope"}""")
            else -> "{}"
        }
    }

    private fun old(seed: Int) = Side(
        OldScreenTool.of(PHONE_FAMILY) + OldScreenTool.of(WEB_FAMILY), { ctx, s, stable -> OldInterfaces.attach(ctx, s, stable) }, OldVisionService(listOf(replies(seed)), JvmTestImageOps),
        { tool, args ->
            when (val m = (this as OldInterfaces).described(tool, args)) {
                null -> args to "none"
                is OldDescribed.Resolved -> m.args to "found ${m.element} ${m.note}"
                is OldDescribed.Failed -> args to "failed ${m.result.content}"
            }
        },
        { tool, args -> (this as OldInterfaces).actionTarget(tool, args).let { "${it.args} ${it.aimed} ${it.bySight} ${it.seen} ${it.readAgeMs != null}" } + " ${lastActionTarget()} ${lastActionProtected()} ${recent().map { it.snapshotId }}" },
        { tool, after -> (this as OldInterfaces).checkAppAccess(tool, after) },
        { n ->
            this as OldInterfaces
            when (n) {
                0 -> viewNow()?.let { "${it.content} ${it.image?.size} ${it.imageId} ${it.observations}" }.toString()
                1 -> imageNow()?.let { "${it.first.size} ${it.second}" }.toString()
                2 -> visibleText().toString()
                3 -> setVisible(recent().drop(1).map { it.snapshotId }.toSet()).toString()
                4 -> session.freshLook(true).let { "${it.observations} ${it.image?.size} ${it.protected}" }
                5 -> actionTarget(null, JsonObject(emptyMap())).now().toString()
                6 -> peek()?.let(::anchorsAfter).toString()
                else -> session.movedByEzer().toString() + session.stale + session.reads
            }
        },
        { act -> (this as OldInterfaces).session.textOnly { act() } },
    )

    private fun new(seed: Int): Side = VisionService(listOf(replies(seed)), JvmTestImageOps).let { sight ->
        Side(
            ScreenTool.of(PHONE_FAMILY) + ScreenTool.of(WEB_FAMILY), { ctx, s, stable -> Interfaces.attach(ctx, s, stable, sight.takeIf { ctx.config.vision != null }) }, OldVisionService(listOf(FakeModel()), JvmTestImageOps),
            { tool, args ->
                when (val m = (this as Interfaces).described(tool, args)) {
                    null -> args to "none"
                    is Described.Resolved -> m.args to "found ${m.element} ${m.note}"
                    is Described.Failed -> args to "failed ${m.result.content}"
                }
            },
            { tool, args -> (this as Interfaces).actionTarget(tool, args).let { "${it.args} ${it.aimed} ${it.bySight} ${it.seen} ${it.readAgeMs != null}" } + " ${lastActionTarget()} ${lastActionProtected()} ${recent().map { it.snapshotId }}" },
            { tool, after -> (this as Interfaces).checkAppAccess(tool, after) },
            { n ->
                this as Interfaces
                when (n) {
                    0 -> viewNow()?.let { "${it.content} ${it.image?.size} ${it.imageId} ${it.observations}" }.toString()
                    1 -> imageNow()?.let { "${it.first.size} ${it.second}" }.toString()
                    2 -> visibleText().toString()
                    3 -> setVisible(recent().drop(1).map { it.snapshotId }.toSet()).toString()
                    4 -> session.freshLook(true).let { "${it.observations} ${it.image?.size} ${it.protected}" }
                    5 -> actionTarget(null, JsonObject(emptyMap())).now().toString()
                    6 -> peek()?.let(::anchorsAfter).toString()
                    else -> session.movedByEzer().toString() + session.stale + session.reads
                }
            },
            { act -> (this as Interfaces).session.textOnly { act() } },
        )
    }

    /** Random ids get a fixed name, in the order they come up. */
    private fun plain(lines: List<String>): List<String> {
        val names = LinkedHashMap<String, String>()
        return lines.map { l -> CLOCK.replace(UUID.replace(l) { names.getOrPut(it.value) { "loc${names.size}" } }, "") }
    }

    @Test fun theModelAndThePhoneNoticeNothing() = runTest {
        var bySight = 0
        var hidden = 0
        for (seed in 0 until RUNS) {
            val old = plain(play(seed, old(seed)) { currentTime })
            val new = plain(play(seed, new(seed)) { currentTime })
            if (old == new) continue
            val at = old.indices.firstOrNull { old[it] != new.getOrNull(it) } ?: old.size
            val before = old.take(at)
            val now = new.getOrNull(at).toString()
            val said = listOf(old, new).map { log -> log.drop(maxOf(0, at - 1)).firstOrNull { it.startsWith("described") }.orEmpty() }
            when {
                // Looking for something in the picture takes fewer questions now, SightOldNewTest compares that.
                "find_visually" in before.lastOrNull { it.startsWith("==") }.orEmpty() || said.any { "by sight" in it || "foundBySight" in it } -> bySight++
                // The name of a password field is not written down any more.
                now.startsWith("step ") && "(@" in now -> hidden++
                // What a password field shows stays hidden, also once the app no longer marks it as one.
                "\"readback\":\"(hidden)\"" in now -> hidden++
                // So it is not known either whether it was cleared, and one more look is taken.
                before.last { it.startsWith("==") }.let { "clear_text" in it || "type_text" in it } && " peek " in now && old.getOrNull(at).orEmpty().contains("\"readbackMatches\":true") -> hidden++
                // The text next to look-alikes is never taken from a password field any more.
                "element_ambiguous" in now && "*" in before.last { "snapshot " in it } -> hidden++
                else -> assertEquals("seed $seed\n" + before.takeLast(14).joinToString("\n") { it.take(300) }, old.getOrNull(at).toString(), now)
            }
        }
        assertTrue("$bySight and $hidden of $RUNS left out", bySight < RUNS / 4 && hidden < RUNS / 50)
    }

    @Test fun theToolsLookTheSameToTheModel() {
        fun words(t: AgentTool) = listOf(
            t.def.name, t.description, t.params, t.verb, t.risk, t.gateTarget, t.label, t.batchable, t.routable, t.sandboxCallable, t.showsScreenAfter, t.reportsEffect, t.logged, t.wideTarget, t.yieldsToSteer, t.offScreen,
            t.concurrency, t.entry, t.composite, t.withScreens, t.promptFile, t.capability,
        ).joinToString("\n")
        for (f in listOf(PHONE_FAMILY, WEB_FAMILY)) assertEquals(OldScreenTool.of(f).map(::words), ScreenTool.of(f).map(::words))
    }

    private companion object {
        const val RUNS = 1_500
        val WORDS = listOf("Send", "Send now", "Search", "Settings", "Follow", "12:30", "", " ", "Daily limit reached", "Item 3", "Message", "Two\nlines", "Photos", "Albums")
        val UUID = Regex("loc_[0-9a-f-]{36}")
        val CLOCK = Regex("atMs=\\d+")
        val PAIR = Regex("\"ref\":\"(@v\\d+)\",\"snapshotId\":\"([^\"]+)\"")
        val SNAPSHOT = Regex("\"snapshotId\":\"([^\"]+)\"")
        val REF = Regex("\"ref\":\"(@e\\d+)\"")
    }
}
