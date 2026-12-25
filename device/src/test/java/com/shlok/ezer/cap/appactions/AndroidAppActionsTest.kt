package com.shlok.ezer.cap.appactions

import com.shlok.ezer.core.cap.appactions.AppAction
import com.shlok.ezer.core.cap.appactions.AppActionAnswer
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class AndroidAppActionsTest {
    private fun app(name: String, about: String = "") =
        """"$name":[{"AppFunctionStaticMetadata-$name":{"functionId":["getThing"],"enabledByDefault":[true],"description":["$about"]}}]"""

    private var output = "{${app("com.example.a")},${app("com.shlok.ezer")}}"
    private var changed = false
    private var now = 0L
    private var connected = true
    private val commands = mutableListOf<String>()

    /** Runs the real pipeline of the command, with the phone's own part replaced by [output]. */
    private val actions = AndroidAppActions({ command ->
        commands += command
        if (!connected) null else {
            val p = ProcessBuilder("sh", "-c", command.replace(Regex("^\\{ .*? }"), "cat")).start()
            p.outputStream.use { it.write(output.toByteArray()) }
            val text = p.inputStream.bufferedReader().readText()
            check(p.waitFor(10, TimeUnit.SECONDS))
            p.exitValue() to text.trim()
        }
    }, 0, "com.shlok.ezer", { changed.also { changed = false } }, { now })

    @Test fun asksThePhoneOnceAndLeavesItselfOut() = runTest {
        assertNull(actions.known)
        assertEquals(listOf("com.example.a"), actions.index()!!.apps)
        actions.index()
        assertEquals(1, commands.size)
        assertEquals(listOf("com.example.a"), actions.known!!.apps)
    }

    @Test fun asksAgainWhenAppsChangeOrTheListIsOld() = runTest {
        actions.index()
        output = "{${app("com.example.b")}}"
        changed = true
        assertEquals(listOf("com.example.b"), actions.index()!!.apps)
        now += AndroidAppActions.KEEP_MS
        assertNull(actions.known)
        actions.index()
        actions.forget()
        actions.index()
        assertEquals(4, commands.size)
    }

    @Test fun aLongListComesInPieces() = runTest {
        val random = kotlin.random.Random(1)
        output = "{" + (1..60).joinToString(",") { app("com.example.a$it", (1..3_000).map { "abcdefghijklmnopqrstuvwxyz0123456789".random(random) }.joinToString("")) } + "}"
        assertEquals(60, actions.index()!!.apps.size)
        assertTrue("${commands.size}", commands.size > 2)
    }

    @Test fun aPhoneWithoutTheServiceHasNoneAndABrokenAnswerIsNotKept() = runTest {
        output = "cmd: Can't find service: app_function"
        assertTrue(actions.index()!!.isEmpty())
        actions.forget()
        output = "Exception occurred"
        assertNull(actions.index())
        connected = false
        assertNull(actions.index())
        connected = true
        output = "{}"
        assertTrue(actions.index()!!.isEmpty())
    }

    @Test fun nothingInAParameterCanEndTheCommand() {
        val words = AndroidAppActions.runCommand(0, AppAction("com.example.a", "a#b'c", null, "", null), buildJsonObject { put("t", "it's \$(id) `id`; id\n") })
        val p = ProcessBuilder("sh", "-c", "cmd() { for a in \"\$@\"; do printf '%s\\n' \"\$a\"; done; }; $words").start()
        val lines = p.inputStream.bufferedReader().readLines()
        assertTrue("$lines", lines.containsAll(listOf("a#b'c", """{"t":"it's $(id) `id`; id\n"}""", "30")))
        assertEquals(12, lines.size)
    }

    @Test fun aLostConnectionIsNotAFailure() = runTest {
        connected = false
        assertTrue(actions.run(AppAction("com.example.a", "createX", null, "", null), buildJsonObject { }) is AppActionAnswer.Unsure)
    }
}
