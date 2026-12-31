package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.engine.screen.session.interfaces
import com.shlok.ezer.core.engine.tool.StepTimer
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.engine.web.number
import com.shlok.ezer.core.learn.replay.Anchors
import com.shlok.ezer.core.learn.replay.effectiveWrite
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.StepTiming
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import com.shlok.ezer.core.tool.Risk as ToolRisk

/** A step that ran, as the record tells it. [outward]: it sent something. */
internal class RanStep(
    val call: Part.ToolCall, val args: JsonObject, val verb: Verb?, val number: Int, val rules: CallerRules, val exec: ToolExecution, val content: JsonObject,
    val durationMs: Long, val outward: Boolean, val offScreen: Boolean,
)

/** Writes down what came of a step: the result, its pictures, a line for the summary, and what a route can be learned from. */
internal class StepRecords(private val tools: ToolDispatcher, private val recorder: ActionRecorder) {
    class Picture(val shotId: Int?, val png: ByteArray?)

    fun ran(s: RanStep, timer: StepTimer): Picture {
        val exec = s.exec
        val changed = exec.changed != false
        val mine = (exec.image ?: exec.frame)?.takeIf {
            when (s.rules.pictures) {
                KeepPictures.ByCaller -> !s.offScreen && s.verb != Verb.ViewPastScreens
                KeepPictures.WhenChanged -> changed
                KeepPictures.None -> false
            }
        }
        val byCaller = s.rules.pictures == KeepPictures.ByCaller
        val shotId = mine?.let { if (byCaller) recorder.nextShot() else recorder.saveFrame(it) }
        fun part(p: StepTimer.Part) = timer.ms(p)
        recorder.result(
            s.number, s.call.name, s.verb, s.content, exec.record, exec.changed, shotId, s.durationMs, s.rules.source, s.call.id, exec.waitMs,
            StepTiming(
                settleMs = part(StepTimer.Part.Settle), typeMs = part(StepTimer.Part.Type), paceMs = exec.waitMs, readMs = part(StepTimer.Part.Read),
                shotMs = part(StepTimer.Part.Shot), ocrMs = part(StepTimer.Part.Ocr), gestureMs = part(StepTimer.Part.Gesture),
            ),
        )
        playback(s)
        summary(s)?.let(recorder::event)
        if (!byCaller && shotId != null) recorder.event(RunEvent.Media(recorder.now(), shotId, s.number, RunEvent.placeLabel(exec.place)))
        return if (byCaller) Picture(shotId, mine) else Picture(null, null)
    }

    private fun playback(s: RanStep) {
        val p = s.exec.playback?.takeIf { recorder.savesScreens } ?: return
        val before = p.before?.let(recorder::saveFrame)
        val after = p.after?.let(recorder::saveFrame)
        recorder.event(RunEvent.TaskPlayback(recorder.now(), s.number, s.call.name, s.call.id, before, after, p.mark, s.exec.content["ok"] == JsonPrimitive(true), s.rules.source))
    }

    /** One line of what was done. Talking to the user and waiting are none. */
    private fun summary(s: RanStep): RunEvent.Activity? {
        if (s.verb in TALK) return null
        fun shown(text: String) = RunEvent.clip(Redactor.text(text))
        val exec = s.exec
        val failed = exec.content["ok"] == JsonPrimitive(false)
        // What a notification was about stays out of the record.
        val target = if (s.verb == Verb.NoticesRead) null else RunEvent.placeLabel(exec.place) ?: TARGETS.firstNotNullOfOrNull { s.args.words(it)?.ifBlank { null } }
        val effect = when {
            failed -> exec.content.words("error") ?: "failed"
            else -> (exec.content["effect"] as? JsonObject)?.words("kind") ?: when (exec.changed) { null -> "completed"; true -> "changed"; false -> "unchanged" }
        }
        return RunEvent.Activity(
            recorder.now(), s.number, if (tools.declaredRisk(s.call.name) == ToolRisk.Read) "observe" else "act", s.call.name, target?.let(::shown), effect,
            exec.observations.map { it.id }.filter { it > 0 }.distinct(), s.rules.source, s.call.id,
            exec.observations.lastOrNull { !it.title.isNullOrBlank() }?.title?.let(::shown), failed, s.outward,
            mcpConnector = exec.record.words("mcpConnector")?.let(::shown),
        )
    }

    private fun JsonObject.words(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    /** What the step was done on and what stood around it, for a route. Gives the screen afterwards when it was looked at for that. */
    suspend fun forRoute(s: RanStep): ScreenSnapshot? {
        if (!s.rules.teaches || !tools.captureTargets || tools.index[s.call.name]?.routable != true) return null
        val screens = tools.interfaces
        val did = effectiveWrite(s.verb, s.exec.content)
        // When the tool does not say that the field was a harmless one, its text is hidden.
        val harmless = s.exec.content["secret"]?.let { (it as? JsonPrimitive)?.booleanOrNull } == false
        val args = Redactor.args(s.verb, s.call.argsJson, !harmless)
        val nothing = Anchors(null, emptyList())
        val on = screens.lastActionTarget()
        val seen = if (did && on != null) screens.peek() else null
        if (on != null || did) recorder.event(RunEvent.ActionTarget(
            recorder.now(), s.number, s.call.name, args, on?.first, on?.second ?: nothing, seen?.let(screens::anchorsAfter) ?: nothing, did,
            callId = s.call.id, protected = on != null && screens.lastActionProtected(), source = s.rules.source, incomplete = on == null,
        ))
        return seen
    }

    private companion object {
        val TALK = setOf(Verb.Wait, Verb.AskUser, Verb.RequestConfirmation, Verb.AskForList, Verb.HandToUser, Verb.HandleObstacle, Verb.EndNotDone)
        val TARGETS = listOf("package", "url", "path", "query")
    }
}
