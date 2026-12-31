package com.shlok.ezer.core.engine.screen.session

import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.engine.screen.EffectTuning
import com.shlok.ezer.core.engine.screen.UntilWait
import com.shlok.ezer.core.engine.screen.sight.LocateResult
import com.shlok.ezer.core.engine.screen.sight.VisionService
import com.shlok.ezer.core.engine.screen.visual.Shots
import com.shlok.ezer.core.engine.tool.StepTimer
import com.shlok.ezer.core.engine.tool.SurfaceLayer
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.learn.replay.Anchors
import com.shlok.ezer.core.learn.replay.Selector
import com.shlok.ezer.core.engine.net.UrlHost
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.run.record.PlaybackCapture
import com.shlok.ezer.core.engine.run.record.TouchMarks
import com.shlok.ezer.core.run.record.PlaybackMark
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.Surface
import com.shlok.ezer.core.screen.uistate.SurfaceFocus
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.FAILURE_MESSAGES
import com.shlok.ezer.core.engine.tool.LOCATED_REF
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Until
import com.shlok.ezer.core.tool.UntilOutcome
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.argStr
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.writesScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** What the model meant by a description. */
sealed interface Described {
    /** [args]: with the ref in place of the description. [note]: for the result. */
    class Resolved(val args: JsonObject, val element: UiElement?, val note: JsonObject? = null) : Described
    class Failed(val result: ToolExecution) : Described
}

/** What the safety checks need to know about an action. [aimed]: the screen the model saw. [seen]: what the picture shows at the point. */
class ActionTarget(val args: JsonObject, val aimed: ScreenSnapshot?, val bySight: Boolean, val seen: String?, val readAgeMs: Long?, private val look: suspend () -> ScreenSnapshot?) {
    /** The screen as it is now. */
    suspend fun now(): ScreenSnapshot? = look()
}

/** The screens of a task, and what happens around each action on them. */
internal class Interfaces(surfaces: List<Surface>, stableRefs: Boolean, private val config: ToolConfig, val shots: Shots, lastRead: () -> String?, sight: VisionService?) : SurfaceLayer {
    val focus = SurfaceFocus(surfaces)
    val sessions: Map<String, ScreenSession> = PictureUse(config.visionEnabled, config.adaptiveVision, config.recordFrames).let { pictures ->
        surfaces.associate { it.id to ScreenSession(it, stableRefs || config.inlineScreen || config.adaptiveVision, pictures, lastRead, shots, sight) }
    }
    private val gate = GateView()

    /** The one an action goes to, or the last one used. */
    val session: ScreenSession get() = sessions.getValue(focus.current.id)

    override val current: String get() = focus.current.id
    override fun enter(id: String?) = focus.enter(id)
    override fun leave(succeeded: Boolean) = focus.leave(succeeded)
    override var captureTargets: Boolean = false

    private fun sessionFor(tool: AgentTool?): ScreenSession = tool?.capability?.let(sessions::get) ?: session

    override fun surfaceOf(tool: AgentTool?): String? = tool?.capability?.takeIf { it in sessions }

    /** A blocked app may still be left by opening another one. */
    suspend fun checkAppAccess(tool: AgentTool?, after: Boolean = false) {
        if (tool == null || tool.capability !in sessions || tool.offScreen || !after && tool.verb in APP_TARGET_VERBS) return
        sessionFor(tool).checkAppAccess(after)
    }

    override fun misaimed(tool: AgentTool, args: JsonObject, tools: ToolIndex): ToolExecution? {
        val id = args.argStr("snapshotId") ?: return null
        val here = surfaceOf(tool)?.let(sessions::getValue) ?: return null
        shots.idAsSnapshot(args)?.let { return it }
        if (here.owns(id)) return null
        val owner = sessions.values.firstOrNull { it !== here && it.owns(id) } ?: return null
        val instead = tools.counterpart(tool.name, owner.surface.id) ?: owner.surface.family.tool("observe")
        return fail("wrong_surface", Feedback.format(
            "wrong_surface", "id" to id, "owner" to owner.surface.id, "tool" to tool.name, "surface" to here.surface.id, "instead" to instead, "observe" to here.surface.family.tool("observe"),
        ))
    }

