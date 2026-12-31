package com.shlok.ezer.capsule

import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.contracts.SteerNote
import com.shlok.ezer.contracts.SteerState
import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.strings.EnglishStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CapsuleThreadTest {
    @get:Rule val texts = EnglishStrings()

    private fun turn(user: String, outcome: String, status: String = "succeeded", runId: String? = null, steers: List<String> = emptyList()) =
        Turn(user, outcome, status, runId = runId, steers = steers)

    private fun live(key: String, state: TaskState, kind: CapsuleKind, runId: String? = null, draft: String? = null, line: String = "") = CardRun(
        CapsuleRun(key, "c1", state, goal = "question $key", runId = runId,
            exchange = Exchange("question $key", emptyList(), ExchangeStatus.Working, live = true, draft = draft)),
        kind, line,
    )

    private fun texts(t: ChatThread) = t.items.map {
        when (it) {
            is ThreadItem.User -> "you:${it.text}"
            is ThreadItem.Note -> "note:${it.text}"
            is ThreadItem.Answer -> if (it.cut) "break:${it.text}" else "ans:${it.text}"
        }
    }

    @Test fun chatTurnIsBubbleAndFullAnswer() {
        val t = CapsuleThreads.build(listOf(PastTurn(turn("are you there", "# at\n\n**something is up**please speak\n\n| items | value |\n|---|---|\n| a | 1 |\n"))), 10, emptyList())
        assertEquals(listOf("you:are you there", "ans:# at\n\n**something is up**please speak\n\n| items | value |\n|---|---|\n| a | 1 |"), texts(t))
        assertEquals("are you there", t.title)
    }

    @Test fun appTurnCollapsesToOneLineThenItsAnswer() {
        val past = listOf(
            PastTurn(turn("buy toothpaste", "order placed, total ¥19.9", runId = "r1"), places = listOf("shopping")),
            PastTurn(turn("check train tickets", "no tickets left", status = "failed", runId = "r2"), places = listOf("12306", "Browser", "map")),
            PastTurn(turn("send a message", "Cancelled", status = "cancelled"), places = listOf("Chat")),
        )
        assertEquals(listOf(
            "you:buy toothpaste", "note:✓ shopping · Done", "ans:order placed, total ¥19.9",
            "you:check train tickets", "note:12306, Browser and more · Didn’t work out", "ans:no tickets left",
            "you:send a message", "note:Chat · Stopped",
        ), texts(CapsuleThreads.build(past, 10, emptyList())))
    }

    @Test fun plainChatFailuresSayItAndSteersAreBubbles() {
        val past = listOf(
            PastTurn(turn("work it out", "the model did not reply", status = "failed")),
            PastTurn(turn("write a poem", "Cancelled", status = "cancelled", steers = listOf("shorter"))),
        )
        assertEquals(listOf("you:work it out", "note:Didn’t work out", "ans:the model did not reply", "you:write a poem", "you:shorter", "note:Stopped"), texts(CapsuleThreads.build(past, 10, emptyList())))
    }

    @Test fun deskRepliesAndReportsReadAsRepliesNotFailures() {
        val past = listOf(
            PastTurn(turn("check the weather for me", "good,I will have the background check", status = DeskTurn.STATUS, runId = "desk:1")),
            PastTurn(turn("", "weather checked:sunny", status = DeskTurn.REPORT_STATUS, runId = "desk:2")),
            PastTurn(turn("set one more alarm", "", status = DeskTurn.STATUS, runId = "desk:3")),
        )
        val t = CapsuleThreads.build(past, 10, emptyList())
        assertEquals(listOf("you:check the weather for me", "ans:good,I will have the background check", "ans:weather checked:sunny", "you:set one more alarm"), texts(t))
        assertTrue(t.items.none { it is ThreadItem.Note })
    }

    @Test fun deskTurnThatCouldNotReplyShowsItsReason() {
        val failed = Turn("look at this file", "", DeskTurn.STATUS, note = "the file is not ready", runId = "desk:1")
        assertEquals(listOf("you:look at this file", "note:Didn’t work out", "ans:the file is not ready"), texts(CapsuleThreads.build(listOf(PastTurn(failed)), 10, emptyList())))
    }

    @Test fun stoppedTurnShowsItsSummaryUnderTheNote() {
        val past = listOf(
            PastTurn(turn("look at settings", "looked at the network before stopping, Bluetooth;Display, sound not seen yet.", status = "cancelled", runId = "r1"), places = listOf("Settings")),
            PastTurn(turn("write a poem", "Cancelled", status = "cancelled", runId = "r2")),
        )
        assertEquals(listOf(
            "you:look at settings", "note:Settings · Stopped", "ans:looked at the network before stopping, Bluetooth;Display, sound not seen yet.",
            "you:write a poem", "note:Stopped", "note:Wrapping up what was done…",
        ), texts(CapsuleThreads.build(past, 10, emptyList(), summarizing = setOf("r2"))))
        assertEquals(listOf("you:write a poem", "note:Stopped"), texts(CapsuleThreads.build(past.drop(1), 10, emptyList())))
        val r = live("a", TaskState.Cancelled, CapsuleKind.Cancelled, runId = "r3")
        assertEquals(listOf("you:question a", "note:Stopped", "note:Wrapping up what was done…"),
            texts(CapsuleThreads.build(emptyList(), 10, listOf(r), summarizing = setOf("r3"))))
    }

    @Test fun oldEvidenceSectionIsDropped() {
        val t = CapsuleThreads.build(listOf(PastTurn(turn("what time do you open", "opens at nine\nevidence: official site"))), 10, emptyList())
        assertEquals(listOf("you:what time do you open", "ans:opens at nine"), texts(t))
    }

    @Test fun placesAreAppsAndSitesInOrder() {
        fun act(target: String?) = RunEvent.Activity(0, 1, "act", "tap", target)
        val acts = listOf(act("com.shop.app"), act("Site example.com"), act("com.shop.app"), act("ls -l"), act(null), act("/workspace/a.txt"))
        assertEquals(listOf("shopping", "example.com"), CapsuleThreads.places(acts) { if (it == "com.shop.app") "shopping" else it })
    }

    @Test fun streamingAnswerGrowsAfterTheQuestion() {
        val r = live("a", TaskState.Running(1, "n"), CapsuleKind.Running, runId = "ra", draft = "**today**sunny")
        val t = CapsuleThreads.build(listOf(PastTurn(turn("early", "Good morning", runId = "r0"))), 10, listOf(r))
        assertEquals(listOf("you:early", "ans:Good morning", "you:question a", "ans:**today**sunny"), texts(t))
        assertTrue((t.items.last() as ThreadItem.Answer).streaming)
        val thinking = live("a", TaskState.Running(1, "n"), CapsuleKind.Running, line = "Thinking about the next step")
        assertEquals(listOf("you:question a", "note:Thinking about the next step"), texts(CapsuleThreads.build(emptyList(), 10, listOf(thinking))))
    }

    @Test fun liveWaitsShowTheQuestionAndAppLine() {
        val ask = live("a", TaskState.WaitingInput("large or small?"), CapsuleKind.NeedAnswer)
        assertEquals(listOf("you:question a", "ans:large or small?"), texts(CapsuleThreads.build(emptyList(), 10, listOf(ask))))
        val inApp = live("b", TaskState.Running(2, "n"), CapsuleKind.Running, draft = "Looking")
        assertEquals(listOf("you:question b", "note:shopping · Working", "ans:Looking"),
            texts(CapsuleThreads.build(emptyList(), 10, listOf(inApp)) { listOf("shopping") }))
        val done = live("c", TaskState.Succeeded("ready"), CapsuleKind.Done)
        assertEquals(listOf("you:question c", "note:✓ shopping · Done", "ans:ready"),
            texts(CapsuleThreads.build(emptyList(), 10, listOf(done)) { listOf("shopping") }))
    }

    @Test fun liveTailSkipsWhatIsAlreadyRecorded() {
        val recorded = live("a", TaskState.Succeeded("ready"), CapsuleKind.Done, runId = "r1")
        val notYet = live("b", TaskState.Failed("x", FailKind.Model), CapsuleKind.Failed, runId = "r2")
        val queuedCancel = live("c", TaskState.Cancelled, CapsuleKind.Cancelled)
        val going = live("d", TaskState.Running(1, "n"), CapsuleKind.Running)
        val other = live("e", TaskState.Running(1, "n"), CapsuleKind.Running).let { it.copy(run = it.run.copy(conversationId = "c2")) }
        val tail = CapsuleThreads.liveTail(listOf(going, other, notYet, recorded, queuedCancel), "c1", setOf("r1"))
        assertEquals(listOf("b", "d"), tail.map { it.run.key })
    }

    @Test fun keysStayWhenTheLiveTurnGetsRecorded() {
        val r = live("a", TaskState.Succeeded("ready"), CapsuleKind.Done, runId = "r9")
        val before = CapsuleThreads.build(emptyList(), 10, listOf(r)).items.map { it.key }
        val after = CapsuleThreads.build(listOf(PastTurn(turn("question a", "ready", runId = "r9"))), 10, emptyList()).items.map { it.key }
        assertEquals(before, after)
    }

    @Test fun latestTenTurnsFirstThenEarlier() {
        val past = (1..25).map { PastTurn(turn("ask $it", "ans $it", runId = "r$it")) }
        val first = CapsuleThreads.build(past, CapsuleThreads.PAGE, emptyList())
        assertTrue(first.hasEarlier)
        assertEquals("you:ask 16", texts(first).first())
        assertEquals("ask 1", first.title)
        val more = CapsuleThreads.build(past, CapsuleThreads.PAGE * 2, emptyList())
        assertEquals("you:ask 6", texts(more).first())
        assertEquals(first.items.map { it.key }, more.items.takeLast(first.items.size).map { it.key })
        val all = CapsuleThreads.build(past, CapsuleThreads.PAGE * 3, emptyList())
        assertTrue(!all.hasEarlier)
        assertEquals(50, all.items.size)
    }

    @Test fun anchorIsTheLatestQuestion() {
        val past = listOf(PastTurn(turn("one", "A")), PastTurn(turn("two", "B\na very long answer")))
        val t = CapsuleThreads.build(past, 10, emptyList())
        assertEquals(2, t.anchor)
        assertEquals(ThreadItem.User("p1-u0", "two"), t.items[t.anchor])
        val going = CapsuleThreads.build(past, 10, listOf(live("a", TaskState.Running(1, "n"), CapsuleKind.Running, draft = "Writing")))
        assertEquals("you:question a", texts(going)[going.anchor])
        assertEquals(0, ChatThread(emptyList()).anchor)
    }

    @Test fun liveSteersFollowTheGoalWithWhereTheyWent() {
        val base = live("a", TaskState.Running(1, "n"), CapsuleKind.Running, draft = "Writing")
        val run = base.copy(run = base.run.copy(steers = listOf(
            SteerNote("s1", "change to the day after tomorrow", SteerState.Joined),
            SteerNote("s2", "also order lunch", SteerState.Received),
        )))
        val t = CapsuleThreads.build(emptyList(), 10, listOf(run))
        val users = t.items.filterIsInstance<ThreadItem.User>()
        assertEquals(listOf("question a", "change to the day after tomorrow", "also order lunch"), users.map { it.text })
        assertEquals(listOf(null, "Added to the current task", "Got it. The next step will adjust the current task"), users.map { it.note })
        assertEquals("you:also order lunch", texts(t)[t.anchor])
        assertEquals(t.items.size, t.items.map { it.key }.toSet().size)
    }

    @Test fun withdrawnSteersAreNotShown() {
        val base = live("a", TaskState.Running(1, "n"), CapsuleKind.Running)
        val run = base.copy(run = base.run.copy(steers = listOf(
            SteerNote("s1", "withdrawn words", SteerState.Withdrawn),
            SteerNote("s2", "message left", SteerState.Received),
        )))
        val t = CapsuleThreads.build(emptyList(), 10, listOf(run))
        assertEquals(listOf("question a", "message left"), t.items.filterIsInstance<ThreadItem.User>().map { it.text })
    }

    @Test fun interruptedReplySitsAboveItsSteer() {
        val past = listOf(PastTurn(Turn("check the forecast", "cloudy tomorrow", "succeeded", runId = "r1",
            steers = listOf("change it to check tomorrow", "also check the day after tomorrow"), interruptedReplies = listOf("sunny today,highest", ""))))
        assertEquals(listOf("you:check the forecast", "break:sunny today,highest", "you:change it to check tomorrow", "you:also check the day after tomorrow", "ans:cloudy tomorrow"),
            texts(CapsuleThreads.build(past, 10, emptyList())))

        val base = live("a", TaskState.Running(2, "n"), CapsuleKind.Running, draft = "tomorrow")
        val run = base.copy(run = base.run.copy(steers = listOf(SteerNote("s1", "change it to check tomorrow", SteerState.Joined, interrupted = "sunny today,highest"))))
        val t = CapsuleThreads.build(emptyList(), 10, listOf(run))
        assertEquals(listOf("you:question a", "break:sunny today,highest", "you:change it to check tomorrow", "ans:tomorrow"), texts(t))
        assertEquals(t.items.size, t.items.map { it.key }.toSet().size)
        assertEquals("you:change it to check tomorrow", texts(t)[t.anchor])
    }

    @Test fun finishedReplyAndWaitingSteerOrder() {
        val past = listOf(PastTurn(Turn("check the forecast", "cloudy tomorrow", "succeeded", runId = "r1",
            steers = listOf("change it to check tomorrow"), finishedReplies = listOf("sunny today,highest 25 degrees."))))
        assertEquals(listOf("you:check the forecast", "ans:sunny today,highest 25 degrees.", "you:change it to check tomorrow", "ans:cloudy tomorrow"),
            texts(CapsuleThreads.build(past, 10, emptyList())))

        val base = live("a", TaskState.Running(2, "n"), CapsuleKind.Running, draft = "tomorrow mostly")
        val run = base.copy(run = base.run.copy(steers = listOf(
            SteerNote("s1", "change it to check tomorrow", SteerState.Joined, finished = "sunny today"),
            SteerNote("s2", "keep it brief", SteerState.Received),
        )))
        val t = CapsuleThreads.build(emptyList(), 10, listOf(run))
        assertEquals(listOf("you:question a", "ans:sunny today", "you:change it to check tomorrow", "ans:tomorrow mostly", "you:keep it brief"), texts(t))
        assertEquals(t.items.size, t.items.map { it.key }.toSet().size)
        assertEquals("you:keep it brief", texts(t)[t.anchor])
    }
}
