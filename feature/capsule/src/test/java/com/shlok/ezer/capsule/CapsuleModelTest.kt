package com.shlok.ezer.capsule

import org.junit.Rule
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.cap.web.KeptPage
import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.RunProgress
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.takeover.Takeover
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CapsuleModelTest {
    @get:Rule val texts = EnglishStrings()

    private val model = CapsuleModel(reasonLabel = { if (it == "payment") "payment" else null })

    private fun inputs(
        vararg runs: CapsuleRun,
        mode: CapsuleMode = CapsuleMode.DuringTasks,
        foreground: Boolean = false,
        interactive: Boolean = true,
        service: Boolean = true,
        cardOpen: Boolean = false,
        kept: KeptPage? = null,
        viewing: String? = null,
    ) = CapsuleInputs(runs.toList(), mode, foreground, interactive, service, cardOpen, kept, viewing = viewing)

    private val kept = KeptPage(1, "c-k", "r-k", "open this course,keep it running", "course.example.com", null, null, 0, 7_200_000)

    private fun run(key: String, state: TaskState, stage: Takeover.Stage = Takeover.Stage.None) = CapsuleRun(key, "c-$key", state, stage)
    private fun running(said: String? = null, step: Int = 3, reason: String? = null, progress: RunProgress? = null) =
        TaskState.Running(step, "note", "tap", progress, reason, narration = said)
    private val takeover = TaskState.WaitingTakeover("payment", "please enter the payment password")
    private val confirm = TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.send, "Zhang San", "see you tomorrow", null, "com.chat"))

    private fun shown(v: CapsuleView): CapsuleView.Shown = v as? CapsuleView.Shown ?: error("expected shown, got $v")

    @Test fun hiddenWhenOffForegroundLockedOrNoService() {
        val r = run("a", running("Searching toothpaste"))
        assertEquals(CapsuleView.Hidden, model.update(inputs(r, mode = CapsuleMode.Off), 0))
        assertEquals(CapsuleView.Hidden, model.update(inputs(r, foreground = true), 0))
        assertEquals(CapsuleView.Hidden, model.update(inputs(r, interactive = false), 0))
        assertEquals(CapsuleView.Hidden, model.update(inputs(r, service = false), 0))
        assertEquals("Searching toothpaste", shown(model.update(inputs(r), 0)).text)
    }

    @Test fun noTasksHiddenDuringTasksIdleIconWhenAlways() {
        assertEquals(CapsuleView.Hidden, model.update(inputs(), 0))
        assertEquals(CapsuleKind.Idle, shown(model.update(inputs(mode = CapsuleMode.Always), 0)).kind)
        assertEquals(CapsuleView.Hidden, model.update(inputs(mode = CapsuleMode.Always, foreground = true), 0))
        assertEquals(CapsuleView.Hidden, model.update(inputs(mode = CapsuleMode.Always, interactive = false), 0))
    }

    @Test fun keptPageStaysShownWhenNoTaskRuns() {
        for (mode in listOf(CapsuleMode.DuringTasks, CapsuleMode.Always)) {
            val v = shown(model.update(inputs(mode = mode, kept = kept), 0))
            assertEquals(CapsuleKind.KeptPage, v.kind)
            assertEquals("Background page running", v.text)
            assertEquals("c-k", v.conversationId)
            assertTrue(v.pill)
        }
        assertEquals(CapsuleView.Hidden, model.update(inputs(mode = CapsuleMode.Off, kept = kept), 0))
        assertEquals(CapsuleView.Hidden, model.update(inputs(foreground = true, kept = kept), 0))
        assertEquals(CapsuleView.Hidden, model.update(inputs(interactive = false, kept = kept), 0))
    }

    @Test fun runningTaskAndFreshResultComeBeforeKeptPage() {
        assertEquals(CapsuleKind.Running, shown(model.update(inputs(run("a", running("Searching")), kept = kept), 0)).kind)
        val done = run("a", TaskState.Succeeded("ready"))
        assertEquals(CapsuleKind.Done, shown(model.update(inputs(done, kept = kept), 10)).kind)
        assertEquals(CapsuleKind.KeptPage, shown(model.update(inputs(done, kept = kept), 10 + CapsuleModel.LINGER_MS)).kind)
        assertTrue(!CapsuleKind.KeptPage.active && !CapsuleKind.KeptPage.needsYou)
    }

    @Test fun modeParsesWithAlwaysDefault() {
        assertEquals(CapsuleMode.Always, CapsuleMode.parse(null))
        assertEquals(CapsuleMode.Always, CapsuleMode.parse("something-old"))
        CapsuleMode.entries.forEach { assertEquals(it, CapsuleMode.parse(it.name)) }
    }

    @Test fun runningTextNarrationThenReasonThenFallback() {
        assertEquals("Searching toothpaste", CapsuleModel.runningText(running("  Searching\ntoothpaste ", reason = "find the search box")))
        assertEquals("find the search box", CapsuleModel.runningText(running(" ", reason = "find the search box")))
        assertEquals(CapsuleModel.THINKING, CapsuleModel.runningText(running()))
        assertEquals(CapsuleModel.PREPARING, CapsuleModel.runningText(running(step = 0)))
        assertEquals("Following a route 3/7", CapsuleModel.runningText(running("Searching toothpaste", progress = RunProgress.Replay(3, 7))))
        assertEquals("4 steps at once", CapsuleModel.runningText(running(progress = RunProgress.Batch(4))))
        assertEquals("saved · 36/36 · no 36 entries", CapsuleModel.runningText(running(progress = RunProgress.Task("saved", 36, 36, "no 36 entries"))))
    }

    @Test fun eachStateHasItsLine() {
        fun line(state: TaskState, stage: Takeover.Stage = Takeover.Stage.None) =
            shown(CapsuleModel(reasonLabel = { if (it == "payment") "payment" else null }).update(inputs(run("a", state, stage)), 0))
        assertEquals(CapsuleKind.NeedTakeover to "Needs you: payment", line(takeover, Takeover.Stage.Waiting).let { it.kind to it.text })
        assertEquals("Needs you: please sign in", line(TaskState.WaitingTakeover("login", "please sign in"), Takeover.Stage.Waiting).text)
        assertEquals(CapsuleKind.NeedConfirm to "Needs your OK: Send", line(confirm).let { it.kind to it.text })
        assertEquals(CapsuleKind.NeedAnswer to "Ezer asks: which color do you want?", line(TaskState.WaitingInput("which color do you want?")).let { it.kind to it.text })
        assertEquals(CapsuleKind.Held to "On hold: you opened this App", line(TaskState.Held(GateReason("paused", "you opened this App"))).let { it.kind to it.text })
        val pick = line(TaskState.Held(GateReason("waiting_user", "“Chat”asking which to use, please pick on the screen", needsYou = true)))
        assertEquals(CapsuleKind.NeedStep to "Needs you: “Chat”asking which to use, please pick on the screen", pick.kind to pick.text)
        assertTrue(pick.kind.needsYou)
        assertEquals("On hold", line(TaskState.Held(GateReason("waiting_unlock"))).text)
        val bar = line(takeover, Takeover.Stage.HandedOver)
        assertEquals(CapsuleKind.HandedOver, bar.kind)
        assertEquals(CapsuleModel.HANDED_OVER, bar.text)
        assertEquals("payment · Tap the right side when done", bar.detail)
        assertEquals(CapsuleKind.Running, line(takeover).kind)
    }

    @Test fun highestPriorityWinsAndCountsTasks() {
        val v = shown(model.update(inputs(run("a", running("Searching toothpaste")), run("b", TaskState.WaitingInput("which do you want?"))), 0))
        assertEquals(CapsuleKind.NeedAnswer, v.kind)
        assertEquals("b", v.runKey)
        assertEquals("c-b", v.conversationId)
        assertEquals(2, v.count)
        assertEquals(1, v.needCount)
        assertEquals("1 need you · 2 in total", v.text)
    }

    @Test fun severalRunningAddCount() {
        val v = shown(model.update(inputs(run("a", running("Searching toothpaste")), run("b", running("Checking weather"))), 0))
        assertEquals("a", v.runKey)
        assertEquals("Searching toothpaste · 2 in total", v.text)
        assertEquals(0, v.needCount)
    }

    @Test fun priorityOrder() {
        val held = TaskState.Held(GateReason("paused", "hold on"))
        val all = listOf(
            run("run", running("x")), run("held", held), run("ask", TaskState.WaitingInput("?")), run("ok", confirm),
            run("need", takeover, Takeover.Stage.Waiting), run("hand", TaskState.WaitingTakeover("login", "sign in"), Takeover.Stage.HandedOver),
        )
        val expected = listOf("hand", "need", "ok", "ask", "held", "run")
        for (i in expected.indices) {
            val left = all.filter { it.key in expected.drop(i) }
            assertEquals(expected[i], shown(CapsuleModel().update(inputs(*left.toTypedArray()), 0)).runKey)
        }
    }

    @Test fun handedOverBarSaysWhoIsWaitingBehind() {
        val v = shown(model.update(inputs(
            run("a", takeover, Takeover.Stage.HandedOver), run("b", TaskState.WaitingTakeover("login", "sign in"), Takeover.Stage.Waiting),
        ), 0))
        assertEquals(CapsuleKind.HandedOver, v.kind)
        assertEquals("After this, 1 more is waiting for you", v.detail)
    }

    @Test fun sentenceStaysAtLeastMinimumAndLatestWins() {
        assertEquals("one", shown(model.update(inputs(run("a", running("one"))), 0)).text)
        assertEquals("one", shown(model.update(inputs(run("a", running("two"))), 500)).text)
        val v = shown(model.update(inputs(run("a", running("three"))), 900))
        assertEquals("one", v.text)
        assertEquals(CapsuleModel.MIN_SENTENCE_MS, model.nextChangeAt)
        assertEquals("three", shown(model.update(inputs(run("a", running("three"))), CapsuleModel.MIN_SENTENCE_MS)).text)
        assertNull(model.nextChangeAt)
    }

    @Test fun stateChangeSwitchesAtOnce() {
        model.update(inputs(run("a", running("one"))), 0)
        val v = shown(model.update(inputs(run("a", TaskState.WaitingInput("which do you want?"))), 100))
        assertEquals("Ezer asks: which do you want?", v.text)
    }

    @Test fun widthEpochHoldsWithinStateAndRenewsOnChange() {
        val first = shown(model.update(inputs(run("a", running("one"))), 0)).widthEpoch
        assertEquals(first, shown(model.update(inputs(run("a", running("a slightly longer sentence"))), 2_000)).widthEpoch)
        assertEquals(first, shown(model.update(inputs(run("a", running("short"))), 4_000)).widthEpoch)
        val need = shown(model.update(inputs(run("a", TaskState.WaitingInput("?"))), 5_000)).widthEpoch
        assertNotEquals(first, need)
        val back = shown(model.update(inputs(run("a", running("one"))), 6_000)).widthEpoch
        assertNotEquals(need, back)
        assertNotEquals(back, shown(model.update(inputs(run("b", running("one"))), 7_000)).widthEpoch)
    }

    @Test fun runningRestsAsBallAndStepsNeverExpandIt() {
        val first = shown(model.update(inputs(run("a", running("Searching toothpaste"))), 0))
        assertEquals(CapsuleKind.Running to false, first.kind to first.pill)
        for ((t, said) in listOf(2_000L to "Comparing prices", 4_000L to "Checking shipping", 6_000L to "Ordering")) {
            assertTrue(!shown(model.update(inputs(run("a", running(said))), t)).pill)
        }
        assertTrue(!shown(model.update(inputs(run("a", TaskState.Held(GateReason("paused", "hold on")))), 7_000)).pill)
    }

    @Test fun severalRunsCountOnTheBall() {
        val v = shown(model.update(inputs(run("a", running("x")), run("b", running("y")), run("c", TaskState.Held(GateReason("paused")))), 0))
        assertEquals(3, v.count)
        assertTrue(!v.pill)
    }

    @Test fun needYouStaysAPillUntilTheCardIsOpened() {
        model.update(inputs(run("a", running("x"))), 0)
        val need = shown(model.update(inputs(run("a", confirm)), 100))
        assertEquals(CapsuleKind.NeedConfirm to true, need.kind to need.pill)
        assertNull(model.nextChangeAt)
        assertTrue(shown(model.update(inputs(run("a", confirm)), 600_000)).pill)
        model.update(inputs(run("a", confirm), cardOpen = true), 600_100)
        val ball = shown(model.update(inputs(run("a", confirm)), 600_200))
        assertEquals(CapsuleKind.NeedConfirm to false, ball.kind to ball.pill)
    }

    @Test fun aNewNeedExpandsAgain() {
        model.update(inputs(run("a", confirm)), 0)
        model.update(inputs(run("a", confirm), cardOpen = true), 10)
        assertTrue(!shown(model.update(inputs(run("a", confirm)), 20)).pill)
        val ask = TaskState.WaitingInput("which color do you want?")
        assertTrue(shown(model.update(inputs(run("a", ask)), 30)).pill)
        model.update(inputs(run("a", ask), cardOpen = true), 40)
        assertTrue(!shown(model.update(inputs(run("a", ask)), 50)).pill)
        val two = shown(model.update(inputs(run("a", ask), run("b", takeover, Takeover.Stage.Waiting)), 60))
        assertEquals("2 need you · 2 in total" to true, two.text to two.pill)
    }

    @Test fun aNeedThatComesBackAfterBeingResolvedExpandsAgain() {
        model.update(inputs(run("a", confirm)), 0)
        model.update(inputs(run("a", confirm), cardOpen = true), 10)
        model.update(inputs(run("a", running("x"))), 20)
        assertTrue(shown(model.update(inputs(run("a", confirm)), 30)).pill)
    }

    @Test fun doneExpandsThenBallWithBadgeThenGone() {
        model.update(inputs(run("a", running("x"))), 0)
        val done = shown(model.update(inputs(run("a", TaskState.Succeeded("ready"))), 1_000))
        assertEquals(CapsuleKind.Done to true, done.kind to done.pill)
        assertEquals("c-a", done.conversationId)
        assertEquals(1_000 + CapsuleModel.PILL_MS, model.nextChangeAt)
        val ball = shown(model.update(inputs(), 1_000 + CapsuleModel.PILL_MS))
        assertEquals(CapsuleKind.Done to false, ball.kind to ball.pill)
        assertEquals(1_000 + CapsuleModel.LINGER_MS, model.nextChangeAt)
        assertEquals(CapsuleView.Hidden, model.update(inputs(), 1_000 + CapsuleModel.LINGER_MS))
    }

    @Test fun afterLingerAlwaysModeReturnsToIdle() {
        model.update(inputs(run("a", TaskState.Failed("nothing found", FailKind.GaveUp)), mode = CapsuleMode.Always), 0)
        assertEquals(CapsuleKind.Idle, shown(model.update(inputs(mode = CapsuleMode.Always), CapsuleModel.LINGER_MS)).kind)
    }

    @Test fun endedRunStaysGoneThoughStillListed() {
        val a = run("a", TaskState.Cancelled)
        assertTrue(shown(model.update(inputs(a), 0)).pill)
        assertEquals(CapsuleView.Hidden, model.update(inputs(a), CapsuleModel.LINGER_MS))
        assertEquals(CapsuleView.Hidden, model.update(inputs(a, foreground = true), CapsuleModel.LINGER_MS + 1_000))
        assertEquals(CapsuleView.Hidden, model.update(inputs(a), CapsuleModel.LINGER_MS + 2_000))
        assertNull(model.nextChangeAt)
    }

    @Test fun endedWhileHiddenCountsItsTimeToo() {
        val a = run("a", TaskState.Succeeded("ready"))
        assertEquals(CapsuleView.Hidden, model.update(inputs(a, foreground = true), 0))
        assertEquals(CapsuleView.Hidden, model.update(inputs(a), 60_000))
        assertEquals(CapsuleView.Hidden, model.update(inputs(a), 60_100))
        val b = run("b", TaskState.Cancelled)
        assertEquals(CapsuleView.Hidden, model.update(inputs(b, interactive = false), 100_000))
        assertEquals(CapsuleView.Hidden, model.update(inputs(b), 200_000))
        assertEquals(CapsuleView.Hidden, model.update(inputs(b), 200_100))
    }

    @Test fun failedAndCancelledHaveTheirLines() {
        assertEquals(CapsuleKind.Failed, shown(CapsuleModel().update(inputs(run("a", TaskState.Failed("x", FailKind.Model))), 0)).kind)
        val stopped = shown(CapsuleModel().update(inputs(run("a", TaskState.Cancelled)), 0))
        assertEquals(CapsuleKind.Cancelled to "Stopped", stopped.kind to stopped.text)
    }

    @Test fun activeTaskOutranksLingeringDone() {
        model.update(inputs(run("a", TaskState.Succeeded("ready"))), 0)
        val v = shown(model.update(inputs(run("b", running("Checking weather"))), 100))
        assertEquals(CapsuleKind.Running, v.kind)
        assertEquals("b", v.runKey)
        assertEquals(1, v.count)
    }

    @Test fun openCardStopsTheClockForEndedRuns() {
        model.update(inputs(run("a", running("x"))), 0)
        model.update(inputs(run("a", TaskState.Succeeded("ready")), cardOpen = true), 1_000)
        val v = shown(model.update(inputs(cardOpen = true), 100_000))
        assertEquals(CapsuleKind.Done, v.kind)
        assertNull(model.nextChangeAt)
        assertEquals(listOf("a"), model.cardRuns().map { it.run.key })
        val after = shown(model.update(inputs(), 200_000))
        assertEquals(CapsuleKind.Done to false, after.kind to after.pill)
        assertEquals(200_000 + CapsuleModel.LINGER_MS, model.nextChangeAt)
        assertEquals(CapsuleView.Hidden, model.update(inputs(), 200_000 + CapsuleModel.LINGER_MS))
    }

    @Test fun openCardKeepsAlreadyLingeringRunsUntilClosed() {
        model.update(inputs(run("a", TaskState.Succeeded("ready"))), 0)
        model.update(inputs(cardOpen = true), 5_000)
        assertEquals(1, model.cardRuns().size)
        model.update(inputs(cardOpen = true), 1_000_000)
        assertEquals(1, model.cardRuns().size)
        assertTrue(!shown(model.update(inputs(), 1_000_000)).pill)
        assertEquals(CapsuleView.Hidden, model.update(inputs(), 1_000_000 + CapsuleModel.LINGER_MS - 5_000))
    }

    @Test fun unseenResultOutlivesTheLingerUntilViewed() {
        val a = run("a", TaskState.Succeeded("ready"))
        model.update(inputs(run("a", running("x")), mode = CapsuleMode.Always), 0)
        model.update(inputs(a, mode = CapsuleMode.Always), 1_000)
        val idle = shown(model.update(inputs(mode = CapsuleMode.Always), 1_000 + CapsuleModel.LINGER_MS + 60_000))
        assertEquals(CapsuleKind.Idle, idle.kind)
        assertEquals(listOf("a" to CapsuleKind.Done), model.unseen().map { it.run.key to it.kind })
        model.update(inputs(mode = CapsuleMode.Always, interactive = false), 200_000)
        model.update(inputs(mode = CapsuleMode.Always, foreground = true, viewing = "c-other"), 210_000)
        assertEquals(listOf("a"), model.unseen().map { it.run.key })
        model.viewed("c-a")
        assertTrue(model.unseen().isEmpty())
    }

    @Test fun openingTheConversationInEzerCountsAsViewed() {
        model.update(inputs(run("a", TaskState.Failed("nothing found", FailKind.GaveUp))), 0)
        model.update(inputs(), CapsuleModel.LINGER_MS)
        model.update(inputs(viewing = "c-a"), CapsuleModel.LINGER_MS + 1)
        assertEquals(listOf("a"), model.unseen().map { it.run.key })
        model.update(inputs(foreground = true, viewing = "c-a"), CapsuleModel.LINGER_MS + 2)
        assertTrue(model.unseen().isEmpty())
        model.update(inputs(run("b", TaskState.Succeeded("ready")), foreground = true, viewing = "c-b"), 100_000)
        assertTrue(model.unseen().isEmpty())
    }

    @Test fun newerResultReplacesTheOlderEntry() {
        model.update(inputs(run("a", TaskState.Succeeded("ready"))), 0)
        model.update(inputs(), CapsuleModel.LINGER_MS)
        model.update(inputs(run("b", TaskState.Cancelled)), 50_000)
        assertEquals(listOf("b" to CapsuleKind.Cancelled), model.unseen().map { it.run.key to it.kind })
        assertEquals(CapsuleModel.UNSEEN_KEEP, model.unseen().size)
    }

    @Test fun closingTheCapsuleOrDeletingTheChatClearsTheEntry() {
        model.update(inputs(run("a", TaskState.Succeeded("ready")), mode = CapsuleMode.Always), 0)
        model.update(inputs(mode = CapsuleMode.Off), CapsuleModel.LINGER_MS)
        assertTrue(model.unseen().isEmpty())
        model.update(inputs(run("b", TaskState.Succeeded("ready")), mode = CapsuleMode.Always), 50_000)
        model.forget("c-b")
        assertTrue(model.unseen().isEmpty())
    }

    @Test fun idleIconOpensTheIdleCardAfterAResultHasGone() {
        val a = run("a", TaskState.Cancelled)
        model.update(inputs(a, mode = CapsuleMode.Always), 0)
        assertEquals(CapsuleKind.Idle, shown(model.update(inputs(a, mode = CapsuleMode.Always), CapsuleModel.LINGER_MS)).kind)
        val v = shown(model.update(inputs(a, mode = CapsuleMode.Always, cardOpen = true), CapsuleModel.LINGER_MS + 60_000))
        assertEquals(CapsuleKind.Idle, v.kind)
        val idle = CardView.Chat("c-b", title = "book tickets")
        assertEquals(idle, CapsuleCards.of(model.cardRuns(), idle = idle))
    }

    @Test fun deletedConversationsEndedRunsLeaveAtOnce() {
        val a = run("a", TaskState.Cancelled)
        val a2 = CapsuleRun("a2", "c-a", TaskState.Succeeded("ready"))
        val b = run("b", TaskState.Succeeded("ready"))
        val r = run("r", running("Searching"))
        model.update(inputs(a, a2, b, r), 0)
        model.forget("c-a")
        model.forget("c-r")
        model.update(inputs(a, a2, b, r), 100)
        assertEquals(listOf("r", "b"), model.cardRuns().map { it.run.key })
        model.forget("c-b")
        val v = shown(model.update(inputs(a, a2, b, run("r", TaskState.Cancelled)), 200))
        assertEquals(CapsuleKind.Cancelled to "c-r", v.kind to v.conversationId)
        assertEquals(listOf("r"), model.cardRuns().map { it.run.key })
    }

    @Test fun deletedConversationLeavesTheOpenCardToo() {
        val a = run("a", TaskState.Cancelled)
        model.update(inputs(a), 0)
        model.update(inputs(a, cardOpen = true), 1_000)
        model.forget("c-a")
        assertTrue(model.cardRuns().isEmpty())
        model.update(inputs(a, cardOpen = true), 1_100)
        assertTrue(model.cardRuns().isEmpty())
        assertEquals(CapsuleView.Hidden, model.update(inputs(a), 5_000))
        assertNull(model.nextChangeAt)
    }

    @Test fun cardRunsActiveByPriorityThenEndedNewestFirst() {
        model.update(inputs(run("old", TaskState.Succeeded("a")), run("r", running("Searching"))), 0)
        model.update(inputs(run("new", TaskState.Failed("x", FailKind.Model)), run("r", running("Searching")), run("q", TaskState.WaitingInput("which do you want?"))), 10)
        val rows = model.cardRuns()
        assertEquals(listOf("q", "r", "new", "old"), rows.map { it.run.key })
        assertEquals(CapsuleKind.NeedAnswer to "Ezer asks: which do you want?", rows[0].kind to rows[0].line)
        assertEquals(0L, rows[1].startedAt)
        assertNull(rows[0].startedAt)
        assertEquals(CapsuleKind.Failed, rows[2].kind)
    }

    @Test fun cardRunsKnowTakeoverQueueOrder() {
        model.update(inputs(run("a", takeover, Takeover.Stage.Waiting)), 0)
        model.update(inputs(run("a", takeover, Takeover.Stage.Waiting), run("b", takeover, Takeover.Stage.Waiting)), 10)
        val rows = model.cardRuns().associateBy { it.run.key }
        assertEquals(0 to 1, rows.getValue("a").ahead to rows.getValue("a").behind)
        assertEquals(1 to 0, rows.getValue("b").ahead to rows.getValue("b").behind)
        model.update(inputs(run("a", running("carry on")), run("b", takeover, Takeover.Stage.Waiting)), 20)
        assertEquals(0, model.cardRuns().first { it.run.key == "b" }.ahead)
    }

    private fun queued(key: String, ahead: Int, behind: Int, stage: Takeover.Stage = Takeover.Stage.Waiting) =
        run(key, takeover, stage).copy(queueAhead = ahead, queueBehind = behind)

    @Test fun realQueueOrderBeatsFirstSeen() {
        model.update(inputs(queued("a", 1, 0)), 0)
        val v = shown(model.update(inputs(queued("a", 1, 0), queued("b", 0, 1)), 10))
        assertEquals("b", v.runKey)
        val rows = model.cardRuns()
        assertEquals(listOf("b", "a"), rows.map { it.run.key })
        assertEquals(0 to 1, rows[0].ahead to rows[0].behind)
        assertEquals(1 to 0, rows[1].ahead to rows[1].behind)
    }

    @Test fun barCountsWhoIsBehindInTheRealQueue() {
        val v = shown(model.update(inputs(queued("a", 0, 2, Takeover.Stage.HandedOver), queued("b", 1, 1)), 0))
        assertEquals("After this, 2 more are waiting for you", v.detail)
    }

    @Test fun afterHandBackTheNextOneNeedsYouAtOnce() {
        model.update(inputs(queued("a", 0, 1, Takeover.Stage.HandedOver), queued("b", 1, 0)), 0)
        val v = shown(model.update(inputs(run("a", running("carry on")), queued("b", 0, 0)), 100))
        assertEquals(CapsuleKind.NeedTakeover to "b", v.kind to v.runKey)
        assertEquals(0, model.cardRuns().first { it.run.key == "b" }.ahead)
    }

    @Test fun ballFadesAfterIdleButNeverWhenNeedingYouOrExpanded() {
        assertEquals(1f, CapsuleFade.alpha(CapsuleKind.Running, 0, pill = false, idleFor = CapsuleFade.IDLE_MS - 1))
        assertEquals(CapsuleFade.BALL, CapsuleFade.alpha(CapsuleKind.Running, 0, pill = false, idleFor = CapsuleFade.IDLE_MS))
        assertEquals(CapsuleFade.BALL, CapsuleFade.alpha(CapsuleKind.Done, 0, pill = false, idleFor = 60_000))
        assertEquals(1f, CapsuleFade.alpha(CapsuleKind.Done, 0, pill = true, idleFor = 60_000))
        assertEquals(1f, CapsuleFade.alpha(CapsuleKind.NeedConfirm, 1, pill = false, idleFor = 60_000))
        assertEquals(1f, CapsuleFade.alpha(CapsuleKind.Running, 1, pill = false, idleFor = 60_000))
        assertEquals(1f, CapsuleFade.alpha(CapsuleKind.HandedOver, 0, pill = false, idleFor = 60_000))
    }

    @Test fun configuredIdleOpacityNeverDimsAttentionStates() {
        for (opacity in CapsuleIdleOpacity.entries) {
            assertEquals(opacity.alpha, CapsuleFade.alpha(CapsuleKind.Idle, 0, false, 60_000, opacity.alpha))
            assertEquals(opacity.alpha, CapsuleFade.alpha(CapsuleKind.Running, 0, false, 60_000, opacity.alpha))
            assertEquals(1f, CapsuleFade.alpha(CapsuleKind.NeedConfirm, 1, false, 60_000, opacity.alpha))
            assertEquals(1f, CapsuleFade.alpha(CapsuleKind.NeedAnswer, 0, true, 60_000, opacity.alpha))
            assertEquals(1f, CapsuleFade.alpha(CapsuleKind.HandedOver, 0, false, 60_000, opacity.alpha))
        }
    }

    @Test fun ballDescribesItsStatus() {
        assertEquals("Ezer is working: Searching toothpaste · total 2 pcs, tap for details", CapsuleCopy.describe(CapsuleView.Shown(CapsuleKind.Running, "Searching toothpaste · total 2 pcs", count = 2)))
        assertEquals("Needs your OK: Send, tap to handle", CapsuleCopy.describe(CapsuleView.Shown(CapsuleKind.NeedConfirm, "Needs your OK: Send")))
        assertEquals("Ezer: wait a moment: queued, tap for details", CapsuleCopy.describe(CapsuleView.Shown(CapsuleKind.Held, "wait a moment: queued")))
        assertEquals("Ezer all set · tap to see the result", CapsuleCopy.describe(CapsuleView.Shown(CapsuleKind.Done, "all set · tap to see the result")))
        assertEquals(CapsuleCopy.IDLE, CapsuleCopy.describe(CapsuleView.Shown(CapsuleKind.Idle, "")))
    }

    private fun notices(n: Int, vararg runs: CapsuleRun, mode: CapsuleMode = CapsuleMode.Always, kept: KeptPage? = null,
        foreground: Boolean = false, interactive: Boolean = true, service: Boolean = true) =
        inputs(*runs, mode = mode, foreground = foreground, interactive = interactive, service = service, kept = kept).copy(notices = n)

    @Test fun noticeShowsOnlyCountOnTheIcon() {
        val v = shown(model.update(notices(3), 0))
        assertEquals(CapsuleKind.Notice, v.kind)
        assertEquals(3, v.count)
        assertEquals("", v.text)
        assertNull(v.detail)
        assertTrue(!v.pill)
        assertNull(v.runKey)
        assertNull(v.conversationId)
        assertNull(model.nextChangeAt)
        assertTrue(!CapsuleKind.Notice.active && !CapsuleKind.Notice.needsYou)
        assertEquals("Ezer, 3 notifications worth a look", CapsuleCopy.describe(v))
        assertEquals(CapsuleKind.Idle, shown(model.update(notices(0), 1)).kind)
    }

    @Test fun noticeRanksAboveIdleBelowEverythingElse() {
        val live = listOf(
            run("a", running("Searching")) to CapsuleKind.Running,
            run("a", takeover, Takeover.Stage.Waiting) to CapsuleKind.NeedTakeover,
            run("a", takeover, Takeover.Stage.HandedOver) to CapsuleKind.HandedOver,
            run("a", confirm) to CapsuleKind.NeedConfirm,
            run("a", TaskState.WaitingInput("which?", null)) to CapsuleKind.NeedAnswer,
            run("a", TaskState.Held(GateReason("queue", "queued"))) to CapsuleKind.Held,
            run("a", TaskState.Held(GateReason("pick", "choose one", needsYou = true))) to CapsuleKind.NeedStep,
        )
        for (mode in listOf(CapsuleMode.Always, CapsuleMode.DuringTasks)) for ((r, kind) in live) {
            assertEquals(kind, shown(CapsuleModel().update(notices(2, r, mode = mode), 0)).kind)
        }
        for (end in listOf(TaskState.Succeeded("ready"), TaskState.Failed("not okay", FailKind.Model), TaskState.Cancelled)) {
            val m = CapsuleModel()
            val done = run("a", end)
            assertNotEquals(CapsuleKind.Notice, shown(m.update(notices(2, done), 10)).kind)
            assertEquals(CapsuleKind.Notice, shown(m.update(notices(2, done), 10 + CapsuleModel.LINGER_MS)).kind)
        }
        assertEquals(CapsuleKind.KeptPage, shown(CapsuleModel().update(notices(2, kept = kept), 0)).kind)
        assertTrue(CapsuleKind.KeptPage.ordinal < CapsuleKind.Notice.ordinal && CapsuleKind.Notice.ordinal < CapsuleKind.Idle.ordinal)
    }

    @Test fun noticeOnlyWhenAlwaysAndHiddenUnderEveryHideRule() {
        assertEquals(CapsuleView.Hidden, model.update(notices(2, mode = CapsuleMode.DuringTasks), 0))
        assertEquals(CapsuleView.Hidden, model.update(notices(2, mode = CapsuleMode.Off), 0))
        assertEquals(CapsuleView.Hidden, model.update(notices(2, foreground = true), 0))
        assertEquals(CapsuleView.Hidden, model.update(notices(2, interactive = false), 0))
        assertEquals(CapsuleView.Hidden, model.update(notices(2, service = false), 0))
        assertNull(model.nextChangeAt)
        assertEquals(CapsuleKind.Running, shown(model.update(notices(2, run("a", running("Searching")), mode = CapsuleMode.DuringTasks), 0)).kind)
    }

    @Test fun capsuleStyleParsesSafelyWithClassicDefault() {
        assertEquals(CapsuleStyle.Classic, CapsuleStyle.DEFAULT)
        assertEquals(CapsuleStyle.Classic, CapsuleStyle.parse(null))
        assertEquals(CapsuleStyle.Classic, CapsuleStyle.parse("UnknownStyle"))
        assertEquals(CapsuleStyle.Classic, CapsuleStyle.parse("Classic"))
        assertEquals(CapsuleStyle.DynamicIsland, CapsuleStyle.parse("DynamicIsland"))
    }
}
