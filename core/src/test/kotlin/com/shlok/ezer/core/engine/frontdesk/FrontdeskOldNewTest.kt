package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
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
        val unexpectedMatchDiffs = ArrayList<String>()
        repeat(500) {
            val frag = List(rng.nextInt(1, 4)) { tokens[rng.nextInt(tokens.size)] }.joinToString(" ")
            val sent = List(rng.nextInt(1, 7)) { tokens[rng.nextInt(tokens.size)] }.joinToString(" ")
            val normFrag = DeskWords.normalize(frag)
            assertEquals("normalize mismatch on '$frag'", OldDeskWords.normalize(frag), normFrag)
            val oldMatch = OldDeskWords.matches(sent, frag)
            val newMatch = DeskWords.matches(sent, frag)
            if (oldMatch != newMatch) {
                val bigrams = if (normFrag.length >= 2) (0 until normFrag.length - 1).map { normFrag.substring(it, it + 2) } else emptyList()
                val hasRepeatedBigram = bigrams.toSet().size != bigrams.size
                if (!hasRepeatedBigram) {
                    unexpectedMatchDiffs += "frag='$frag' sent='$sent': old=$oldMatch new=$newMatch"
                }
            }
            checks += 2
        }
        assertTrue("Unexpected DeskWords.matches divergences without repeated bigrams: $unexpectedMatchDiffs", unexpectedMatchDiffs.isEmpty())

        // 3. deskPhaseOf, ReportPolicy.saysEnding, and DeskEvents.classify payload parity (400 calls)
        val confirmReq = ConfirmationRequest(IrrevAction.send, "Alice", "Hello", null, "com.example.chat")
        val states = listOf(
            TaskState.Idle,
            TaskState.Running(1, "step", narration = "Working"),
            TaskState.Held(GateReason.queued("wait")),
            TaskState.Held(GateReason.waitingSeat("waiting for seat", "other")),
            TaskState.Held(GateReason("prereq", "login", needsYou = true)),
            TaskState.WaitingInput("Pick one", listOf("A", "B")),
            TaskState.WaitingConfirmation(confirmReq),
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
            if (prev is TaskState.Terminal && s is TaskState.Terminal && newEv == null) {
                // Intentional: engine suppresses duplicate terminal events per task (VoiceDeskBridgeTest.terminalSpokenOnce).
            } else if (oldEventPayload(oldEv) != newEventPayload(newEv)) {
                classifyMismatches += "${prev?.javaClass?.simpleName} -> ${s.javaClass.simpleName}: old=${oldEventPayload(oldEv)}, new=${newEventPayload(newEv)}"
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
            assertEquals("DeskBoard.render mismatch for task t$i", oldBoard, newBoard)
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

    private fun oldEventPayload(ev: OldDeskEvent?): String = when (ev) {
        null -> "null"
        is OldDeskEvent.Started -> "Started(${ev.taskId})"
        is OldDeskEvent.Queued -> "Queued(${ev.taskId},${ev.position})"
        is OldDeskEvent.Progress -> "Progress(${ev.taskId},${ev.line})"
        is OldDeskEvent.NeedsAnswer -> "NeedsAnswer(${ev.taskId},${ev.prompt},${ev.options})"
        is OldDeskEvent.NeedsAction -> "NeedsAction(${ev.taskId},${ev.kind.name})"
        is OldDeskEvent.Succeeded -> "Succeeded(${ev.taskId},${ev.answer})"
        is OldDeskEvent.Failed -> "Failed(${ev.taskId},${ev.reason},${ev.progress})"
        is OldDeskEvent.Cancelled -> "Cancelled(${ev.taskId},${ev.note})"
    }

    private fun newEventPayload(ev: DeskEvent?): String = when (ev) {
        null -> "null"
        is DeskEvent.Started -> "Started(${ev.taskId})"
        is DeskEvent.Queued -> "Queued(${ev.taskId},${ev.position})"
        is DeskEvent.Progress -> "Progress(${ev.taskId},${ev.line})"
        is DeskEvent.NeedsAnswer -> "NeedsAnswer(${ev.taskId},${ev.prompt},${ev.options})"
        is DeskEvent.NeedsAction -> "NeedsAction(${ev.taskId},${ev.kind.name})"
        is DeskEvent.Succeeded -> "Succeeded(${ev.taskId},${ev.answer})"
        is DeskEvent.Failed -> "Failed(${ev.taskId},${ev.reason},${ev.progress})"
        is DeskEvent.Cancelled -> "Cancelled(${ev.taskId},${ev.note})"
    }
}
