package com.shlok.ezer.core.engine.web.cdp

import com.shlok.ezer.core.engine.web.DEVTOOLS_UNAVAILABLE
import com.shlok.ezer.core.engine.web.EVAL_RESULT_MAX_CHARS
import com.shlok.ezer.core.engine.web.EvalJs
import com.shlok.ezer.core.engine.web.ReadScriptProtocol
import com.shlok.ezer.core.engine.web.obj
import com.shlok.ezer.core.engine.web.text
import com.shlok.ezer.core.engine.web.whole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.random.Random

/** Runs read scripts on one page, in a world of their own that stays for as long as the page does. */
class ReadScriptRunner(val session: CdpSession, private val sessionId: String? = null) {
    private class World(val context: Int, val frame: String, val fresh: Boolean)

    private val lock = Mutex()
    private val worldName = ReadScriptProtocol.WORLD_PREFIX + Random.nextLong(Long.MAX_VALUE).toString(36)
    @Volatile private var known: World? = null

    suspend fun run(code: String, args: JsonObject?, timeoutMs: Long): EvalJs = lock.withLock {
        val world = try {
            ensureWorld()
        } catch (_: CdpTimeoutException) {
            return@withLock cannotRun("the page did not answer in time")
        } catch (e: CdpException) {
            return@withLock if (e.isAboutContext()) GONE else cannotRun(e.errorMessage)
        } catch (_: CdpEvaluationException) {
            return@withLock cannotRun("the read world did not start")
        }
        val outcome = CompletableDeferred<EvalJs>()
        var answered = false
        coroutineScope {
            val watch = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { session.events.collect { if (it.sessionId == sessionId) judge(it, world, outcome) } }
            val script = launch {
                val answer = ask(code, args, world, timeoutMs)
                answered = true
                outcome.complete(answer)
            }
            try {
                withTimeoutOrNull(timeoutMs) { outcome.await() } ?: outcome.complete(EvalJs.Failed(TIMEOUT, "the script did not finish within $timeoutMs ms"))
            } finally {
                watch.cancel()
                val why = if (outcome.isCompleted) (outcome.getCompleted() as? EvalJs.Failed)?.error else null
                withContext(NonCancellable) {
                    if (why == BLOCKED_NAVIGATION) quietly("Page.stopLoading")
                    if (!answered) stop(world) { answered }
                }
                script.cancel()
            }
        }
        outcome.await()
    }

    /** What the browser does while the script runs. A script that only reads causes nothing of this, so it is ended. */
    private fun judge(e: CdpEvent, world: World, outcome: CompletableDeferred<EvalJs>) {
        when (e.method) {
            "Page.frameNavigated" -> if (mainFrameNavigated(e.params, world.frame)) gone(outcome)
            "Runtime.executionContextDestroyed" -> if (e.params.whole("executionContextId") == world.context) gone(outcome)
            "Runtime.executionContextsCleared" -> gone(outcome)
            "Page.frameRequestedNavigation" -> if (e.params.text("frameId") == world.frame) {
                outcome.complete(EvalJs.Failed(BLOCKED_NAVIGATION, "the page tried to go to another address while the script ran, so both were stopped; scripts may only read the page"))
            }
            "Network.requestWillBeSent" -> ReadScriptProtocol.requestViolation(e.params)?.let { outcome.complete(EvalJs.Failed(BLOCKED_NETWORK, it)) }
        }
    }

    private fun gone(outcome: CompletableDeferred<EvalJs>) {
        known = null
        outcome.complete(GONE)
    }

    private suspend fun ask(code: String, args: JsonObject?, world: World, timeoutMs: Long): EvalJs = try {
        val answer = evaluate(ReadScriptProtocol.run(code, args, EVAL_RESULT_MAX_CHARS), world.context, timeoutMs + STEP_TIMEOUT_MS)
        answer.obj("exceptionDetails")?.let { EvalJs.Failed("script_error", errorText(it).lineSequence().first()) } ?: ReadScriptProtocol.result(answer.obj("result")?.obj("value"), world.fresh)
    } catch (e: CdpException) {
        // The world went away with its page.
        known = null
        if (e.isAboutContext()) GONE else EvalJs.Failed("script_error", e.errorMessage)
    } catch (_: CdpTimeoutException) {
        STUCK
    }

