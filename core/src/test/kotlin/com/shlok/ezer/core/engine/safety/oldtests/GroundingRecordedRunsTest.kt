package com.shlok.ezer.core.engine.safety.oldtests

import com.shlok.ezer.core.safety.verify.*
import com.shlok.ezer.core.engine.safety.verify.Grounding
import com.shlok.ezer.core.engine.safety.verify.Verifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GroundingRecordedRunsTest {
    
    private val today = LocalDate.of(2026, 10, 24)

    private val beijingPage = listOf(
        "Updated 18:00 | Data source National Weather Service",
        "This weekend (10/24 to 25) rain continues along much of the east coast, heavier today; meanwhile rain increases in the north.",
        "25 (Tomorrow) Light rain 12℃/9℃ <Level 3",
        "26 (Day after) overcast to sunny 16℃/6℃ <Level 3",
    ).joinToString("\n")
    private val beijingGoal = "Use the web to check tomorrow's weather in Boston and tell me the high and the low"
    private val beijingAnswer = "Found tomorrow's (10/25, Sunday) weather in Boston.\n\n- Weather: light rain\n- High: 12℃\n- Low: 9℃\n\n" +
        "Basis: the 7-day forecast page for Boston, where the \"25 (Tomorrow)\" column shows \"light rain 12℃/9℃ <Level 3\", updated 18:00, data source National Weather Service."

    @Test fun dateResolvedFromRunClockIsKnown() {
        val without = Grounding.check(beijingGoal, beijingAnswer, listOf(beijingPage))
        assertEquals(false, without.found)
        assertEquals(listOf("10/25"), without.unmatched.map { it.text })
        assertEquals(true, Grounding.check(beijingGoal, beijingAnswer, listOf(beijingPage), today).found)
        val cities = "Tomorrow's (2026/10/25) highs for three cities on weather.gov:\n\n• Boston: high 12℃ (tomorrow light rain, 12℃/9℃)\n\n" +
            "Basis: weather.gov 7-day forecast page, Boston shows \"25 (Tomorrow) Light rain 12℃/9℃\"."
        assertEquals(true, Grounding.check("Use the web to check tomorrow's high in Boston", cities, listOf(beijingPage), today).found)
        val week = "27 (Tuesday) sunny 16℃/2℃ <Level 3"
        assertEquals(true, Grounding.check("Boston weather on Tuesday", "On Tuesday (10/27) Boston is sunny, high: 16℃\nBasis: \"sunny 16℃/2℃\"", listOf(week), today).found)
    }

    @Test fun clockOnlyVouchesForRelativeDaysTheEvidenceMentions() {
        fun unmatched(answer: String, page: String = beijingPage, goal: String = beijingGoal) =
            Grounding.check(goal, answer, listOf(page), today).unmatched.map { it.text }
        assertEquals(listOf("10/27"), unmatched("On Tuesday (10/27) Boston is sunny, high: 12℃\nBasis: \"light rain 12℃/9℃ <Level 3\""))
        assertEquals(listOf("10/27"), unmatched(beijingAnswer.replace("10/25", "10/27"), beijingPage + "\n29 light rain 10/29"))
        val plainPage = "25 light rain 12℃/9℃ <Level 3"
        assertEquals(listOf("10/25"), unmatched("Tomorrow (10/25) light rain in Boston, high: 12℃\nBasis: \"light rain 12℃/9℃ <Level 3\"", plainPage, "Boston weather"))
        assertTrue("10/25" in unmatched("Tomorrow in Boston \"10/25 light rain\", high: 12℃\nBasis: \"light rain 12℃/9℃ <Level 3\""))
        assertEquals(listOf("10/25"), unmatched("Tomorrow (10/25) light rain in Boston, high: 12℃\nBasis: the page says 10/25 light rain 12℃/9℃"))
        assertEquals(listOf("10:27"), unmatched("Updated today 10:27, light rain tomorrow, high: 12℃\nBasis: \"light rain 12℃/9℃ <Level 3\""))
        assertEquals(listOf("11/5"), unmatched(beijingAnswer.replace("10/25", "11/5")))
        assertEquals(listOf("31"), unmatched(beijingAnswer.replace("High: 12℃", "High: 31℃")))
    }

    @Test fun quotedStatusIsEvidenceOnlyWhenTheScreenShowsThatWord() {
        val goal = "Check whether Bluetooth is on"
        val answer = "Bluetooth is on: the Bluetooth page shows \"On\"."
        assertEquals(true, Grounding.check(goal, answer, listOf("Bluetooth\nOn")).found)
        assertEquals(null, Grounding.check(goal, answer, listOf("Connection settings\nOff")).found)
        assertEquals(false, Grounding.check("Check Bluetooth", answer, listOf("Connection settings\nOff")).found)
    }

    private val riverPages = listOf(
        "The Mississippi, a river that flows south and finally reaches the Gulf. Total length 6363 km [16] (some say 6236 km, some 6380 km, some 6397 km, some 6403 km, some over 6300 km [66]). It is the first river of the country.",
        "The Missouri, a large river in the north, finally joins the Mississippi. The Missouri total length about 5464 km [51], basin area about 794.7 thousand square km.",
        "web_navigate: URL https://wiki.example.com/cj, page title \"Mississippi (river flowing to the Gulf)_Wiki\"",
        "web_navigate: URL https://wiki.example.com/hh, page title \"Missouri (river in the north)_Wiki\"",
    )
    private val riverGoal = "Use the web to look up the lengths of the Mississippi and the Missouri, and tell me which is longer and by about how many km"
    private fun riverAnswer(diff: String) = "Both lengths were found in the wiki article text:\n\n" +
        "- Mississippi: total length 6363 km (the article also notes 6236, 6380, 6397, 6403 and over 6300 km).\n- Missouri: total length about 5464 km.\n\n" +
        "Comparison: the Mississippi is longer, $diff.\n\n" +
        "Basis: wiki article \"Mississippi (river flowing to the Gulf)\" text \"Total length 6363 km\"; \"Missouri (river in the north)\" text \"total length about 5464 km\"."

    @Test fun explicitComputationOfGroundedNumbersIsGrounded() {
        assertEquals(true, Grounding.check(riverGoal, riverAnswer("6363−5464=899 km"), riverPages).found)
        assertEquals(true, Grounding.check(riverGoal, riverAnswer("6363 km - 5464 km = 899 km"), riverPages).found)
        assertEquals(true, Grounding.check(riverGoal, riverAnswer("6363−5464≈900 km"), riverPages).found)
        assertEquals(true, Grounding.check(riverGoal, riverAnswer("6363−5464=about 900 km"), riverPages).found)
        assertEquals(true, Grounding.check(riverGoal, riverAnswer("6363÷5464=116.5%"), riverPages).found)
        val prices = listOf("Phone $1999", "Headphones $299")
        assertEquals(true, Grounding.check("Compare the prices", "Phone $1999, headphones $299, $1999 − $299 = $1700\nBasis: \"Phone $1999\"", prices).found)
        assertEquals(emptyList<String>(), Grounding.check("How much is it", "Price about 2000 dollars\nBasis: \"Price 1999 dollars\"", listOf("Price 1999 dollars")).unmatched.map { it.text })
    }

    @Test fun inventedNumberIsStillRejected() {
        fun unmatched(goal: String, answer: String, screens: List<String>) = Grounding.check(goal, answer, screens).unmatched.map { it.text }
        assertEquals(listOf("899"), unmatched(riverGoal, riverAnswer("longer than the Missouri by about 899 km"), riverPages))
        assertEquals(listOf("1234"), unmatched(riverGoal, riverAnswer("longer than the Missouri by 1234 km"), riverPages))
        assertEquals(listOf("999"), unmatched(riverGoal, riverAnswer("6363−5464=999 km"), riverPages))
        assertEquals(listOf("1000"), unmatched(riverGoal, riverAnswer("6363−5464≈1000 km"), riverPages))
        assertEquals(listOf("5063", "1300"), unmatched(riverGoal, riverAnswer("6363−5063=1300 km"), riverPages))
        val prices = listOf("Phone $1999", "Headphones $299")
        assertEquals(listOf("1700"), unmatched("Compare the prices", "Phone $1999, headphones $299, $1700 in total\nBasis: \"Phone $1999\"", prices))
        assertEquals(listOf("1700"), unmatched("Compare the prices", "Phone $1999, headphones $299, tablet $1700\nBasis: \"Phone $1999\"", prices))
        assertTrue("100" in unmatched("What is the battery level", "Battery: 100%\nBasis: \"Battery 96%\"", listOf("Battery 96%")))
        assertTrue("40" in unmatched("What is the battery level", "Battery 96%, about 40% used\nBasis: \"Battery 96%\"", listOf("Battery 96%")))
        assertEquals(listOf("2000"), unmatched("How much is it", "Price 2000 dollars\nBasis: \"Price 1999 dollars\"", listOf("Price 1999 dollars")))
        assertEquals(listOf("3950.6"), unmatched("Use the calculator to divide 98765 by 25", "98765÷25=3950.6\nBasis: the calculator screen \"98765÷25\"", listOf("98765÷25")))
    }

    @Test fun numbersOnScreenMustBeWholeTokens() {
        val hash = "https://bkimg.cdn.bcebos.com/smart/d50735fae6cd7b899e51bc8a177c55a7d933c895a038-bkimg-process,v_1"
        val answer = riverAnswer("longer than the Missouri by about 899 km")
        assertEquals(listOf("899"), Grounding.check(riverGoal, answer, riverPages + hash).unmatched.map { it.text })
        assertEquals(emptyList<String>(), Grounding.check(riverGoal, answer, riverPages + "The Mississippi is longer than the Missouri by about 899 km").unmatched.map { it.text })
        assertEquals(false, Grounding.check("Number", "The number is 899 exactly\nBasis: \"Order\"", listOf("Order a3f899c")).found)
        assertEquals(true, Grounding.check("How much storage", "Storage: 128GB\nBasis: \"Storage 128GB\"", listOf("Storage 128GB")).found)
        assertEquals(true, Grounding.check("Price", "Price: 1,299.50 dollars\nBasis: \"Price\"", listOf("Price $1,299.50")).found)
        assertEquals(emptyList<String>(), Grounding.check("Train number", "Train: G7541\nBasis: \"Book train G7541\"", listOf("Book train G7541 leaving Boston South at 05:52")).unmatched.map { it.text })
        assertEquals(listOf("G9999"), Grounding.check("Train number", "Train G9999 leaves 05:52\nBasis: \"Book train G7541\"", listOf("Book train G7541 leaving Boston South at 05:52")).unmatched.map { it.text })
        assertEquals(listOf("10/25"), Grounding.check("Which day", "The date is 10/25\nBasis: \"Image\"", listOf("Image https://x.cn/p/img10x25b.jpg")).unmatched.map { it.text })
    }

    @Test fun goalNumbersAreKnownByValue() {
        assertEquals(true, Grounding.check("Use the calculator to divide 1000.0 by 8", "1000 divided by 8 is 125.0\nBasis: the calculator screen \"125\"", listOf("125")).found)
    }

    private val trainRows = listOf(
        "Book train G7541 leaving Boston South at 05:52, reaching New York Penn at 06:51, same day, duration 00:59",
        "Book train G1321 leaving Boston South at 06:07, reaching New York Penn at 06:56, same day, duration 00:49",
        "Book train G7331 leaving Boston South at 06:13, reaching New York Penn at 07:07, same day, duration 00:54",
    ).joinToString("\n")
    private val trainAnswer = "Trains from Boston to New York tomorrow (2026-10-25):\n\n| G7541 | Boston South 05:52 | New York Penn 06:51 |\n| G1321 | Boston South 06:07 | New York Penn 06:56 |\n\n" +
        "Basis: the result list on the ticket page shows \"Book train G7541 leaving Boston South at 05:52, reaching New York Penn at 06:51…\" \"Book train G1321 leaving Boston South at 06:07, reaching New York Penn at 06:56…\" and so on."

    @Test fun agentEllipsisOnCompleteLineIsNotTruncation() {
        assertFalse(Grounding.builtOnTruncated(trainAnswer, listOf(trainRows)))
        val pass = Verification(Verdict.Pass, listOf(CriterionCheck("Lists at least three train numbers", "met", "Book train G7541 leaving Boston South at 05:52")), "On screen")
        assertEquals(Verdict.Pass, Verifier.backstop(pass, "Check tomorrow's trains from Boston to New York on Amtrak", trainAnswer, listOf(trainRows), imageSent = false, today).verdict)
    }

    @Test fun truncatedScreenLineIsStillTruncation() {
        val cut = "Book train G7541 leaving Boston South at 05:52, reaching New York Penn at 06:51…\nBook train G1321 leaving Boston South at 06:07, reaching New York Penn at 06:56…"
        assertTrue(Grounding.builtOnTruncated(trainAnswer, listOf(cut)))
        assertTrue(Grounding.builtOnTruncated("The title is \"…at New York Penn, same day\"", listOf("…at New York Penn, same day")))
        assertFalse(Grounding.builtOnTruncated("The title is \"…at New York Penn, same day\"", listOf(trainRows)))
    }

    private val doubanRows = listOf("1", "The Shawshank Redemption / Rita Hayworth", "9.7 3353059 ratings", "4", "Forrest Gump / Run Forrest", "9.5 2465343 ratings",
        "5", "Spirited Away / Sen to Chihiro", "9.4 2577773 ratings").joinToString("\n")

    @Test fun answerLinesAreNotJoinedAndBasisProseIsNotAClaim() {
        val a = "The top five are:\n\n1. The Shawshank Redemption - rating 9.7\n4. Forrest Gump - rating 9.5\n5. Spirited Away - rating 9.4\n\n" +
            "Basis: page text \"1 The Shawshank Redemption … 9.7 3353059 ratings\" \"4 Forrest Gump … 9.5 2465343 ratings\" \"5 Spirited Away … 9.4 2577773 ratings\" (movie.example.com/top250, read 2026-10-24)."
        val g = Grounding.check("Titles and ratings of the movie Top250 top five", a, listOf(doubanRows), today)
        assertEquals(g.unmatched.toString(), true, g.found)
        assertFalse(g.claims.toString(), g.claims.any { "Spirited" in it.text && it.kind == Grounding.Kind.Number })
        assertEquals(false, Grounding.check("Movie top five", a.replace("2577773 ratings", "2577999 ratings"), listOf(doubanRows), today).found)
        assertEquals(false, Grounding.check("Movie top five", a.replace("\"5 Spirited Away", "\"5 Castle in the Sky"), listOf(doubanRows), today).found)
    }

    @Test fun unquotedLabelValuesAreNotLiteralClaims() {
        val a = "- Missouri: total length about 5464 km (article text \"total length about 5464 km [51], basin area about 794.7 thousand square km\")\nBasis: Missouri article \"total length about 5464 km [51], basin area about 794.7 thousand square km\""
        assertEquals(true, Grounding.check(riverGoal, a, riverPages).found)
        assertEquals(listOf("5465"), Grounding.check(riverGoal, a.replaceFirst("5464 km", "5465 km"), riverPages).unmatched.map { it.text })
    }

    @Test fun quoteThatNamesTheAnswersOwnWordingIsNotAScreenClaim() {
        val page = listOf("## cloudflare / security-audit-skill", "JavaScript 43,250 2,699 Built by", "2,271 stars today")
        val a = "1. cloudflare / security-audit-skill - 43,250 stars (today +2,271)\nNote: \"today +N\" is the number of stars added that day.\nBasis: \"2,271 stars today\""
        assertEquals(true, Grounding.check("GitHub Trending top three", a, page).found)
        assertEquals(false, Grounding.check("GitHub Trending top three", a.replace("(today +2,271)", ""), page).found)
        assertEquals(false, Grounding.check("GitHub Trending top three", a.replace("\"today +N\"", "\"Top N\""), page).found)
    }

    @Test fun basisQuoteAcrossTwoLinesOfOneEntryLocates() {
        val about = listOf("Current app: com.android.settings\nAndroid version\n15 AQ3A.240829.003")
        val a = "The version is Android 15 (build number AQ3A.240829.003).\nBasis: the About phone page shows \"Android version: 15 AQ3A.240829.003\""
        assertEquals(true, Grounding.check("Android version", a, about).found)
        val split = listOf("Current app: com.android.settings\nAndroid version\n16", "15 AQ3A.240829.003")
        assertEquals(false, Grounding.check("Android version", a, split).found)
    }
}
