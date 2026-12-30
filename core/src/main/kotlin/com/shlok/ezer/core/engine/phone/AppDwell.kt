package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.engine.run.waitOrSteer
import com.shlok.ezer.core.screen.uistate.DwellInterrupted
import com.shlok.ezer.core.screen.uistate.IdleScroll
import com.shlok.ezer.core.screen.uistate.PageLimitReached
import com.shlok.ezer.core.screen.uistate.ScreenPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** The stay on the screens of one task: notes what was done, and waits before the next action. */
class AppDwell(
    private val pacing: AppPacing,
    private val tempo: (String) -> AppTempo = { AppTempo.NORMAL },
    private val capped: (String) -> Boolean = { false },
    private val idle: IdleScroll? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    data class Dwelt(val waitMs: Long, val idleScrolls: Int)

    /** The screen has moved by itself, so what was read from it no longer lies where it was. */
    var onIdleScroll: () -> Unit = {}

    /** Asked for once, so that a setting changed in between does not count for half a task. */
    private val tempos = HashMap<String, AppTempo>()
    private val caps = HashMap<String, Boolean>()

    val paced: Boolean get() = pacing.paced

    fun after(app: String?, newScreen: Boolean, counts: Boolean = true) {
        if (paced && app != null) pacing.noteAction(app, clock(), newScreen, tempoOf(app), cappedOf(app), counts)
    }

    /** Waits until the stay is over. [gate]: the action may open another screen, so the limit counts. [port]: the screen may be moved a little meanwhile. */
    suspend fun before(app: String?, textChars: Int = 0, gate: Boolean = true, port: ScreenPort? = null): Dwelt {
        if (!paced) return NONE
        if (gate && app != null && pacing.capReached(app, cappedOf(app))) {
            throw PageLimitReached(app, pacing.screensIn(app), pacing.screenCap ?: 0, PageLimitReached.Scope.APP_SCREENS)
        }
        val wait = pacing.waitBefore(clock(), textChars)
        if (wait <= 0) return NONE
        if (port == null || idle == null || !pacing.idleAllowed()) {
            pause(wait)
            return Dwelt(wait, 0)
        }
        var waited = 0L
        var scrolls = 0
        for (step in idle.plan(wait)) {
            pause(step.atMs - waited)
            waited = step.atMs
            val moved = try { port.idleScroll(step.fraction) } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
            if (!moved) break
            scrolls++
            onIdleScroll()
        }
        pause(wait - waited)
        return Dwelt(wait, scrolls)
    }

    fun userAnswered() = pacing.userAnswered()

    fun outwardEnd(app: String?, done: Boolean) { if (done && app != null) pacing.outwardDone(app) }

    private suspend fun pause(ms: Long) { if (ms > 0 && waitOrSteer { sleep(ms) } == null) throw DwellInterrupted() }

    private fun tempoOf(app: String) = synchronized(tempos) { tempos.getOrPut(app) { tempo(app) } }
    private fun cappedOf(app: String) = synchronized(caps) { caps.getOrPut(app) { capped(app) } }

    private companion object { val NONE = Dwelt(0, 0) }
}
