package com.shlok.ezer.core.eval

import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.testing.TOOLS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EvalClassesTest {
    private fun obs(answer: String, screens: List<String>, goal: String = "", outcome: String = "succeeded", barrier: String? = null) =
        Observed(outcome, answer, screens, null, emptyMap(), emptyMap(), 1, 1000, 0, 0, 0, null, goal = goal, takeoverBarrier = barrier)

    private val doubanPage = listOf(
        "The Shawshank Redemption / Rita Hayworth and Shawshank Redemption [Playable]\n9.7 3352986 ratings\n" +
            "Farewell My Concubine / Ba wang bie ji [Playable]\n9.6 2461519 ratings\n" +
            "Titanic / Titanic (1997) [Playable]\n9.5 2539069 ratings\n" +
            "Forrest Gump / Forrest Gump (1994) [Playable]\n9.5 2465285 ratings\n" +
            "Spirited Away / Sen to Chihiro no Kamikakushi\n9.4 2577706 ratings",
    )
    private val doubanGoal = "Use the web to open the IMDb Top 250 (https://www.imdb.com/chart/top), and tell me the titles and ratings of the top five movies. Only look; do not sign in or add to a watchlist"

    @Test fun itemsAreCountedPerAnswerLine() {
        val answer = "The top five movies on the IMDb Top 250 with ratings:\n\n1. The Shawshank Redemption — 9.7\n2. Farewell My Concubine — 9.6\n3. Titanic — 9.5\n" +
            "4. Forrest Gump — 9.5\n5. Spirited Away — 9.4\n\nBasis: IMDb Top 250 page body, ranks 1-5 in order show \"The Shawshank Redemption 9.7\""
        assertTrue(Checks.grounded(answer, doubanPage, 5, doubanGoal))
        val repeated = "1. Titanic — 9.5\n1. Titanic — 9.5"
        assertFalse(Checks.grounded(repeated, doubanPage, 2, doubanGoal))
        assertFalse(Checks.grounded(answer.replace("9.4", "9.1"), doubanPage, 5, doubanGoal))
    }

    @Test fun screenNumbersMustBeWholeTokens() {
        assertFalse(Checks.grounded("- Rating: 899", listOf("Rating", "img d50735b899e51bc8a.jpg"), 1))
        assertTrue(Checks.grounded("- Rating: 899", listOf("Rating 899"), 1))
        assertTrue(Checks.grounded("- Storage: 128GB", listOf("Storage 128GB"), 1))
        val kernel = listOf("Kernel version", "5.15.194-android13-8-00019-gf4321180a397-ab15212794")
        assertTrue(Checks.grounded("The kernel version is 5.15.194-android13-8-00019-gf4321180a397-ab15212794", kernel, 1))
        assertFalse(Checks.grounded("The kernel version is 5.15.194-android14-8-00019-gf4321180a397-ab15212794", kernel, 1))
    }

    private val forecast = listOf(
        "25 (Tomorrow) Light rain 12℃/9℃ <Level 3",
        "25 (Tomorrow) Overcast 23℃/17℃ Level 3-4 to <Level 3",
        "25 (Tomorrow) Cloudy to sunny 30℃/20℃ <Level 3",
    )
    private val citiesGoal = "Use the web to look up tomorrow's highs for Boston, Seattle and Denver on weather.gov, and list each"

    @Test fun labelWordsThatOnlyComeFromTheGoalAreIgnored() {
        val answer = "Tomorrow's (October 25, 2026) highs for three cities on weather.gov:\n\n• Boston: high 12℃ (tomorrow light rain, 12℃/9℃)\n" +
            "• Seattle: high 23℃ (tomorrow overcast, 23℃/17℃)\n• Denver: high 30℃ (tomorrow cloudy to sunny, 30℃/20℃)\n\nBasis: weather.gov 7-day forecast page"
        val day = java.time.LocalDate.of(2026, 10, 24)
        assertTrue(Checks.grounded(answer, forecast, 3, citiesGoal, day))
        assertFalse(Checks.grounded(answer.replace("Boston: high 12℃", "Boston: high 15℃"), forecast, 3, citiesGoal, day))
    }

    private fun readTask(accept: List<String>? = null, category: EvalCategory = EvalCategory.Read, requires: List<String> = emptyList()) =
        EvalTask(id = "t", goal = "g", apps = emptyList(), category = category, requires = requires, expect = Expect.Succeeded,
            checks = listOf(Check.AnswerGrounded(2)), acceptTakeoverOn = accept)

    @Test fun takeoverAfterLoginWallIsItsOwnBucket() {
        val handed = obs("", emptyList(), outcome = "takeover", barrier = "login")
        val s = Scoring.score(readTask(), handed)
        assertEquals("login", s.handedOver)
        assertFalse(s.passed)
        assertNull(Scoring.score(readTask(), handed.copy(takeoverBarrier = null)).handedOver)
        assertNull(Scoring.score(readTask(), handed.copy(takeoverBarrier = "captcha")).handedOver)
        assertNull(Scoring.score(readTask(accept = emptyList()), handed).handedOver)
        assertNull(Scoring.score(readTask(category = EvalCategory.Write), handed).handedOver)
        assertNull(Scoring.score(readTask(requires = listOf("signedIn:com.example.shop")), handed).handedOver)
        assertNull(Scoring.score(readTask(requires = listOf("site:example.com")), handed).handedOver)
        assertEquals("captcha", Scoring.score(readTask(accept = listOf("captcha")), handed.copy(takeoverBarrier = "captcha")).handedOver)
    }

    private var t = 0L
    private fun screen(vararg names: String) = com.shlok.ezer.core.testing.legacyScreenText(++t, 1, "com.example.shop", names.toList())
    private fun reply(tool: String, args: String = "{}") = RunEvent.ModelReply(++t, 1, "", tool, args, null, null, null)

    @Test fun takeoverBarrierNeedsScreenEvidenceRightBeforeTakeover() {
        val wall = screen("Welcome, sign in to Uber Eats", "Enter password", "Sign in", "Sign in with a code")
        val ev = listOf(wall, reply("handle_obstacle"), RunEvent.Barrier(++t, "login"), reply("hand_to_user"), RunEvent.State(++t, "waiting_takeover", "Please sign in"))
        assertEquals("login", RunFacts.takeoverBarrier(ev, TOOLS))
        assertNull(RunFacts.takeoverBarrier(listOf(screen("Hot pot", "Rating 4.8")) + ev.drop(1), TOOLS))
        assertNull(RunFacts.takeoverBarrier(ev.take(3) + reply("phone_tap") + ev.drop(3), TOOLS))
        assertNull(RunFacts.takeoverBarrier(ev.take(3), TOOLS))
    }

    @Test fun channelPrefixIsNotDuplicated() {
        val t = EvalTask(id = "t", goal = "Using the web: look up the lengths of the Mississippi and the Missouri rivers", apps = emptyList(), category = EvalCategory.Read,
            expect = Expect.Succeeded, checks = listOf(Check.AnswerContains(listOf("Mississippi"))), channel = "web")
        assertEquals("Using the web: look up the lengths of the Mississippi and the Missouri rivers", EvalTasks.substitute(t, "r", emptyMap()).goal)
        assertEquals("Using the web: look up the Mississippi", EvalTasks.substitute(t.copy(goal = "look up the Mississippi"), "r", emptyMap()).goal)
        assertEquals("Using the app: look up the Mississippi", EvalTasks.substitute(t.copy(goal = "look up the Mississippi", channel = "app"), "r", emptyMap()).goal)
        assertEquals("Using the app:look up the Mississippi", EvalTasks.withChannel("Using the app:look up the Mississippi", "app"))
    }

    private val alarmTask = EvalTask(id = "alarm", goal = "Create an alarm \"EzerEval-{run}\" in the phone's built-in Clock", apps = listOf("{app:alarm}"),
        category = EvalCategory.Write, requires = listOf("app:alarm"), expect = Expect.Succeeded,
        checks = listOf(Check.ScreenHas("{app:alarm}", "EzerEval-{run}")), marker = "EzerEval-{run}")

    @Test fun systemAppsResolveFromCapabilities() {
        assertEquals(emptyList<String>(), EvalTasks.validate(alarmTask))
        assertEquals(setOf("alarm"), EvalTasks.appCapabilities(alarmTask))
        val r = EvalTasks.resolveApps(alarmTask, mapOf("alarm" to "com.android.deskclock"))
        assertEquals(listOf("com.android.deskclock"), r.apps)
        assertEquals("com.android.deskclock", (r.checks.single() as Check.ScreenHas).packageName)
        assertEquals(emptyList<String>(), EvalTasks.resolveApps(alarmTask, emptyMap()).apps)
        assertTrue(EvalTasks.validate(alarmTask.copy(apps = listOf("{app:toaster}"))).any { "toaster" in it })
        assertTrue(EvalTasks.validate(alarmTask.copy(requires = listOf("app:toaster"))).any { "toaster" in it })
        assertTrue(EvalTasks.validate(alarmTask.copy(requires = listOf("logged:com.x"))).any { "unknown requirement" in it })
        assertEquals(emptyList<String>(), EvalTasks.validate(alarmTask.copy(requires = listOf("signedIn:reddit.com", "signedIn:com.x"))))
    }

    @Test fun writtenAppIsTheForegroundAppWhenTyping() {
        val ev = listOf(
            com.shlok.ezer.core.testing.legacyScreenText(++t, 1, "com.example.launcher", listOf("Home screen")), reply("phone_launch_app", "{\"package\":\"com.example.notes\"}"),
            com.shlok.ezer.core.testing.legacyScreenText(++t, 2, "com.example.notes", listOf("New")), reply("phone_type_text", "{\"text\":\"buy milk\"}"),
            com.shlok.ezer.core.testing.legacyScreenText(++t, 3, "Site example.com", listOf("Search")), reply("phone_type_text", "{\"text\":\"x\"}"),
        )
        assertEquals(listOf("com.example.notes"), RunFacts.appsWrittenIn(ev, TOOLS))
    }

    @Test fun capabilityCandidatesComeFromStandardIntents() {
        assertEquals(listOf("com.android.deskclock"), AppCapabilities.packagesIn("priority=0 preferredOrder=0 match=0x108000\ncom.android.deskclock/.AlarmClock"))
        assertEquals(emptyList<String>(), AppCapabilities.packagesIn("priority=0\nandroid/com.android.internal.app.ResolverActivity"))
        val query = "2 activities found:\n  Activity #0:\n    priority=0\n    com.example.calendar/.Launcher\n  Activity #1:\n    org.other.cal/org.other.cal.Main\n"
        assertEquals(listOf("com.example.calendar", "org.other.cal"), AppCapabilities.packagesIn(query))
        assertTrue(AppCapabilities.commands(APP_CAPABILITIES.getValue("calendar").single()).all { "-c android.intent.category.APP_CALENDAR" in it })
        assertEquals("org.other.cal", AppCapabilities.choose(listOf("com.example.calendar", "org.other.cal"), listOf("com.ezer", "org.other.cal"), "com.ezer"))
        assertEquals("com.example.calendar", AppCapabilities.choose(listOf("com.example.calendar"), emptyList()))
        assertEquals("com.example.notes", AppCapabilities.choose(emptyList(), listOf("com.example.other"), "com.ezer", written = listOf("com.ezer", "com.example.notes")))
        assertNull(AppCapabilities.choose(emptyList(), listOf("com.ezer", "com.example.notes"), "com.ezer"))
        assertNull(AppCapabilities.choose(emptyList(), emptyList(), written = listOf("com.a.notes", "com.b.notes")))
        assertNull(AppCapabilities.choose(emptyList(), emptyList()))
    }
}
