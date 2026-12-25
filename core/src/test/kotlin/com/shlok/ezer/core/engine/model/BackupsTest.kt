package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupsTest {
    private val asked = ArrayList<String>()
    private val switches = ModelSwitches()
    private suspend fun ask(vararg models: String, run: suspend (String) -> String) = withBackups(models.toList(), { it }, switches) { asked += it; run(it) }

    @Test fun `the next one is asked, and nobody after the first answer`() = runBlocking {
        val said = ask("a", "b", "c") {
            if (it == "a") throw ModelError.Server(503)
            assertEquals(listOf("a" to "b"), switches.now.value.map { s -> s.failed to s.next })
            "from $it"
        }
        assertEquals("from b", said)
        assertEquals(listOf("a", "b"), asked)
        assertTrue(switches.now.value.isEmpty())
    }

    @Test fun `7_44 8_11 refused content and other errors of the user go to nobody else`() = runBlocking {
        for (error in listOf(ModelError.ContentRefused(), ModelError.ContextTooLong(), ModelError.IllegalHeader("x"), ModelError.Server(400, "x"))) {
            asked.clear()
            assertSame(error, runCatching { ask("a", "b") { throw error } }.exceptionOrNull())
            assertEquals(listOf("a"), asked)
        }
    }

    @Test fun `9_4 the last error carries all earlier ones`() = runBlocking {
        val errors = mapOf("a" to ModelError.Server(500), "b" to ModelError.Auth(), "c" to ModelError.Network())
        val last = runCatching { ask("a", "b", "c") { throw errors.getValue(it) } }.exceptionOrNull()!!
        assertSame(errors["c"], last)
        assertSame(errors["b"], last.suppressed.single())
        assertSame(errors["a"], last.suppressed.single().suppressed.single())
    }

    @Test fun `7_45 stop ends the backup and asks nobody else`() = runBlocking {
        val job = async { runCatching { ask("a", "b", "c") { if (it == "a") throw ModelError.Server(503) else awaitCancellation() } } }
        switches.now.first { it.isNotEmpty() }.single().stop()
        val stopped = job.await().exceptionOrNull() as BackupStopped
        assertEquals("a", stopped.failed)
        assertTrue(stopped.reason is ModelError.Server)
        assertEquals(listOf("a", "b"), asked)
        assertTrue(switches.now.value.isEmpty())
    }

    @Test fun `7_45 two jobs have two switches`() = runBlocking {
        val go = CompletableDeferred<Unit>()
        val jobs = List(2) { n -> async { runCatching { withBackups(listOf("a$n", "b$n"), { it }, switches) { if (it.startsWith("a")) throw ModelError.Network() else { go.await(); it } } } } }
        switches.now.first { it.size == 2 }.first { it.failed == "a0" }.stop()
        assertTrue(jobs[0].await().exceptionOrNull() is BackupStopped)
        go.complete(Unit)
        assertEquals("b1", jobs[1].await().getOrNull())
    }

    @Test fun `7_45 8_4 cancelling the task is no failure and starts nobody`() = runBlocking {
        for (blocked in listOf("a", "b")) supervisorScope {
            asked.clear()
            var seen: Throwable? = null
            val task = launch { try { ask("a", "b", "c") { if (it == blocked) awaitCancellation() else throw ModelError.Server(500) } } catch (e: Throwable) { seen = e; throw e } }
            while (asked.lastOrNull() != blocked) yield()
            task.cancel()
            task.join()
            assertTrue(seen is CancellationException)
            assertEquals(blocked, asked.last())
            assertTrue(switches.now.value.isEmpty())
        }
    }

    @Test fun `the reply of a backup starts new and holds one call only`() = with(Service.Chat) {
        val half = """{"choices":[{"delta":{"content":"half","tool_calls":[{"index":0,"id":"c1","function":{"name":"tap","arguments":"{}"}}]}}]}"""
        answers(events(half), events(half.replace("half", "new").replace("c1", "c2"), """{"choices":[{"finish_reason":"tool_calls"}]}""", "[DONE]"))
        val reply = runBlocking { withBackups(listOf("a", "b"), { it }, switches) { model.completeStreaming("", hello, listOf(tap)) { shown += it } } }
        assertEquals("new" to listOf("c2"), reply.text to reply.calls.map { it.id })
    }
}
