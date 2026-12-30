package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.engine.net.UrlHost
import com.shlok.ezer.core.engine.tool.error
import com.shlok.ezer.core.engine.tool.flagAt
import com.shlok.ezer.core.engine.tool.worked
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.engine.run.SKIPPED_FOR_NEW_MESSAGE
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/** Steps that were started without a clear end. The same one is only made again when the owner says so. */
internal class UnclearSteps {
    private val open = HashSet<List<String>>()

    @Synchronized fun has(judged: Judged): Boolean = keyOf(judged) in open

    @Synchronized fun note(judged: Judged, happened: Happened) {
        if (judged.hit == null) return
        if (happened == Happened.Maybe) open += keyOf(judged) else if (happened == Happened.Yes) open -= keyOf(judged)
    }

    private fun keyOf(j: Judged) = listOf(j.card.action.name, j.card.app, j.card.target, j.card.content)
}

/** Makes one step that all checks let through, and notes what came of it. It is started once and never again. */
internal class StepMaker(
    private val tools: ToolDesk, private val screens: ScreenDesk, private val watch: StepWatch, private val people: RecipientCheck,
    private val gap: SendGap, private val unclear: UnclearSteps, private val log: StepLog,
) {
    /** [denied]: it ran into an app that is off limits. */
    class Attempt(val exec: ToolExecution?, val denied: AppAccessDenied?, val happened: Happened, val durationMs: Long)

    /** Where the next send has to wait: the site of a page, the app of a phone screen. */
    fun siteOf(judged: Judged): String? {
        if (!judged.sends) return null
        val web = judged.screen?.web?.url?.let(UrlHost::of)
        return if (web != null) UrlHost.registrable(web) ?: web else judged.card.app.ifBlank { null }
    }

    suspend fun make(step: Step, judged: Judged): Attempt {
        val counts = judged.hit != null || judged.stays
        val writes = step.tool.risk != Risk.Read || counts
        val started = log.now()
        fun made(exec: ToolExecution?, happened: Happened, denied: AppAccessDenied? = null) = Attempt(exec, denied, happened, log.now() - started)
        siteOf(judged)?.let(screens::sending)
        return try {
            val limitMs = if (step.rules.short) SHORT_MS else LONG_MS
            val exec = when {
                step.tool.boundsItself -> tools.run(step.call, step.number)
                step.rules.finishes -> withContext(NonCancellable) { withTimeoutOrNull(limitMs) { tools.run(step.call, step.number) } }
                else -> withTimeoutOrNull(limitMs) { tools.run(step.call, step.number) }
            }
            when {
                exec == null -> made(ToolExecution(StepWords.timedOut(limitMs, counts)), if (writes) Happened.Maybe else Happened.No)
                exec.error in NEVER_STARTED || exec.content.flagAt(StepWords.EXECUTED) == false -> made(exec, Happened.No)
                exec.content.flagAt(StepWords.MAY_HAVE_HAPPENED) == true || exec.error == StepWords.MAY_HAVE_HAPPENED -> made(exec, Happened.Maybe)
                exec.error == "operation_failed" && writes -> made(if (counts) exec.with(content = StepWords.unclear(exec.content)) else exec, Happened.Maybe)
                else -> made(exec, Happened.Yes)
            }
        } catch (e: AppAccessDenied) {
            made(null, if (writes) Happened.Maybe else Happened.No, e)
        } catch (e: CancellationException) {
            if (counts) {
                log.note("may_have_happened", step.tool.name)
                siteOf(judged)?.let { screens.sent(it, done = true) }
            }
            throw e
        }
    }

    suspend fun finish(step: Step, judged: Judged, made: Attempt, waitedMs: Long): StepOutcome {
        val noted = made.exec ?: ToolExecution(StepWords.blockedApp(made.denied!!, made.happened))
        val exec = noted.with(content = JsonObject(noted.content + step.note.orEmpty()), waitMs = noted.waitMs + waitedMs)
        // First what cannot be lost: a send that went out, or may have.
        val went = made.happened == Happened.Maybe || made.happened == Happened.Yes && exec.worked
        siteOf(judged)?.let { site ->
            if (went) gap.sent(site, log.now())
            screens.sent(site, went)
        }
        unclear.note(judged, made.happened)
        log.made(step.number, step.rules.source, step.call, exec, judged.sends, made.happened)
        made.denied?.let { return blocked(step, it, made.happened) }
        currentCoroutineContext().ensureActive()

        if (made.happened != Happened.No) try { screens.access(step.tool, step.args, after = true) } catch (e: AppAccessDenied) {
            return blocked(step, e, made.happened)
        }
        val seen = screens.after(Made(step.tool, step.call, step.args, step.number, step.rules.source, exec, made.happened))
        people.noted(step.tool, step.args, exec, seen)
        val after = watch.after(step.tool, step.args, exec, step.rules.polls)
        val picture = when (step.rules.pictures) {
            KeepPictures.All -> exec.frame ?: exec.images.lastOrNull()
            KeepPictures.WhenChanged -> exec.frame?.takeIf { exec.changed == true }
            KeepPictures.None -> null
        }.takeIf { log.savesPictures }
        val shotId = picture?.let { exec.imageIds.lastOrNull() ?: log.nextShot() }?.also { log.picture(it, picture) }
        return StepOutcome.Ran(exec, step.before, after, exec.content, made.durationMs, shotId, picture, seen, made.happened)
    }

    /** What the tool read in there is thrown away, but the step is not taken back by that. */
    private fun blocked(step: Step, e: AppAccessDenied, happened: Happened): StepOutcome {
        val content = StepWords.blockedApp(e, happened)
        step.followUp.refused(content)
        return StepOutcome.Refused(e.code, content, step.before, null, happened)
    }

    private companion object {
        const val LONG_MS = 11 * 60_000L
        const val SHORT_MS = 40_000L
        val NEVER_STARTED = setOf("unknown_tool", "invalid_arguments", "not_a_read", ManualControl.CHANGED, SKIPPED_FOR_NEW_MESSAGE)
    }
}
