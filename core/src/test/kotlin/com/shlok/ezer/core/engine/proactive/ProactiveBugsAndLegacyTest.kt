package com.shlok.ezer.core.engine.proactive

import java.time.ZoneOffset
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveBugsAndLegacyTest {
    @Test
    fun sureBug1NoticeHintsDismissedPreservesAcked() {
        val hints = NoticeHints()
        val rec = NoticeRecord("k1", "com.example.app", 1_000L, "Hello", "World")
        val marks = mapOf("k1" to TriageMark.Done(1_000L, TriageVerdict(TriageDecision.Surface, "important")))

        hints.sync(listOf(rec), marks, triageOn = true)
        assertEquals(1, hints.state.value.list.size)

        // Dismiss WITHOUT removing rec from inbox.
        hints.dismissed("k1")
        assertEquals(0, hints.state.value.list.size)
        assertEquals(1, hints.state.value.dismissedUnseenTotal)

        // Re-sync with exact same record still in inbox: must NOT reappear.
        hints.sync(listOf(rec), marks, triageOn = true)
        assertEquals(0, hints.state.value.list.size)

        // Updated postedAtMs SHOULD appear again.
        val rec2 = rec.copy(postedAtMs = 2_000L)
        val marks2 = mapOf("k1" to TriageMark.Done(2_000L, TriageVerdict(TriageDecision.Surface, "updated")))
        hints.sync(listOf(rec2), marks2, triageOn = true)
        assertEquals(1, hints.state.value.list.size)
    }

    @Test
    fun sureBug4NoticeFilterChecksSenderConvTitleAndInvisible() {
        val wl = setOf("com.example.app")
        val rSender = NoticeRecord("k1", "com.example.app", 1L, "Chat", "hi", sender = "OTP 482910")
        assertEquals(NoticeDecision.AuthenticationSecret, NoticeFilter.decide(rSender, wl, emptySet()))

        val rConv = NoticeRecord("k2", "com.example.app", 1L, "Chat", "hi", conversationTitle = "PIN: 4829")
        assertEquals(NoticeDecision.AuthenticationSecret, NoticeFilter.decide(rConv, wl, emptySet()))

        val rMsgSender = NoticeRecord(
            "k3", "com.example.app", 1L, "Chat", "hi",
            messages = listOf(NoticeMessage("Verification code 112233", "hello", 1L)),
        )
        assertEquals(NoticeDecision.AuthenticationSecret, NoticeFilter.decide(rMsgSender, wl, emptySet()))

        // Without prior sanitize() call:
        val rRaw = NoticeRecord("k4", "com.example.app", 1L, "Alert", "Your O\u200BT\u00ADP is \u202E482910")
        assertEquals(NoticeDecision.AuthenticationSecret, NoticeFilter.decide(rRaw, wl, emptySet()))
    }

    @Test
    fun sureBug6NoticeDedupPersistsSigsAndReadsOldV2Format() {
        val dedup = NoticeDedup()
        val m1 = NoticeMessage("Alex", "first", 1_000L)
        val m2 = NoticeMessage("Alex", "second", 1_000L)
        val r1 = NoticeRecord("chat1", "com.example.chat", 2_000L, "Alex", "", messages = listOf(m1), conversation = true)
        val r2 = NoticeRecord("chat1", "com.example.chat", 2_000L, "Alex", "", messages = listOf(m1, m2), conversation = true)

        assertNotNull(dedup.admit(r1))
        val encoded = dedup.encode()
        val restored = NoticeDedup.decode(encoded)

        // Same message should be deduplicated after restart.
        assertNull(restored.admit(r1))
        // Different message with identical atMs should still be admitted after restart.
        val admitted = restored.admit(r2)
        assertNotNull(admitted)
        assertEquals(listOf(m2), admitted!!.newMessages)

        // Old 3-element v2 format must still load cleanly.
        val legacyJson = """{"v":2,"seen":[["${NoticeDedup.idOf("chat1")}",2000,1000]]}"""
        val legacy = NoticeDedup.decode(legacyJson)
        assertEquals(1, legacy.size())
        assertNull(legacy.admit(r1))

        // Corrupt JSON or wrong version clears map.
        assertEquals(0, NoticeDedup.decode("""{"v":1,"seen":[]}""").size())
        assertEquals(0, NoticeDedup.decode("not json").size())
    }

    @Test
    fun sureBug8LiveUpdatesKeepsOutOfOrderTimestampsSorted() {
        val live = LiveUpdates()
        fun p(at: Long) = NoticeRecord("dl", "com.example.dl", at, "Download", "$at", silent = true)

        assertEquals(LiveUpdates.Verdict.Normal, live.observe(p(100_000L)))
        assertEquals(LiveUpdates.Verdict.Normal, live.observe(p(90_000L)))
        assertEquals(LiveUpdates.Verdict.Normal, live.observe(p(95_000L)))
        // 4th distinct silent post within 60s triggers BecameLive.
        assertEquals(LiveUpdates.Verdict.BecameLive, live.observe(p(92_000L)))
        // Advance far enough so 90k/92k/95k are evicted cleanly.
        assertEquals(LiveUpdates.Verdict.Live, live.observe(p(160_000L)))
        // After quiet window, resets to Normal.
        assertEquals(LiveUpdates.Verdict.Normal, live.observe(p(500_000L)))
    }

    @Test
    fun suspected3NoticeJournalUsesAbsForRepeatWindow() {
        val journal = NoticeJournal(clock = { 100_000L })
        val rLater = NoticeRecord("k1", "com.example.app", 50_000L, "Title", "Same text")
        val rEarlier = NoticeRecord("k1", "com.example.app", 49_000L, "Title", "Same text")
        assertEquals(1, journal.add(rLater))
        assertEquals(0, journal.add(rEarlier))
    }

    @Test
    fun legacyTopicPoolV1AndContactPoolMigrationWork() {
        val v1Json = """{"version":1,"topics":[{"id":"k1234567890ab","kind":"interest","label":"hiking","firstSeenMs":1000,"lastSeenMs":2000,"evidence":{"com.example":[19000]},"opened":1,"dismissed":0,"sensitive":false}],"blocked":[]}"""
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString(TopicPoolData.serializer(), v1Json)
        val pool = TopicPool(decoded)
        assertEquals(1, pool.all().size)
        assertEquals("hiking", pool.get("k1234567890ab")?.label)

        val oldContact = ObservedContact(
            id = "b0123456789abcdef",
            packageName = "com.example.chat",
            name = "Alex",
            firstSeenMs = 1_000L,
            lastSeenMs = 2_000L,
        )
        val cPool = ContactPool(ContactPoolData(contacts = listOf(oldContact)))
        assertTrue(cPool.adoptIdentities(ContactIdStrategy.Title))
        val migrated = cPool.all().single()
        assertTrue(migrated.id.startsWith("t"))
    }

    @Test
    fun replyJsonAndCitedLinesEdgeCases() {
        val fenced = "```JSON\n{\"lines\":[{\"s\":[\"s1\"],\"text\":\"Summary\"}],\"brief\":\"Brief\"}\n```"
        assertTrue(ReplyJson.ending(ReplyJson.normalise(fenced)) is ReplyJson.Ending.Value)
        val trailing = "{\"a\":1} extra prose"
        assertEquals(ReplyJson.Ending.None, ReplyJson.ending(trailing))
        val manyStarts = "{".repeat(ReplyJson.MAX_STARTS + 5) + "}"
        assertEquals(ReplyJson.Ending.GaveUp, ReplyJson.ending(manyStarts))
        val tooLong = "x".repeat(ReplyJson.MAX_CHARS + 1)
        assertEquals(ReplyJson.Ending.None, ReplyJson.ending(tooLong))

        val okWithOverLimit = """{"lines":[{"ids":["s1"],"text":"A"},{"ids":["s1"],"text":"B"}],"brief":"Day brief"}"""
        val p1 = CitedLines.parse(okWithOverLimit, "lines", "s", 1, maxItems = 1, maxLen = 100)
        assertNotNull(p1)
        assertEquals(1, p1!!.dropped[NoteDrop.OverLimit])
        assertEquals("Day brief", p1.brief)

        val withBadLine = """{"lines":[{"ids":["s1"],"text":"A"},{"ids":["s9"],"text":"Bad"}],"brief":"Drop me"}"""
        val p2 = CitedLines.parse(withBadLine, "lines", "s", 1, maxItems = 5, maxLen = 100)
        assertNotNull(p2)
        assertEquals(1, p2!!.dropped[NoteDrop.UnknownId])
        assertNull(p2.brief)
    }

    @Test
    fun triagePlannerSurfaceCapSurvivesClearUntilNextDay() {
        val planner = TriagePlanner(zone = { ZoneOffset.UTC }, windowMs = 0L, batchMax = 1, surfaceCap = 2)
        val day1 = 1_700_000_000_000L
        fun snap(keys: List<String>, at: Long) = NoticeInbox.Snapshot(
            records = keys.map { NoticeRecord(it, "com.example.app", at, "T", "msg $it") },
            day = 19675L,
            received = keys.size,
            kept = keys.size,
            history = emptyMap(),
        )

        planner.sync(snap(listOf("k1"), day1), day1)
        planner.begin("com.example.app")
        planner.finish(mapOf("k1" to TriageVerdict(TriageDecision.Surface, "r1")), day1)
        planner.clear()

        planner.sync(snap(listOf("k2"), day1 + 1000), day1 + 1000)
        planner.begin("com.example.app")
        planner.finish(mapOf("k2" to TriageVerdict(TriageDecision.Surface, "r2")), day1 + 1000)
        planner.clear()

        planner.sync(snap(listOf("k3"), day1 + 2000), day1 + 2000)
        planner.begin("com.example.app")
        planner.finish(mapOf("k3" to TriageVerdict(TriageDecision.Surface, "r3")), day1 + 2000)
        val m3 = planner.marks()["k3"] as TriageMark.Done
        assertEquals(TriageDecision.Ignore, m3.verdict.decision)
        assertEquals(TriageNote.SurfaceCapped, m3.verdict.note)

        // Next day resets cap.
        val day2 = day1 + LearnTuning.DAY_MS
        planner.sync(snap(listOf("k4"), day2), day2)
        planner.begin("com.example.app")
        planner.finish(mapOf("k4" to TriageVerdict(TriageDecision.Surface, "r4")), day2)
        val m4 = planner.marks()["k4"] as TriageMark.Done
        assertEquals(TriageDecision.Surface, m4.verdict.decision)
        assertFalse(m4.verdict.note == TriageNote.SurfaceCapped)
    }

    @Test
    fun checkerBug1DigestPoolRemovePackagesPurgesWeeksMonthsAndDayBriefs() {
        val blockedPkg = "com.blocked.app"
        val keptPkg = "com.kept.app"
        val data = DigestData(
            notes = emptyList(),
            days = listOf(
                DayDigest(
                    day = 19_000L,
                    madeAtMs = 100L,
                    lines = listOf(DigestLine("kept day line", apps = listOf(keptPkg))),
                    brief = "day brief mentioning blocked",
                    briefApps = listOf(blockedPkg),
                ),
            ),
            weeks = listOf(
                SpanDigest(
                    start = DigestPool.weekOf(19_000L),
                    madeAtMs = 200L,
                    lines = listOf(
                        DigestLine("blocked week line", apps = listOf(blockedPkg)),
                        DigestLine("kept week line", apps = listOf(keptPkg)),
                    ),
                    brief = "week brief",
                    briefApps = listOf(blockedPkg, keptPkg),
                ),
            ),
            months = listOf(
                SpanDigest(
                    start = DigestPool.monthOfWeek(DigestPool.weekOf(19_000L)),
                    madeAtMs = 300L,
                    lines = listOf(DigestLine("blocked month line", apps = listOf(blockedPkg))),
                    brief = "month brief",
                    briefApps = listOf(blockedPkg),
                ),
            ),
        )
        val pool = DigestPool(data)
        assertTrue(pool.removePackages { it != blockedPkg })

        val day = pool.day(19_000L)!!
        assertEquals("", day.brief)
        assertEquals(listOf("kept day line"), day.lines.map { it.text })

        val week = pool.span(SpanKind.Week, DigestPool.weekOf(19_000L))!!
        assertEquals("", week.brief)
        assertEquals(listOf("kept week line"), week.lines.map { it.text })

        val month = pool.span(SpanKind.Month, DigestPool.monthOfWeek(DigestPool.weekOf(19_000L)))!!
        assertEquals("", month.brief)
        assertTrue(month.lines.isEmpty())
    }

    @Test
    fun checkerBug2DigestPoolDueMonthRespectsWeekReadyGate() {
        val month = DigestPool.monthOf(19_000L)
        val week = DigestPool.weekOf(month + 3L)
        val today = month + 40L
        val pool = DigestPool(
            DigestData(
                weeks = listOf(
                    SpanDigest(
                        start = week,
                        madeAtMs = 100L,
                        lines = listOf(DigestLine("w", apps = listOf("com.example.app"))),
                        partial = false,
                    ),
                ),
            ),
        )
        assertNull(pool.dueMonth(today, waitForWeek = { _, _ -> true }, skip = { false }))
        assertEquals(DigestPool.monthOfWeek(week), pool.dueMonth(today, waitForWeek = { _, _ -> false }, skip = { false }))
    }

    @Test
    fun checkerBug3TriagePlannerReturnsNothingWhenAllItemsDone() {
        val planner = TriagePlanner(zone = { ZoneOffset.UTC }, windowMs = 0L, batchMax = 1)
        val now = 1_700_000_000_000L
        val snap = NoticeInbox.Snapshot(
            records = listOf(NoticeRecord("k1", "com.example.app", now, "Hi", "There")),
            day = 19675L,
            received = 1,
            kept = 1,
            history = emptyMap(),
        )
        planner.sync(snap, now)
        planner.begin("com.example.app")
        planner.finish(mapOf("k1" to TriageVerdict(TriageDecision.Ignore, "noise")), now)

        val plan = planner.plan(unlocked = true, busy = false, budgetLeft = true, nowMs = now + 1_000L)
        assertEquals(TriagePlan.Idle(TriagePlan.Why.Nothing), plan)
    }

    @Test
    fun checkerBug4ObservedContextShareZeroOnlyFillsLeftover() {
        // One line of each is close to the longest a line can be, so that today and yesterday use up the room.
        val big = "word ".repeat(40)
        val rendered = ObservedContext.render(
            today = List(6) { "today-$it-$big" },
            yesterday = List(6) { "yest-$it-$big" },
            topics = emptyList(),
            people = emptyList(),
            lastWeek = ObservedContext.Earlier(1L, 7L, List(6) { "week-$it-$big" }),
            lastMonth = ObservedContext.Earlier(1L, 30L, List(6) { "month-$it-$big" }),
        )
        assertNotNull(rendered)
        fun lines(of: String) = Regex("- $of-[0-9]").findAll(rendered!!).count()
        assertTrue(rendered, lines("today") >= lines("yest") && lines("yest") >= 1)
        assertTrue(rendered, lines("week") <= 1 && lines("month") <= 1)
    }

    @Test
    fun cleanupDigestPoolSetSpanComputesRealLeftOut() {
        val week = DigestPool.weekOf(19_000L)
        val d1 = DayDigest(
            day = week,
            madeAtMs = 1L,
            lines = listOf(
                DigestLine("line1", apps = listOf("a")),
                DigestLine("line2", apps = listOf("a")),
                DigestLine("line3", apps = listOf("a")),
            ),
            partial = false,
        )
        val pool = DigestPool(DigestData(days = listOf(d1)))
        val given = listOf(SpanInput(week, d1.lines[0]))
        pool.setSpan(SpanKind.Week, week, given, listOf(NoteSignal(listOf(0), "summary")), nowMs = 2L, partial = false)
        assertEquals(2, pool.span(SpanKind.Week, week)!!.leftOut)
    }
}
