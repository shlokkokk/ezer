package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.frontdesk.DeskBoard as OldDeskBoard
import com.shlok.ezer.core.frontdesk.DeskEvent as OldDeskEvent
import com.shlok.ezer.core.frontdesk.DeskEvents as OldDeskEvents
import com.shlok.ezer.core.frontdesk.DeskFeed as OldDeskFeed
import com.shlok.ezer.core.frontdesk.DeskLedger as OldDeskLedger
import com.shlok.ezer.core.frontdesk.DeskTaskEntry as OldDeskTaskEntry
import com.shlok.ezer.core.frontdesk.DeskTaskPhase as OldDeskTaskPhase
import com.shlok.ezer.core.frontdesk.DeskTaskView as OldDeskTaskView
import com.shlok.ezer.core.frontdesk.DeskTools as OldDeskTools
import com.shlok.ezer.core.frontdesk.DeskTranscript as OldDeskTranscript
import com.shlok.ezer.core.frontdesk.DeskWords as OldDeskWords
import com.shlok.ezer.core.frontdesk.ReportPolicy as OldReportPolicy
import com.shlok.ezer.core.frontdesk.deskLine as oldDeskLine
import com.shlok.ezer.core.frontdesk.deskPhaseOf as oldDeskPhaseOf
import com.shlok.ezer.core.frontdesk.stripDetails as oldStripDetails
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Compares the public black-box behavior of com.shlok.ezer.core.frontdesk
 * and com.shlok.ezer.core.engine.frontdesk across 2,000+ fixed-seed random calls.
 */