    private class Prep(val session: ScreenSession, val probe: EffectProbe?, val reads: Int, val aim: Pair<UiElement?, List<Int>?>, val frame: ByteArray?, val mark: PlaybackMark?)

    override suspend fun around(tool: AgentTool, args: JsonObject, inlineScreen: Boolean, body: suspend (reportsEffect: Boolean) -> ToolExecution): ToolExecution {
        if (tool.capability !in sessions) return body(false)
        val prep = prepare(tool, args)
        val done = try { body(prep.probe != null) } finally { prep.session.probeDone() }
        return finish(tool, args, prep, done, inlineScreen)
    }

    private suspend fun prepare(tool: AgentTool, args: JsonObject): Prep {
        val s = sessionFor(tool)
        gate.capture = if (captureTargets && tool.routable) gate.captureTarget(s, tool.verb, args) else null
        val reads = s.reads
        val probe = if (tool.reportsEffect) s.probe(args.argStr("snapshotId")) else null.also { s.clearPrimed() }
        val aim = if (probe == null) null to null else aim(s, tool.verb, args, probe.before)
        val recorded = config.recordFrames && tool.writesScreen
        return Prep(s, probe, reads, aim, if (recorded) s.playbackFrame() else null, if (recorded) mark(s, tool.verb, args, probe?.before) else null)
    }

    private fun mark(s: ScreenSession, verb: Verb, args: JsonObject, before: ScreenSnapshot?): PlaybackMark? {
        val checked = gate.gateArgs(s, verb, args)
        val shown = gate.snapshotFor(s, args) ?: before
        return TouchMarks.of(verb, checked, args.argStr("ref")?.let { ref -> shown?.elements?.firstOrNull { it.ref == ref } }, shown)
    }

    override fun skip() { gate.capture = null }

    private suspend fun finish(tool: AgentTool, args: JsonObject, prep: Prep, done: ToolExecution, inlineScreen: Boolean): ToolExecution {
        val s = prep.session
        val worked = done.content["ok"] == JsonPrimitive(true)
        val acted = tool.writesScreen && done.content.argStr("error") != "invalid_arguments"
        var r = done
        if (worked && tool.showsScreenAfter) r = (if (inlineScreen) s.withScreen(r) else null) ?: if (config.visionEnabled && !config.adaptiveVision) s.withFrame(r) else r
        if (worked && prep.probe != null) {
            r = s.withEffect(r, prep.probe, tool.verb, prep.reads, prep.aim.first, prep.aim.second, if (tool.verb == Verb.TypeText) args.argStr("text") else null)
        }
        s.clearPrimed()
        if (worked && prep.probe != null && tool.verb != Verb.LaunchApp && tool.verb != Verb.Navigate) place(prep.probe.before)?.let { (key, name) -> r = r.with(record = JsonObject(r.record + (key to JsonPrimitive(name)))) }
        if (acted) s.clearLocated()
        if (acted && config.recordFrames) r = r.with(playback = PlaybackCapture(prep.frame, r.frame ?: r.images.lastOrNull() ?: s.playbackFrame(), prep.mark.takeIf { worked }))
        return r
    }

    private fun place(before: ScreenSnapshot?): Pair<String, String>? {
        val web = before?.web ?: return (before?.packageName ?: before?.unreadableApp)?.let { "actionApp" to it }
        return UrlHost.of(web.url)?.let { "actionSite" to it }
    }

    /** The element an action is for, or the area around its point. */
    private fun aim(s: ScreenSession, verb: Verb, args: JsonObject, before: ScreenSnapshot?): Pair<UiElement?, List<Int>?> {
        val ref = args.argStr("ref")
        if (ref != null && !LOCATED_REF.matches(ref)) {
            val e = gate.snapshotFor(s, args)?.elements?.firstOrNull { it.ref == ref }
            return e to e?.bounds
        }
        val at = gate.gateArgs(s, verb, args)
        fun n(key: String) = (at[key] as? JsonPrimitive)?.intOrNull
        val x = n("x")
        val y = n("y")
        if (x != null && y != null) {
            val r = EffectTuning.POINT_REGION
            return null to listOf(x - r, y - r, x + r, y + r).map { it.coerceIn(0, 999) }
        }
        val field = if (verb == Verb.TypeText || verb == Verb.ClearText) before?.elements?.firstOrNull { it.editable && it.focused } else null
        return field to field?.bounds
    }

