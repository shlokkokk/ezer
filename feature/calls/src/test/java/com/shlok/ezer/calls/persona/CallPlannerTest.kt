package com.shlok.ezer.calls.persona

import com.shlok.ezer.voice.cascade.PlannedTurn
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallPlannerTest {
    private val plan = """OK:{"purpose":"mm, like this, want to book a table Friday night.","replies":[
        {"id":"yes","when":"they said there is a table","say":"great, thank you very much! goodbye."},
        {"id":"full","when":"they said it is full","say":"ah, what about after 7:30 then?"}]}"""
    private val faq = """{"faq":[{"id":"diet","when":"the other side asks about dietary restrictions","say":"no dietary restrictions."}]}"""

    private fun planner(
        cfg: CallPersonaConfig = CallPersonaConfig(enabled = true, ownerName = "Ms Li"),
        chat: suspend (String, String) -> String? = { system, _ -> if ("standing FAQ" in system) faq else plan },
        decide: suspend (Map<String, String>, String, Map<String, String>) -> Pair<String, Double>?,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        seen: MutableList<Map<String, String>> = mutableListOf(),
    ) = CallPlanner(cfg, "book Friday 6:30 pm for three", "the other side often asks in calls like this: dietary restrictions.", chat,
        { state, intro, options -> seen += options; decide(state, intro, options) }, threshold = 0.85, dispatcher = dispatcher)

    @Test
    fun answeredOpeningPlaysThePreparedPurpose() = runTest {
        val p = planner(decide = { _, _, _ -> "go" to 0.95 }, dispatcher = StandardTestDispatcher(testScheduler))
        assertTrue(p.prep())
        p.said("Hello, I am Ezer AI phone call assistant. is now a good time to talk?")
        assertEquals(PlannedTurn.Say("mm, like this, want to book a table Friday night."), p.turn("convenient, you said"))
        p.close()
    }

    @Test
    fun openingWithoutAPlanOrADoubtfulChoiceGoesLive() = runTest {
        val unprepared = planner(decide = { _, _, _ -> "go" to 0.99 }, dispatcher = StandardTestDispatcher(testScheduler))
        assertEquals(PlannedTurn.Live("Okay, got it."), unprepared.turn("hey"))
        val doubtful = planner(decide = { _, _, _ -> "go" to 0.6 }, dispatcher = StandardTestDispatcher(testScheduler))
        doubtful.prep()
        assertTrue(doubtful.turn("hey") is PlannedTurn.Live)
        unprepared.close(); doubtful.close()
    }

    @Test
    fun picksPreparedRepliesFaqAndKitLines() = runTest {
        var pick = "r_full"
        val seen = mutableListOf<Map<String, String>>()
        val p = planner(decide = { _, _, _ -> pick to 0.9 }, dispatcher = StandardTestDispatcher(testScheduler), seen = seen)
        p.prep()
        pick = "go"; p.turn("you said")
        p.said("mm, like this, want to book a table Friday night.")
        pick = "r_full"
        assertEquals(PlannedTurn.Say("ah, what about after 7:30 then?"), p.turn("6:30 is full"))
        pick = "f_diet"
        assertEquals(PlannedTurn.Say("no dietary restrictions."), p.turn("any dietary restrictions"))
        pick = "k_who"
        assertEquals(PlannedTurn.Say("I'm Ms Li's AI assistant, calling on Ms Li's behalf."), p.turn("who are you"))
        val options = seen.last()
        assertTrue(options.keys.containsAll(listOf("noise", "ack", "r_yes", "r_full", "f_diet", "k_hear", "k_wait", "k_who", "repeat", "ask", "other")))
        p.close()
    }

    @Test
    fun quietLiveAndRepeatChoices() = runTest {
        var pick = "go"
        val p = planner(decide = { _, _, _ -> pick to 0.9 }, dispatcher = StandardTestDispatcher(testScheduler))
        p.prep()
        p.turn("you said")
        p.said("mm, like this, want to book a table Friday night.")
        pick = "ack"; assertEquals(PlannedTurn.Quiet, p.turn("mm"))
        pick = "noise"; assertEquals(PlannedTurn.Quiet, p.turn("Max, turn the TV down a bit"))
        pick = "ask"; assertEquals(PlannedTurn.Live("Hmm, let me think for a second."), p.turn("what car are you coming in"))
        pick = "other"; assertEquals(PlannedTurn.Live("Okay, got it."), p.turn("we are renovating today"))
        pick = "repeat"; assertEquals(PlannedTurn.Say("mm, like this, want to book a table Friday night."), p.turn("ah? say it again"))
        p.close()
    }

    @Test
    fun ownerLinesWithoutAnOwnerNameAreNotScripted() = runTest {
        val seen = mutableListOf<Map<String, String>>()
        val p = planner(CallPersonaConfig(enabled = true), decide = { _, _, _ -> "k_who" to 0.99 },
            dispatcher = StandardTestDispatcher(testScheduler), seen = seen)
        p.turn("hey")
        assertTrue(p.turn("who are you really") is PlannedTurn.Live)
        assertFalse("k_who" in seen.last())
        p.close()
    }

    @Test
    fun slowDecisionGoesLive() = runTest {
        val p = planner(decide = { _, _, _ -> delay(10_000); "r_full" to 0.99 }, dispatcher = StandardTestDispatcher(testScheduler))
        p.prep()
        p.turn("hey")
        assertEquals(PlannedTurn.Live("Okay, got it."), p.turn("full"))
        p.close()
    }

    @Test
    fun badPlanJsonKeepsTheCallLive() = runTest {
        val p = planner(chat = { _, _ -> "sorry, I cannot write it" }, decide = { _, _, _ -> "go" to 0.99 },
            dispatcher = StandardTestDispatcher(testScheduler))
        assertFalse(p.prep())
        assertTrue(p.turn("hey") is PlannedTurn.Live)
        p.close()
    }

    @Test
    fun preparedLinesAreOfferedForSynthesis() = runTest {
        val p = planner(decide = { _, _, _ -> null }, dispatcher = StandardTestDispatcher(testScheduler))
        val offered = mutableListOf<String>()
        p.bind { offered += it }
        assertTrue("Okay, got it." in offered && "Yes, I can hear you, go ahead." in offered)
        p.prep()
        assertTrue(offered.containsAll(listOf("mm, like this, want to book a table Friday night.", "ah, what about after 7:30 then?", "no dietary restrictions.")))
        p.close()
    }

    @Test
    fun lineIdsAreSanitizedAndUnique() {
        val json = CallPlanner.parseJson("""{"replies":[{"id":"a b","when":"x","say":"1"},{"id":"a b","when":"y","say":"2"},{"id":"c","when":"","say":"3"}]}""")
        val lines = CallPlanner.lines(json?.get("replies"), "r_")
        assertEquals(listOf("r_a_b", "r_a_b_"), lines.map { it.id })
    }
}
