package com.shlok.ezer.core.engine.teach

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.learn.teach.TeachCodec as OldCodec
import com.shlok.ezer.core.learn.teach.TeachDraft as OldDraft
import com.shlok.ezer.core.learn.teach.TeachEdit as OldEdit
import com.shlok.ezer.core.learn.teach.TeachEventKind as OldEventKind
import com.shlok.ezer.core.learn.teach.TeachObservation as OldObservation
import com.shlok.ezer.core.learn.teach.TeachPhase as OldPhase
import com.shlok.ezer.core.learn.teach.TeachRoute as OldRoute
import com.shlok.ezer.core.learn.teach.TeachSession as OldSession
import com.shlok.ezer.core.learn.teach.TeachTrace as OldTrace
import com.shlok.ezer.core.learn.teach.teachLine as oldTeachLine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The same demonstration by chance, recorded and written down the old way and the new way, to the last word. */
class TeachSameLessonTest {
    private val words = listOf(null, "", " ", "Search", "Send\nnow", "Alex", "Al", "password is Abc12345", "Hello there Alex", "x".repeat(120), "com.a:id/search_box", "com.a:id/Alex", "`tick` \"quoted\"")
    private val apps = listOf("com.home", "com.a", "com.b", "com.web", "com.shlok.ezer", null, " ")
    private val classes = listOf(null, "android.widget.FrameLayout", "com.a.ChatActivity", "View", "")

    private fun Random.lesson(session: OldSession): OldSession {
        var time = 0L
        return (1..nextInt(1, 40)).fold(session) { s, _ ->
            time += listOf(0L, 100L, 700L, 1_500L, 5_000L).random(this)
            OldTrace.reduce(s, OldObservation(time, OldEventKind.entries.random(this), apps.random(this), classes.random(this), words.random(this), words.random(this), words.random(this), words.random(this), nextInt(9) == 0, if (nextInt(12) == 0) 1 else 0), "com.shlok.ezer")
        }
    }

    @Test fun theSameIsRecorded() {
        repeat(4_000) { seed ->
            fun start(goal: String) = OldSession("0123456789abcdef0123456789abcdef", goal, OldPhase.Recording)
            val r = Random(seed)
            val old = r.lesson(start("Goal"))
            val again = Random(seed)
            var time = 0L
            val new = (1..again.nextInt(1, 40)).fold(TeachCodec.decode(OldCodec.encode(start("Goal")))) { s, _ ->
                time += listOf(0L, 100L, 700L, 1_500L, 5_000L).random(again)
                TeachTrace.reduce(s, TeachObservation(time, TeachEventKind.entries.random(again), apps.random(again), classes.random(again), words.random(again), words.random(again), words.random(again), words.random(again), again.nextInt(9) == 0, if (again.nextInt(12) == 0) 1 else 0), "com.shlok.ezer")
            }
            assertEquals("$seed", OldCodec.encode(old), TeachCodec.encode(new))
            assertEquals(OldCodec.encode(OldTrace.redactStored(old)), TeachCodec.encode(TeachTrace.redactStored(new)))
        }
    }

    @Test fun theSameIsWritten() = runTest {
        val r = Random(41)
        var written = 0
        repeat(3_000) {
            var old = r.lesson(OldSession("0123456789abcdef0123456789abcdef", listOf("Send a `note`", "My password is Abc12345", " ", "Order \"tea\" at the shop with a very long name that goes on and on and on for a while").random(r), OldPhase.Recording))
            var new = TeachCodec.decode(OldCodec.encode(old))
            for (step in old.steps.map { it.id } + 99) if (r.nextInt(4) == 0) {
                val (first, second) = words.random(r) to words.random(r)
                val (a, b) = OldTrace.annotate(old, step, first, second) to TeachTrace.annotate(new, step, first, second)
                assertEquals(a::class.simpleName, b::class.simpleName)
                if (a is OldEdit.Ok) { old = a.session; new = (b as TeachEdit.Ok).session }
            }
            assertEquals(OldCodec.encode(old), TeachCodec.encode(new))
            assertEquals(old.steps.map(::oldTeachLine), new.steps.map(::teachLine))
            val home = if (r.nextInt(5) == 0) emptySet() else setOf("com.home")
            fun label(pkg: String) = if (pkg == "com.b") " " else " App ${pkg.substringAfterLast('.')} "
            val (oldRoute, route) = OldRoute.fold(old.steps, home, setOf("com.web"), ::label) to TeachRoute.fold(new.steps, home, setOf("com.web"), ::label)
            assertEquals(oldRoute.toString(), route.toString())
            assertEquals(OldDraft.request(old, oldRoute), TeachDraft.request(new, route))
            assertEquals(OldDraft.assemble(old, oldRoute, "n").trimEnd(), TeachDraft.assemble(new, route, "n").trimEnd())

            val sections = listOf("## Entry point\nOpen", "## Steps\n1. Tap `phone_tap`", "## Common pitfalls\nNone", "## What counts as done (evidence)\nSeen", "## When to stop and hand over to the user\nWhen asked", "Trial run succeeded.", "`phone_unknown`", "`run_bundled_script` a/scripts/x.py")
            val body = sections.take(5).filter { r.nextInt(16) > 0 } + sections.drop(5).filter { r.nextInt(6) == 0 }
            val text = "---\nname: any\ndescription: d\nupdates: x\n---\n" + body.joinToString("\n")
            val said = listOf(text, "```md\n$text\n```", "", null).random(r)
            fun model() = said?.let { FakeModel(ModelReply(listOf(Part.Text(it)), StopReason.EndTurn, null)) }
            val taken = r.nextInt(4)
            fun taken(name: String) = (listOf("demo-01234567") + (2..5).map { "demo-01234567-$it" }).indexOf(name) in 0 until taken
            val scripts = setOf("skills/a/scripts/x.py").filter { r.nextBoolean() }.toSet()
            val a = OldDraft.draft(old, oldRoute, model(), setOf("phone_tap", "run_bundled_script"), "run_bundled_script", scripts, ::taken, 7)
            val b = TeachDraft.draft(new, route, model(), setOf("phone_tap", "run_bundled_script"), "run_bundled_script", scripts, ::taken, 7)
            assertEquals(a?.skill?.markdown?.trimEnd(), b?.skill?.markdown?.trimEnd())
            assertEquals(a?.toString()?.replace(a.skill.markdown, ""), b?.toString()?.replace(b.skill.markdown, ""))
            if (b?.byModel == true) written++
        }
        assertTrue("$written", written > 100)
    }
}