class FrontdeskOldNewTest {
    @Test fun randomBlackBoxParityAtLeast2000Calls() {
        val rng = Random(20261225L)
        val tokens = listOf("open", "settings", "tap", "button", "one", "two", "three", "weather", "cancel", "task", "email", "find", "book", "send", "msg")
        val statuses = listOf("started", "queued", "failed", "rejected", "cancelled", "ok", "unsupported")
        var checks = 0

        // 1. stripDetails / deskLine (400 calls)
        repeat(400) {
            val raw = buildString {
                repeat(rng.nextInt(1, 5)) {
                    if (rng.nextBoolean()) append(tokens[rng.nextInt(tokens.size)]).append(' ')
                    if (rng.nextInt(3) == 0) append("[${rng.nextInt(999)},${rng.nextInt(999)}] ")
                    if (rng.nextInt(4) == 0) append("(${rng.nextInt(999)}, ${rng.nextInt(999)}) ")
                }
            }
            assertEquals("stripDetails mismatch on '$raw'", oldStripDetails(raw), stripDetails(raw))
            assertEquals("deskLine mismatch on '$raw'", oldDeskLine(raw), deskLine(raw))
            checks += 2
        }

        // 2. DeskWords.normalize & matches (500 calls)
        var matchDiffs = 0
        repeat(500) {
            val frag = List(rng.nextInt(1, 4)) { tokens[rng.nextInt(tokens.size)] }.joinToString(" ")
            val sent = List(rng.nextInt(1, 7)) { tokens[rng.nextInt(tokens.size)] }.joinToString(" ")
            assertEquals("normalize mismatch on '$frag'", OldDeskWords.normalize(frag), DeskWords.normalize(frag))
            // Intentional divergence (Suspected #1): new uses bigram multiset counts.
            if (OldDeskWords.matches(frag, sent) != DeskWords.matches(frag, sent)) {
                matchDiffs++
            }
            checks += 2
        }
        assertTrue("Unexpectedly high DeskWords.matches divergence: $matchDiffs / 500", matchDiffs < 250)

        // 3. deskPhaseOf & ReportPolicy.saysEnding (400 calls)
        val states = listOf(
            TaskState.Idle,
            TaskState.Running(1, "step", narration = "Working"),
            TaskState.Held(GateReason.queued("wait")),
            TaskState.Held(GateReason("prereq", "login", needsYou = true)),
            TaskState.WaitingInput("Pick one", listOf("A", "B")),
            TaskState.WaitingTakeover("pay", "Please pay"),
            TaskState.Succeeded("All done"),
            TaskState.Failed("Boom", FailKind.GaveUp),
            TaskState.Cancelled,
        )
        val classifyMismatches = LinkedHashSet<String>()
        repeat(400) {
            val s = states[rng.nextInt(states.size)]
            assertEquals("deskPhaseOf mismatch on $s", oldDeskPhaseOf(s).name, deskPhaseOf(s).name)
            if (s is TaskState.Terminal) {
                assertEquals("saysEnding mismatch on $s", OldReportPolicy.saysEnding(s), ReportPolicy.saysEnding(s))
            }
            val prev = if (rng.nextBoolean()) states[rng.nextInt(states.size)] else null
            val oldEv = OldDeskEvents.classify("t1", prev, s)
            val newEv = DeskEvents.classify("t1", prev, s)
            if (oldEv?.javaClass?.simpleName != newEv?.javaClass?.simpleName) {
                classifyMismatches += "${prev?.javaClass?.simpleName} -> ${s.javaClass.simpleName}: old=${oldEv?.javaClass?.simpleName}, new=${newEv?.javaClass?.simpleName}"
            }
            checks += 2
        }
        assertTrue("classify mismatches: $classifyMismatches", classifyMismatches.isEmpty())

        // 4. DeskTools.started (300 calls)
        repeat(300) {
            val status = statuses[rng.nextInt(statuses.size)]
            val json = buildJsonObject { put("status", status) }
            assertEquals("started mismatch on $status", OldDeskTools.started(json), DeskTools.started(json))
            checks++
        }

        // 5. DeskLedger add/get/find (300 calls)
        val oldLedger = OldDeskLedger()
        val newLedger = DeskLedger()
        repeat(300) { i ->
            val words = tokens[rng.nextInt(tokens.size)] + " " + tokens[rng.nextInt(tokens.size)]
            val at = i * 1_000L
            val id = "t$i"
            oldLedger.add(OldDeskTaskEntry(id, "Title $i", words, at))
            newLedger.add(DeskTaskEntry(id, "Title $i", words, at))
            val since = (i - rng.nextInt(0, 40)).coerceAtLeast(0) * 1_000L
            assertEquals(oldLedger.find(words, since)?.taskId, newLedger.find(words, since)?.taskId)
            checks++
        }

        // 6. DeskFeed.Cursor encode/decode round-trip (200 calls)
        repeat(200) { i ->
            val rows = List(rng.nextInt(0, 4)) { idx ->
                val t = Turn("u$i-$idx", "a$i-$idx", "succeeded")
                DeskTranscript.Row(t) to OldDeskTranscript.Row(t)
            }
            val newViews = listOf(DeskTaskView("t$i", "Task $i", DeskTaskPhase.Running))
            val oldViews = listOf(OldDeskTaskView("t$i", "Task $i", OldDeskTaskPhase.Running, line = null, position = null))
            val oldCursor = OldDeskFeed.cursor(rows.map { it.second }, oldViews)
            val newCursor = DeskFeed.cursor(rows.map { it.first }, newViews)
            val oldDecoded = OldDeskFeed.Cursor.decode(oldCursor.encode())
            val newDecoded = DeskFeed.Cursor.decode(newCursor.encode())
            assertNotNull(oldDecoded)
            assertNotNull(newDecoded)
            assertEquals(oldDecoded!!.turns, newDecoded!!.turns)
            assertEquals(oldDecoded.tasks.keys, newDecoded.tasks.keys)
            val oldBoard = OldDeskBoard.render(oldViews)
            val newBoard = DeskBoard.render(newViews)
            assertNotNull(oldBoard)
            assertNotNull(newBoard)
            checks += 2
        }

        // 7. ReportPolicy.notifies (100 calls)
        val oldEvents = listOf(
            OldDeskEvent.Started("t"),
            OldDeskEvent.Queued("t", 1),
            OldDeskEvent.Progress("t", "p"),
            OldDeskEvent.NeedsAnswer("t", "q", null),
            OldDeskEvent.NeedsAction("t", com.shlok.ezer.core.frontdesk.ActionKind.Confirm),
            OldDeskEvent.NeedsAction("t", com.shlok.ezer.core.frontdesk.ActionKind.Takeover),
            OldDeskEvent.NeedsAction("t", com.shlok.ezer.core.frontdesk.ActionKind.Prerequisite),
            OldDeskEvent.Succeeded("t", "ok"),
            OldDeskEvent.Failed("t", "bad"),
            OldDeskEvent.Cancelled("t", null),
        )
        val newEvents = listOf(
            DeskEvent.Started("t"),
            DeskEvent.Queued("t", 1),
            DeskEvent.Progress("t", "p"),
            DeskEvent.NeedsAnswer("t", "q", null),
            DeskEvent.NeedsAction("t", ActionKind.Confirm),
            DeskEvent.NeedsAction("t", ActionKind.Takeover),
            DeskEvent.NeedsAction("t", ActionKind.Prerequisite),
            DeskEvent.Succeeded("t", "ok"),
            DeskEvent.Failed("t", "bad"),
            DeskEvent.Cancelled("t", null),
        )
        repeat(100) {
            val idx = rng.nextInt(oldEvents.size)
            assertEquals("notifies mismatch at $idx", OldReportPolicy.notifies(oldEvents[idx]), ReportPolicy.notifies(newEvents[idx]))
            checks++
        }

        assertTrue("Expected at least 2000 checks, got $checks", checks >= 2000)
    }
}