    /** Finds what the model names in words. Null when it names nothing. */
    suspend fun described(tool: AgentTool?, args: JsonObject): Described? {
        if (tool == null || tool.verb != Verb.Tap && tool.verb != Verb.TypeText || tool.capability !in sessions) return null
        fun wrong(why: String) = Described.Failed(fail("invalid_arguments", why))
        val text = args.argStr("element")?.trim()
        if (text == null) return if ("role" in args) wrong("role: only used together with element") else null
        val both = CONFLICTS.filter { it in args }
        if (both.isNotEmpty()) return wrong("element: give either element or ${both.first()}, not both")
        val s = sessionFor(tool)
        val field = tool.verb == Verb.TypeText
        val screen = withTimeoutOrNull(LOOK_MS) { s.look() } ?: return Described.Failed(fail("screen_unavailable", Feedback["screen_unavailable"]))
        if (screen.web?.dialog != null) return Described.Failed(fail("dialog_open", FAILURE_MESSAGES.getValue("dialog_open")))
        val rest = JsonObject(args - "element" - "role")
        return when (val m = DescribedTarget.match(screen.elements, ElementQuery(text, args.argStr("role"), field))) {
            is DescribedMatch.Found -> {
                s.prime(screen)
                Described.Resolved(
                    JsonObject(rest + mapOf("ref" to JsonPrimitive(m.element.ref), "snapshotId" to JsonPrimitive(screen.snapshotId))), m.element,
                    if (m.exact) null else buildJsonObject { put("resolvedFrom", text); put("matched", m.element.name); put("matchedRef", m.element.ref); put("snapshotId", screen.snapshotId) },
                )
            }
            is DescribedMatch.Ambiguous -> {
                s.clearPrimed()
                fun where(e: UiElement) = listOfNotNull("at ${e.bounds}", DescribedTarget.neighbour(e, screen.elements)?.let { "near \"$it\"" }).joinToString(" ")
                val listed = m.candidates.take(LISTED).joinToString("; ") { e ->
                    listOfNotNull(e.ref, e.role, "\"${e.name}\"", where(e), if (DescribedTarget.usable(e, field)) null else "(not actionable)").joinToString(" ")
                }
                Described.Failed(fail("element_ambiguous", Feedback.format("described.ambiguous", "count" to m.candidates.size, "text" to text, "candidates" to listed, "snapshot" to screen.snapshotId)))
            }
            DescribedMatch.None -> {
                s.clearPrimed()
                if (field && s.locator != null && (s.treeBlind(screen) || screen.elements.any { it.name.trim().equals(text.trim(), ignoreCase = true) && !it.role.equals(BUTTON, ignoreCase = true) })) bySight(s, rest, text)
                else Described.Failed(fail("element_not_found", Feedback.format("described.none", "text" to text, "role" to args.argStr("role")?.let { " with role $it" }.orEmpty(), "observe" to s.surface.family.tool("observe"))))
            }
        }
    }

    private suspend fun ScreenSession.look(): ScreenSnapshot? {
        // The model does not get to see this one, so what it was shown stays out of date.
        val was = stale
        return try { snapshot().also { if (was) movedByEzer() } } catch (e: CancellationException) { throw e } catch (e: AppAccessDenied) { throw e } catch (_: Exception) { null }
    }

