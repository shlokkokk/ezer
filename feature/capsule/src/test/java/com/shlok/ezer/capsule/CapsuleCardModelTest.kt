package com.shlok.ezer.capsule

import org.junit.Rule
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.cap.web.KeptPage
import com.shlok.ezer.task.ConfirmationNotifier
import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.chat.StepRow
import com.shlok.ezer.chat.StepState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CapsuleCardModelTest {
    @get:Rule val texts = EnglishStrings()

    private fun card(
        key: String, state: TaskState, kind: CapsuleKind = CapsuleKind.Running, line: String = "", ahead: Int = 0, behind: Int = 0,
        exchange: Exchange? = null, onScreen: Boolean = true,
    ) = CardRun(CapsuleRun(key, "c-$key", state, goal = "goal $key", exchange = exchange, onScreen = onScreen), kind, line, ahead = ahead, behind = behind)

    
    private fun keyOf(v: CardView?): String? = when (v) {
        is CardView.Detail -> v.run.run.key
        is CardView.Chat -> v.run?.run?.key
        else -> null
    }

    private val running = TaskState.Running(2, "note", "tap")

    @Test fun keptPageCardWhenNothingElse() {
        val kept = KeptPage(3, "c-k", "r-k", "play the course", "course.example.com", null, null, 0, 7_200_000)
        val v = CapsuleCards.of(emptyList(), null, idle = CardView.Chat("c-x"), kept = kept)
        assertEquals(CardView.Kept(kept), v)
        assertNull(CapsuleCards.input(v!!))
        assertNull(CapsuleCards.stopKey(v))
        assertEquals("c-k", CapsuleCards.conversationOf(v))
        assertEquals("a", keyOf(CapsuleCards.of(listOf(card("a", running)), null, kept = kept)))
    }

    @Test fun otherTasksCanBeChangedToFromTheCard() {
        val asks = card("b", TaskState.WaitingInput("what time?"), CapsuleKind.NeedAnswer)
        val works = card("a", running)
        assertTrue("one task needs no list", cardTasks(listOf(works), CapsuleCards.of(listOf(works))).isEmpty())
        val runs = listOf(asks, works)
        val first = cardTasks(runs, CapsuleCards.of(runs))
        assertEquals(listOf("c-a" to false, "c-b" to true), first.map { it.conversationId to it.open })
        val other = cardTasks(runs, CapsuleCards.of(runs, follow = "c-a"))
        assertEquals("the places stay, only the open one changes", first.map { it.conversationId }, other.map { it.conversationId })
        assertEquals(listOf("c-a"), other.filter { it.open }.map { it.conversationId })
        assertEquals("from a new chat a running task can be reached", 1, cardTasks(listOf(works), CardView.Chat(null, fresh = true)).size)
        assertTrue(cardTasks(runs, null).isEmpty())
    }

    @Test fun wordsSaidToOneTaskNeverAnswerAnother() {
        val works = card("a", running)
        val said = CapsuleCards.of(listOf(works))!!
        val asks = card("b", TaskState.WaitingInput("Which address?"), CapsuleKind.NeedAnswer)
        val now = CapsuleCards.again(said, listOf(asks, works))
        assertEquals("c-a", CapsuleCards.conversationOf(now))
        assertEquals(CardInputKind.Steer, CapsuleCards.input(now)?.kind)
        val done = CapsuleCards.again(said, listOf(asks, card("a", TaskState.Succeeded("ready"), CapsuleKind.Done)))
        assertEquals("a finished task goes on in its chat", CardInputKind.Continue, CapsuleCards.input(done)?.kind)
        val gone = CapsuleCards.again(said, listOf(asks))
        assertEquals("c-a" to CardInputKind.Start, CapsuleCards.conversationOf(gone) to CapsuleCards.input(gone)?.kind)
        val new = CardView.Chat(null, fresh = true)
        assertEquals("a new chat stays a new chat", new, CapsuleCards.again(new, listOf(asks)))
    }

    @Test fun theCardStaysWhereTheUserWrites() {
        val works = card("a", running)
        val asks = card("b", TaskState.WaitingInput("Which address?"), CapsuleKind.NeedAnswer)
        val runs = listOf(asks, works)
        assertEquals("b", keyOf(CapsuleCards.of(runs)))
        assertEquals("a", keyOf(CapsuleCards.held(CapsuleCards.of(listOf(works))!!, runs)))
        for (chat in listOf(CardView.Chat(null), CardView.Chat("c-x", title = "Trip"))) assertEquals(chat, CapsuleCards.held(chat, runs))
        assertEquals("a", keyOf(CapsuleCards.held(CardView.Chat("c-a"), runs)))
    }

    @Test fun oneRunOpensItsDetailDirectly() {
        val v = CapsuleCards.of(listOf(card("a", running)), null) as CardView.Detail
        assertEquals("a", v.run.run.key)
    }

    @Test fun severalRunsShowOnlyTheFirstInImportanceOrder() {
        val need = card("n", TaskState.WaitingInput("what time?"), CapsuleKind.NeedAnswer)
        val done = card("d", TaskState.Succeeded("ready"), CapsuleKind.Done)
        assertEquals("n", keyOf(CapsuleCards.of(listOf(need, card("a", running), done))))
        assertEquals("a", keyOf(CapsuleCards.of(listOf(card("a", running), done))))
        assertEquals("d", keyOf(CapsuleCards.of(listOf(done, card("e", TaskState.Cancelled, CapsuleKind.Cancelled)))))
        assertNull(CapsuleCards.of(emptyList(), "c-a"))
    }

    @Test fun taskCardOnlyWhileOperatingAScreenNow() {
        val waits = listOf(
            running to CapsuleKind.Running,
            TaskState.Held(GateReason("q")) to CapsuleKind.Held,
            TaskState.WaitingTakeover("login", "sign in") to CapsuleKind.NeedTakeover,
            TaskState.WaitingInput("what time?") to CapsuleKind.NeedAnswer,
            TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.send, "Zhang San", "see you tomorrow", null, "com.chat")) to CapsuleKind.NeedConfirm,
        )
        for ((s, k) in waits) {
            assertTrue("$s on screen", CapsuleCards.of(listOf(card("a", s, k)), null) is CardView.Detail)
            val chat = CapsuleCards.of(listOf(card("a", s, k, onScreen = false)), null) as CardView.Chat
            assertEquals("c-a", chat.target)
            assertEquals(CapsuleCards.content(card("a", s, k)), chat.content)
        }
    }

    @Test fun finishedAppTaskIsAChatCard() {
        for ((s, k) in listOf(
            TaskState.Succeeded("ready") to CapsuleKind.Done,
            TaskState.Failed("nothing found", FailKind.GaveUp) to CapsuleKind.Failed,
            TaskState.Cancelled to CapsuleKind.Cancelled,
        )) {
            assertTrue("$s", CapsuleCards.of(listOf(card("a", s, k, onScreen = true)), null) is CardView.Chat)
            assertTrue(!CapsuleCards.taskCard(card("a", s, k, onScreen = true)))
        }
        assertTrue(CapsuleCards.taskCard(card("a", running)))
        assertTrue(!CapsuleCards.taskCard(card("a", running, onScreen = false)))
    }

    @Test fun stopKeyWhileStillGoing() {
        assertEquals("a", CapsuleCards.stopKey(CapsuleCards.of(listOf(card("a", running)), null)!!))
        assertEquals("a", CapsuleCards.stopKey(CapsuleCards.of(listOf(card("a", running, onScreen = false)), null)!!))
        assertEquals("a", CapsuleCards.stopKey(CapsuleCards.of(listOf(card("a", TaskState.WaitingInput("what time?"), CapsuleKind.NeedAnswer, onScreen = false)), null)!!))
        assertNull(CapsuleCards.stopKey(CapsuleCards.of(listOf(card("a", TaskState.Succeeded("ready"), CapsuleKind.Done)), null)!!))
        assertNull(CapsuleCards.stopKey(CapsuleCards.of(listOf(card("a", TaskState.WaitingTakeover("login", "sign in"), CapsuleKind.NeedTakeover)), null)!!))
        assertNull(CapsuleCards.stopKey(CardView.Chat("c1")))
    }

    @Test fun workingListsAllStepsEndingWithTheCurrentLine() {
        val ex = Exchange("g", listOf("open shopping", "tap the search box", "type toothpaste", "see the result").map { StepRow(1, it, "", StepState.Ok) }, ExchangeStatus.Working, live = true)
        assertEquals(listOf("open shopping", "tap the search box", "type toothpaste", "see the result", "pick the best seller"), CapsuleCards.steps(ex, "pick the best seller"))
        assertEquals(listOf("open shopping", "tap the search box", "type toothpaste", "see the result"), CapsuleCards.steps(ex, "see the result"))
        assertEquals(listOf("Thinking about the next step"), CapsuleCards.steps(null, "Thinking about the next step"))
        assertEquals(CardContent.Working(listOf("Thinking")), CapsuleCards.content(card("a", running, line = "Thinking")))
    }

    @Test fun takeoverSaysWhyWithPaymentAndQueue() {
        val s = TaskState.WaitingTakeover("payment", "please enter the payment password", item = "toothpaste", amount = "¥19.9", address = "house")
        val first = CapsuleCards.content(card("a", s, CapsuleKind.NeedTakeover, "needs you: payment", behind = 2)) as CardContent.Takeover
        assertEquals("needs you: payment", first.need)
        assertEquals("please enter the payment password\nItem: toothpaste\nAmount: ¥19.9\nAddress: house", first.body)
        assertEquals("After this, 2 more are waiting for you", first.queueLine)
        assertTrue(first.canTakeOver)
        val queued = CapsuleCards.content(card("b", s, CapsuleKind.NeedTakeover, ahead = 1)) as CardContent.Takeover
        assertEquals(CapsuleCards.QUEUED_AHEAD, queued.queueLine)
        assertTrue(!queued.canTakeOver)
        assertNull((CapsuleCards.content(card("c", s, CapsuleKind.NeedTakeover)) as CardContent.Takeover).queueLine)
    }

    @Test fun confirmUsesTheChatCardCopy() {
        val s = TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.order, "shop", "two tubes of toothpaste", "¥19.9", "com.shop"))
        val ex = Exchange("g", emptyList(), ExchangeStatus.NeedsConfirmation("needs your approval: place order", "at shopping\namount:¥19.9", 42), live = true)
        assertEquals(CardContent.Confirm("needs your approval: place order", "at shopping\namount:¥19.9", 42), CapsuleCards.content(card("a", s, CapsuleKind.NeedConfirm, exchange = ex)))
        val raw = CapsuleCards.content(card("a", s, CapsuleKind.NeedConfirm)) as CardContent.Confirm
        assertEquals(ConfirmationNotifier.requestKey(s), raw.key)
        assertTrue(raw.body.contains("Amount: ¥19.9"))
    }

    @Test fun questionHeldAndResults() {
        assertEquals(CardContent.Question("which do you want?", listOf("big", "small")), CapsuleCards.content(card("a", TaskState.WaitingInput(" which do you want? ", listOf("big", "", "small")))))
        assertEquals(CardContent.Question("what time?", emptyList()), CapsuleCards.content(card("a", TaskState.WaitingInput("what time?"))))
        assertEquals(CardContent.Held("queued", true), CapsuleCards.content(card("a", TaskState.Held(GateReason("q", "queued", resumable = true)))))
        assertEquals(CardContent.Held("On hold", false), CapsuleCards.content(card("a", TaskState.Held(GateReason("q")))))
        assertEquals(CardContent.Result(CapsuleKind.Done), CapsuleCards.content(card("a", TaskState.Succeeded("order placed"))))
        assertEquals(CardContent.Result(CapsuleKind.Failed), CapsuleCards.content(card("a", TaskState.Failed("nothing found", FailKind.GaveUp))))
        assertEquals(CardContent.Result(CapsuleKind.Cancelled), CapsuleCards.content(card("a", TaskState.Cancelled)))
    }

    @Test fun workingStepsAreCappedKeepingTheNewest() {
        val ex = Exchange("g", (1..80).map { StepRow(1, "no $it steps done", "", StepState.Ok) }, ExchangeStatus.Working, live = true)
        val steps = CapsuleCards.steps(ex, "Thinking about the next step")
        assertEquals(CapsuleCards.STEPS, steps.size)
        assertEquals("no 32 steps done", steps.first())
        assertEquals("Thinking about the next step", steps.last())
    }

    @Test fun screenOnlyBesideWorkTakeoverAndHeld() {
        assertTrue(CapsuleCards.showsScreen(CardContent.Working(emptyList())))
        assertTrue(CapsuleCards.showsScreen(CardContent.Takeover("", "", null, true)))
        assertTrue(CapsuleCards.showsScreen(CardContent.Held("", false)))
        assertTrue(!CapsuleCards.showsScreen(CardContent.Question("", emptyList())))
        assertTrue(!CapsuleCards.showsScreen(CardContent.Result(CapsuleKind.Done)))
    }

    @Test fun inputGoesToTheRightPlace() {
        fun inputOf(state: TaskState, kind: CapsuleKind) = CapsuleCards.input(CapsuleCards.of(listOf(card("a", state, kind)), null)!!)?.kind
        assertEquals(CardInputKind.Steer, inputOf(running, CapsuleKind.Running))
        assertEquals(CardInputKind.Steer, inputOf(TaskState.Held(GateReason("q")), CapsuleKind.Held))
        assertEquals(CardInputKind.Answer, inputOf(TaskState.WaitingInput("what time?", listOf("8 o'clock")), CapsuleKind.NeedAnswer))
        assertEquals(CardInputKind.Continue, inputOf(TaskState.Succeeded("ready"), CapsuleKind.Done))
        assertEquals(CardInputKind.Continue, inputOf(TaskState.Failed("x", FailKind.Model), CapsuleKind.Failed))
        assertNull(inputOf(TaskState.WaitingTakeover("login", "sign in"), CapsuleKind.NeedTakeover))
        val confirm = TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.send, "Zhang San", "see you tomorrow", null, "com.chat"))
        assertNull(inputOf(confirm, CapsuleKind.NeedConfirm))
        assertEquals(CardInput(CapsuleCards.HINT_START, CardInputKind.Start), CapsuleCards.input(CardView.Chat(null)))
        assertEquals(CardInput(CapsuleCards.HINT_CONTINUE, CardInputKind.Continue), CapsuleCards.input(CapsuleCards.of(listOf(card("a", TaskState.Succeeded("ready"), CapsuleKind.Done)), null)!!))
        assertEquals(CardInputKind.Steer, CapsuleCards.input(CapsuleCards.of(listOf(card("a", running, onScreen = false)), null)!!)?.kind)
        assertNull(CapsuleCards.input(CapsuleCards.of(listOf(card("a", confirm, CapsuleKind.NeedConfirm, onScreen = false)), null)!!))
    }

    @Test fun wordsFromThePanelJoinOnlyATaskThatIsAtWorkOrAsks() {
        fun goes(vararg runs: CardRun, follow: String? = null) = CapsuleCards.handedIn(runs.toList(), follow).let { (to, kind) -> kind to CapsuleCards.conversationOf(to) }
        val own = CardInputKind.Start to null
        assertEquals(own, goes())
        val done = card("a", TaskState.Succeeded("sent"), CapsuleKind.Done)
        assertEquals(own, goes(done))
        assertEquals("not even into the chat that was followed last", own, goes(done, follow = CapsuleCards.conversationOf(CapsuleCards.of(listOf(done), null)!!)))
        assertEquals(own, goes(card("a", TaskState.Failed("x", FailKind.Model), CapsuleKind.Failed)))
        assertEquals(own, goes(card("a", TaskState.WaitingTakeover("login", "sign in"), CapsuleKind.NeedTakeover)))
        assertEquals(CardInputKind.Steer, goes(card("a", running)).first)
        val asks = card("b", TaskState.WaitingInput("what time?"), CapsuleKind.NeedAnswer)
        assertEquals(CardInputKind.Answer, goes(asks).first)
        assertEquals("a finished task does not hide one that asks", CardInputKind.Answer, goes(done, asks, follow = done.run.conversationId).first)
    }

    @Test fun wordsFromThePanelDoNotAnswerATaskThatAskedMeanwhile() {
        fun goes(task: String?, vararg runs: CardRun) =
            CapsuleCards.handedIn(runs.filter { it.run.conversationId == task }, task).let { (to, kind) -> kind to CapsuleCards.conversationOf(to) }
        val works = card("a", running)
        val asks = card("b", TaskState.WaitingInput("Which address?"), CapsuleKind.NeedAnswer)
        assertEquals(CardInputKind.Start to null, goes(null, asks))
        assertEquals(CardInputKind.Steer to "c-a", goes("c-a", asks, works))
        assertEquals("the task ended meanwhile", CardInputKind.Start to null, goes("c-a", asks, card("a", TaskState.Succeeded("x"), CapsuleKind.Done)))
    }

    @Test fun afterSendingTheCardFollowsThatConversation() {
        val done = card("a", TaskState.Succeeded("ready"), CapsuleKind.Done)
        val other = card("b", running)
        assertEquals("a", keyOf(CapsuleCards.of(listOf(other, done), follow = "c-a")))
        val again = card("a2", running).let { it.copy(run = it.run.copy(conversationId = "c-a")) }
        assertEquals("a2", keyOf(CapsuleCards.of(listOf(other, done, again), follow = "c-a")))
        assertEquals("b", keyOf(CapsuleCards.of(listOf(other, done), follow = "c-gone")))
    }

    @Test fun idleCardWhenNoRuns() {
        val idle = CardView.Chat("c1", title = "buy toothpaste")
        assertEquals(idle, CapsuleCards.of(emptyList(), null, idle = idle))
        assertEquals("c1", idle.target)
        assertNull(idle.copy(fresh = true).target)
        assertTrue(CapsuleCards.of(listOf(card("a", running)), null, idle = idle) is CardView.Detail)
    }

    
    @Test fun idleCardOfTheConversationOnScreenBeatsAnEndedRunFromAnother() {
        val ended = card("a", TaskState.Succeeded("ready"), CapsuleKind.Done)
        val fresh = CardView.Chat(null, fresh = true, current = true)
        assertEquals(fresh, CapsuleCards.of(listOf(ended), null, idle = fresh))
        assertTrue(CapsuleCards.of(listOf(card("r", running)), null, idle = fresh) is CardView.Detail)
        assertEquals("a", keyOf(CapsuleCards.of(listOf(ended), null, idle = CardView.Chat("c-a", current = true))))
        assertEquals("a", keyOf(CapsuleCards.of(listOf(ended), null, idle = CardView.Chat("c-z", title = "other things"))))
        val kept = KeptPage(3, "c-k", "r-k", "play the course", "course.example.com", null, null, 0, 7_200_000)
        assertEquals(CardView.Kept(kept), CapsuleCards.of(emptyList(), null, idle = fresh, kept = kept))
    }

    
    @Test fun followedEndedRunBeatsTheIdleCardOfTheCurrentConversation() {
        val ended = card("a", TaskState.Succeeded("ready"), CapsuleKind.Done)
        val current = CardView.Chat("c-z", current = true)
        assertEquals("a", keyOf(CapsuleCards.of(listOf(ended), follow = "c-a", idle = current)))
        assertEquals(current, CapsuleCards.of(listOf(ended), follow = "c-gone", idle = current))
    }

    @Test fun hideHintMentionsTheTileOnlyWhenItCanBeAdded() {
        val plain = CardCopy.hiddenHint()
        assertTrue(plain, "Settings › Floating capsule" in plain)
        assertFalse(plain, "tile" in plain)
        val tile = CardCopy.hiddenHint(tile = true)
        assertTrue(tile, "Settings › Floating capsule" in tile)
        assertTrue(tile, "“Ezer capsule” tile" in tile)
    }
}