    private fun CdpException.isAboutContext() = GONE_WORDS.any { errorMessage.contains(it, ignoreCase = true) }

    /** A script that waits hears [ReadScriptProtocol.STOP]. One that never pauses hears nothing and is broken off by the browser. */
    private suspend fun stop(world: World, answered: () -> Boolean) {
        if (session.closed.value || known == null) return
        val heard = quietly("Runtime.evaluate", params(ReadScriptProtocol.STOP, world.context), STOP_PATIENCE_MS)
        if (!heard && !answered()) quietly("Runtime.terminateExecution")
    }

    private suspend fun quietly(method: String, params: JsonObject = JsonObject(emptyMap()), timeoutMs: Long = STEP_TIMEOUT_MS): Boolean =
        try { session.send(method, params, sessionId, timeoutMs); true } catch (e: CancellationException) { throw e } catch (_: Exception) { false }

    private fun cannotRun(why: String) = EvalJs.Failed(DEVTOOLS_UNAVAILABLE, why)

    private suspend fun ensureWorld(): World {
        session.send("Page.enable", sessionId = sessionId, timeoutMs = STEP_TIMEOUT_MS)
        session.send("Network.enable", sessionId = sessionId, timeoutMs = STEP_TIMEOUT_MS)
        val frame = session.send("Page.getFrameTree", sessionId = sessionId, timeoutMs = STEP_TIMEOUT_MS).obj("frameTree")?.obj("frame")?.text("id") ?: throw CdpException(0, "no main frame", "Page.getFrameTree")
        known?.let { if (it.frame == frame && isThere(it.context)) return World(it.context, frame, fresh = false) }
        known = null
        val world = buildJsonObject {
            put("frameId", frame); put("worldName", worldName)
            // The browser spells it like this. With it a script could read other sites.
            put("grantUniveralAccess", false)
        }
        val context = session.send("Page.createIsolatedWorld", world, sessionId, STEP_TIMEOUT_MS).whole("executionContextId") ?: throw CdpException(0, "no execution context", "Page.createIsolatedWorld")
        evaluate(ReadScriptProtocol.PRELUDE, context, STEP_TIMEOUT_MS).obj("exceptionDetails")?.let { throw CdpEvaluationException(it) }
        return World(context, frame, fresh = true).also { known = it }
    }

    private suspend fun isThere(context: Int): Boolean = try {
        evaluate(ReadScriptProtocol.PROBE, context, STEP_TIMEOUT_MS).obj("result")?.text("value") != null
    } catch (_: CdpException) { false }

    private suspend fun evaluate(expression: String, context: Int, timeoutMs: Long): JsonObject = session.send("Runtime.evaluate", params(expression, context), sessionId, timeoutMs)

    private fun params(expression: String, context: Int) = buildJsonObject {
        put("expression", expression); put("contextId", context); put("awaitPromise", true); put("returnByValue", true)
    }

    companion object {
        const val STEP_TIMEOUT_MS: Long = 3_000
        const val TIMEOUT: String = "timeout"
        const val NAVIGATED: String = "navigated"
        const val BLOCKED_NETWORK: String = "blocked_network"
        const val BLOCKED_NAVIGATION: String = "blocked_navigation"
        private const val STOP_PATIENCE_MS = 500L
        private val GONE_WORDS = listOf("context", "destroyed", "navigated")
        private val STUCK = EvalJs.Failed(TIMEOUT, "the page stopped answering")
        private val GONE = EvalJs.Failed(NAVIGATED, "the page loaded a new document while the script ran, so the script stopped and its state is gone; read the new page")
    }
}