    /** A box the element list leaves out is looked for in the picture. */
    private suspend fun bySight(s: ScreenSession, args: JsonObject, text: String): Described = when (val r = s.locator!!.locate(text, null)) {
        is LocateResult.Found -> {
            s.locatedInfo[r.ref] = Located(text, null, r.seen, r.unverified)
            Described.Resolved(
                JsonObject(args + mapOf("ref" to JsonPrimitive(r.ref), "snapshotId" to JsonPrimitive(r.snapshotId))), null,
                buildJsonObject { put("resolvedFrom", text); put("foundBySight", true); r.seen?.let { put("seen", it) } },
            )
        }
        is LocateResult.NotFound -> Described.Failed(fail("element_not_found", Feedback.format("described.not_seen", "text" to text, "reason" to r.reason, "next" to if (r.reason in SIGHT_MISSED) Feedback["described.not_seen.retry"] else r.message)))
    }

    /** What the model has read lately, on every screen. */
    fun recent(): List<ScreenSnapshot> = sessions.values.flatMap { it.recentSnapshots }

    fun actionTarget(tool: AgentTool?, args: JsonObject): ActionTarget {
        val s = sessionFor(tool)
        val verb = tool?.verb
        return ActionTarget(
            if (verb == null) args else gate.gateArgs(s, verb, args), gate.snapshotFor(s, args), verb != null && gate.visionSourced(s, verb, args), verb?.let { gate.confirmedSeen(s, it, args) },
            args.argStr("snapshotId")?.let { id -> sessions.values.firstNotNullOfOrNull { it.readAt[id] } }?.let { s.now() - it },
        ) { withTimeoutOrNull(LOOK_MS) { s.peek() } }
    }

    fun snapshotFor(tool: AgentTool?, args: JsonObject): ScreenSnapshot? = gate.snapshotFor(sessionFor(tool), args)

    override fun portRecord(tool: AgentTool?, args: JsonObject): JsonObject = gate.portRecord(sessionFor(tool), args)

    /** What the last action was done on, and what stood around it. Null when it was none, or [captureTargets] is off. */
    fun lastActionTarget(): Pair<Selector?, Anchors>? = gate.capture?.let { it.target to it.before }

    fun lastActionProtected(): Boolean = gate.capture?.snapshot?.protected == true

    fun anchorsAfter(s: ScreenSnapshot): Anchors? = gate.anchorsAfter(s)

    suspend fun peek(): ScreenSnapshot? = session.peek()

    override suspend fun settle(timeoutMs: Long) { StepTimer.settle { session.screen.waitStable(timeoutMs) } }

    override suspend fun visibleText(): List<String> = session.peek()?.elements.orEmpty().filterNot { it.secret }.map { it.name }

    override suspend fun waitUntil(until: Until, clock: () -> Long, interrupted: () -> Boolean): UntilOutcome = StepTimer.settle { UntilWait(session.screen, session::peek, clock, interrupted).run(until) }

    override suspend fun imageNow(): Pair<ByteArray, Int>? = if (config.visionEnabled) session.currentFrame() else null

    override suspend fun viewNow(): com.shlok.ezer.core.engine.tool.Glance? = if (config.visionEnabled && session.somethingOpen()) session.currentView(rechecked = !config.adaptiveVision) else null

    override fun setVisible(ids: Set<String>) = sessions.values.forEach { it.visible = ids }

    override suspend fun mode(): String? = focus.current.mode?.invoke()

    companion object {
        /** A busy phone may need long for one look. Without it a risky action is not checked against the screen. */
        private const val LOOK_MS = 20_000L
        private const val LISTED = 6
        private const val BUTTON = "Button"
        private val CONFLICTS = listOf("ref", "snapshotId", "x", "y")
        private val SIGHT_MISSED = setOf("not_found", "name_mismatch", "not_confirmed", "unverified_grounding", "vision_unavailable")
        private val APP_TARGET_VERBS = setOf(Verb.LaunchApp, Verb.OpenLink, Verb.ShareText, Verb.SetAlarm, Verb.SetTimer, Verb.ShowAlarms, Verb.AddCalendarEvent)

        /** Gives the tools of [ctx] their screens. */
        fun attach(ctx: ToolContext, surfaces: List<Surface>, stableRefs: Boolean, sight: VisionService? = null): Interfaces =
            Interfaces(surfaces, stableRefs, ctx.config, ctx.shots, { ctx.evidence.recentReads.lastOrNull() }, sight).also { ctx[INTERFACES] = it }
    }
}
