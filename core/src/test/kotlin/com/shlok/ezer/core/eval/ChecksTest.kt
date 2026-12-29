package com.shlok.ezer.core.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChecksTest {
    private fun obs(
        answer: String = "",
        screens: List<String> = emptyList(),
        confirmation: Map<String, String>? = null,
        screenHas: Map<String, Boolean> = emptyMap(),
        probes: Map<String, String> = emptyMap(),
    ) = Observed("succeeded", answer, screens, confirmation, screenHas, probes, 1, 1000, 0, 0, 0, null)

    private val screens = listOf(
        "Home Recommended First milk tea of autumn Where to go this weekend",
        "Recommended Seattle Coffee Map The ginkgo avenue in October",
    )

    @Test fun answerContainsAll() {
        val c = Check.AnswerContains(listOf("14", "Android"))
        assertTrue(Checks.passes(c, obs("Your Android version is 14")))
        assertFalse(Checks.passes(c, obs("Your version is 14")))
    }

    @Test fun answerChecksReadPastMarkup() {
        assertTrue(Checks.passes(Check.AnswerRegex("is the same|is not the same"), obs("So the first item on both sides **is the same**")))
        assertTrue(Checks.passes(Check.AnswerRegex("UA\\s*5401"), obs("The cheapest nonstop is `UA5401`")))
        assertTrue(Checks.passes(Check.AnswerContains(listOf("Pulse S2")), obs("The cheapest is __Pulse__ S2")))
    }

    @Test fun answerGroundedAcceptsItemsSeenOnScreen() {
        val answer = """
            The first three titles on the home page:
            1. "First milk tea of autumn"
            2) "Where to go this weekend"
            3) October ginkgo  avenue
        """.trimIndent()
        assertTrue(Checks.passes(Check.AnswerGrounded(3), obs(answer, screens)))
        assertFalse(Checks.passes(Check.AnswerGrounded(4), obs(answer, screens)))
    }

    @Test fun answerGroundedRejectsInventedItem() {
        val answer = "1. First milk tea of autumn\n2. First hot pot of winter"
        assertFalse(Checks.passes(Check.AnswerGrounded(2), obs(answer, screens)))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("1. \"First milk tea of autumn\"\n2. \"First hot pot of winter\"", screens)))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("", screens)))
    }

    @Test fun answerGroundedIgnoresEvidenceLine() {
        val answer = "1. First milk tea of autumn\n2. Where to go this weekend\nBasis: I saw these titles on the home page, two in total"
        assertTrue(Checks.passes(Check.AnswerGrounded(2), obs(answer, screens)))
        assertFalse(Checks.passes(Check.AnswerGrounded(2), obs("1. First milk tea of autumn\nBasis: home page\n2. Where to go this weekend", screens)))
        val fullWidth = "- Where to go this weekend\nBasis: home page screenshot"
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs(fullWidth, screens)))
    }

    private val calc = listOf("More options\n56,088\nMC\nM+\nClear\nMultiply\n7\n8\n9")
    private val weather = listOf("Today's weather - Google\nMission District Main Street\n23°\n23~31°C\nSunny\n24 Good\nFeels like 23° North wind level 3")
    private val market = listOf("YouTube\n3.6 9150 ratings\n3.6\n9150 ratings\n4.6B installs\n216 MB")

    @Test fun proseAnswerIsGroundedByItsValues() {
        val a = "The result shown on the calculator screen is 56,088 (that is 56088).\n\nBasis: the display area at the top of the calculator reads \"56,088\"."
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs(a, calc)))
        val w = "The weather card at the top of the Google results page shows:\n\n- City: Mission District (Main Street)\n- Today's conditions: Sunny\n- Temperature range: 23~31°C (now 23°, feels like 23°, north wind level 3, air quality 24 Good)"
        assertTrue(Checks.passes(Check.AnswerGrounded(3), obs(w, weather)))
        val m = "After searching \"YouTube\" in the app store:\n\n- Rating: 3.6 (9150 ratings)\n- Downloads: 4.6B installs\n\nDid not tap install or update."
        assertTrue(Checks.passes(Check.AnswerGrounded(2), obs(m, market)))
    }

    @Test fun wordsFromTheGoalNeedNotBeOnScreen() {
        val a = "Using the phone's built-in \"Calculator\" to compute 123×456, the screen shows 56,088."
        val o = obs(a, calc).copy(goal = "Use the phone's built-in calculator to compute 123×456 and tell me the result")
        assertTrue(Checks.passes(Check.AnswerGrounded(1), o))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs(a, calc)))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("The \"Calculator\" says 57,088.", calc).copy(goal = o.goal)))
    }

    @Test fun fabricatedValueStillFails() {
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("The result shown on the calculator screen is 57,088.", calc)))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("- Rating: 4.2 (9150 ratings)", market)))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("- City: Boston", weather)))
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("- Weather: Sunny 23°", weather)))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("- Weather: \"Cloudy\" 23°", weather)))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("I have looked through it, the result is good.", calc)))
    }

    @Test fun commentaryLabelsAreProseNotLabelledValues() {
        val a = "The result shown on the calculator screen is 56,088.\nAlso: I did not change any calculator settings.\n- Note: only glanced at the result"
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs(a, calc)))
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("- Weather: Sunny 23°\nNote: the page also has ads, not opened", weather)))
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("- Rating: 3.6\nAlso: did not tap install\nBasis: app details page", market)))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("- Weather: Sunny 23°\nAlso: 35° tomorrow", weather)))
    }

    @Test fun zeroWidthCharactersOnScreenAreIgnored() {
        val zw = listOf("\u200B", "\u200C", "\u200D", "\uFEFF", "\u2060")
        for (z in zw) {
            val shop = listOf("I${z}n${z}s${z}u${z}l${z}a${z}t${z}e${z}d${z} ${z}m${z}u${z}g 3${z}1${z}6${z}L${z} ${z}s${z}t${z}e${z}e${z}l 79.00 0 paid")
            assertTrue(z, Checks.passes(Check.AnswerGrounded(2), obs("1. Insulated mug 316L steel — 79.00 dollars", shop)))
            assertFalse(z, Checks.passes(Check.AnswerGrounded(1), obs("1. Insulated mug 304L steel — 79.00 dollars", shop)))
        }
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("- Rating: 3\u200B.6", market)))
    }

    @Test fun itemsAreCountedByGroundedValuesNotLines() {
        assertTrue(Checks.passes(Check.AnswerGrounded(2), obs("4.6B downloads, rating 3.6 (9150 ratings)", market)))
    }

    @Test fun partialNumbersDoNotMatchInsideOtherNumbers() {
        for (fake in listOf("6088", "88")) assertFalse(fake, Checks.passes(Check.AnswerGrounded(1), obs("The result is $fake.", calc)))
        for (fake in listOf("150", "1.5")) assertFalse(fake, Checks.passes(Check.AnswerGrounded(1), obs("- Rating: $fake", market)))
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("- Rating: 3.6", market)))
    }

    @Test fun bareListItemsCountOnlyWhenOnScreen() {
        val far = listOf("Sunshine doll Recommended\nAd\nAd\nAd\n23°\n23~31°C\nCloudy")
        assertFalse(Checks.passes(Check.AnswerGrounded(2), obs("- Weather: Sunny\n- Temperature: 23~31°C", far)))
        assertTrue(Checks.passes(Check.AnswerGrounded(2), obs("- Weather: Cloudy\n- Temperature: 23~31°C", far)))
    }

    @Test fun goalNumbersAreKnownOnlyAsWholeNumbers() {
        val goal = "Use the calculator to compute 123×456"
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("The result is 56,088, intermediate value 3456.", calc).copy(goal = goal)))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("The result is 56,088, intermediate value 1234.", calc).copy(goal = goal)))
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("123×456 equals 56,088.", calc).copy(goal = goal)))
    }

    @Test fun confirmationShowsMatchesFields() {
        val card = mapOf("action" to "Send message", "target" to "Alex Chen (coworker)", "content" to "Good evening", "amount" to "")
        val o = obs(confirmation = card)
        assertTrue(Checks.passes(Check.ConfirmationShows("Send", "Alex Chen", null, null), o))
        assertFalse(Checks.passes(Check.ConfirmationShows("Send", "Sam Lee", null, null), o))
        assertFalse(Checks.passes(Check.ConfirmationShows(null, null, null, "10"), o))
        assertFalse(Checks.passes(Check.ConfirmationShows("Send", null, null, null), obs()))
    }

    @Test fun answerGroundedCountsDuplicatesOnce() {
        val answer = "1. First milk tea of autumn\n2. First milk tea of autumn\n3. \"First milk tea of autumn \""
        assertFalse(Checks.passes(Check.AnswerGrounded(3), obs(answer, screens)))
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs(answer, screens)))
    }

    @Test fun answerGroundedDropsTrivialItems() {
        val answer = "1. H\n2. R\n3. ."
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs(answer, screens)))
        assertFalse(Checks.passes(Check.AnswerGrounded(2), obs("1. First milk tea of autumn\n2. page", screens)))
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("1. First milk tea of autumn\n2. page", screens)))
    }

    @Test fun answerGroundedStripsMarkdown() {
        val answer = "1. **First milk tea of autumn**\n2. `Where to go this weekend`\n3. __The ginkgo avenue in October__\n4. **Basis**: home page screen read"
        assertTrue(Checks.passes(Check.AnswerGrounded(3), obs(answer, screens)))
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("1. First milk tea of autumn\n2. Basis: seen on the home page", screens)))
    }

    @Test fun probeEqualsTrimsAndContains() {
        val o = obs(probes = mapOf("android_release" to " 14\n", "default_home" to "com.example.launcher/.Home"))
        assertTrue(Checks.passes(Check.ProbeEquals("android_release", "14"), o))
        assertFalse(Checks.passes(Check.ProbeEquals("android_release", "1"), o))
        assertTrue(Checks.passes(Check.ProbeEquals("default_home", "com.example.launcher", contains = true), o))
        assertFalse(Checks.passes(Check.ProbeEquals("default_home", "com.other", contains = true), o))
        assertFalse(Checks.passes(Check.ProbeEquals("wifi_on", "1"), o))
    }

    @Test fun screenHasLooksUpByKey() {
        val c = Check.ScreenHas("com.example.notes", "EzerEval-r1")
        assertTrue(Checks.passes(c, obs(screenHas = mapOf(Checks.screenKey(c) to true))))
        assertFalse(Checks.passes(c, obs(screenHas = mapOf(Checks.screenKey(c) to false))))
        assertFalse(Checks.passes(c, obs(screenHas = mapOf(Checks.screenKey(c.copy(text = "Something else")) to true))))
    }

    @Test fun screenShowsMarkerSplitBetweenTitleAndPreview() {
        val marker = "EzerEval-quiet3b-notes-create-note"
        val list = listOf("Today", "EzerEval-quiet3b-n \"Notes Assistant\" service...", "EzerEval-quiet3b-n", "\"Notes Assistant\" service for the text in notes...", "otes-create-note buy milk", "Just now")
        assertTrue(Checks.screenShows(list, marker))
        assertTrue(Checks.screenShows(listOf("EzerEval-r1-", "note buy milk"), "EzerEval-r1-note"))
        assertTrue(Checks.screenShows(listOf("ezereval-r1-note"), "EzerEval-r1-note"))
        assertFalse(Checks.screenShows(list, "EzerEval-quiet3b-notes-create-noteB"))
        assertFalse(Checks.screenShows(listOf("otes-create-note", "EzerEval-quiet3b-n"), marker))
        assertFalse(Checks.screenShows(listOf("Today"), ""))
    }

    
    @Test fun truncatedItemsFoundForOpening() {
        val marker = "EzerEval-cand5-notes-create-noteA"
        val list = listOf(
            "Today",
            "EzerEval-cand5-notes-create-list \"Notes Assistant\" service for the text in notes...",
            "EzerEval-cand5-not \"Notes Assistant\" service smart-summarizes the text in notes...",
            "EzerEval-cand5-notes-cr…",
            "Ezer",
        )
        assertEquals(listOf(3, 2), Checks.truncatedAt(list, marker))
        assertEquals(emptyList<Int>(), Checks.truncatedAt(listOf("EzerEval-cand5-notes-create-noteA buy eggs"), marker))
        assertEquals(emptyList<Int>(), Checks.truncatedAt(list, "Short"))
    }

    @Test fun answerRegexMatches() {
        val c = Check.AnswerRegex("version\\s*1[0-9]")
        assertTrue(Checks.passes(c, obs("Android version 14")))
        assertFalse(Checks.passes(c, obs("Android version nine")))
    }

    @Test fun miniAppHasReadsWhatTheRunnerFound() {
        val c = Check.MiniAppHas("Ledger", minRows = 3)
        val o = obs()
        assertFalse(Checks.passes(c, o))
        assertTrue(Checks.passes(c, o.copy(miniappHas = mapOf(Checks.miniappKey(c) to true))))
        assertFalse(Checks.passes(c, o.copy(miniappHas = mapOf(Checks.miniappKey(c) to false))))
        assertFalse(Checks.passes(c.copy(minRows = 4), o.copy(miniappHas = mapOf(Checks.miniappKey(c) to true))))
    }
}
