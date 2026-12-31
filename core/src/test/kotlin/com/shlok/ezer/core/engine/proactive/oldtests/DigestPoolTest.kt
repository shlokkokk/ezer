package com.shlok.ezer.core.engine.proactive.oldtests

import com.shlok.ezer.core.engine.proactive.*

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DigestPoolTest {
    private val utc = ZoneOffset.UTC
    private val day = LearnTuning.DAY_MS
    private val t0 = 20_000 * day + 9 * 3_600_000L
    private var n = 0
    private fun pool(data: DigestData = DigestData()) = DigestPool(data) { "d${++n}" }
    private fun entry(at: Long, title: String = "Parents group", pkg: String = "com.chat") = NoticeEntry(pkg, at, title, "Ms. Wang", "x", keyId = "k", sig = at.toInt())

    @Test fun notesCarryTheirGroundsNotTheText() {
        val p = pool()
        val entries = listOf(entry(t0), entry(t0 + 60_000), entry(t0 + 120_000, title = "Another group"))
        assertEquals(2, p.add("com.chat", entries, listOf(NoteSignal(listOf(0, 1), "Ms. Wang says there is a meeting tomorrow"), NoteSignal(listOf(1, 2, 9), "Both groups are talking about the spring trip")), utc))
        val (a, b) = p.notes(20_000)
        assertEquals(DigestNote("d1", "com.chat", 20_000, t0, t0 + 60_000, 2, "Parents group", "Ms. Wang says there is a meeting tomorrow"), a)
        assertNull(b.title)
        assertEquals(3 - 1, b.count)
        assertEquals(0, p.add("com.chat", entries, listOf(NoteSignal(listOf(7), "x"), NoteSignal(listOf(0), " ")), utc))
    }

    @Test fun dayAndTitle() {
        val p = pool()
        p.add("com.chat", listOf(entry(t0 + day - 9 * 3_600_000L - 1), entry(t0 + day)), listOf(NoteSignal(listOf(0, 1), "Crossed midnight")), utc)
        assertEquals(20_001L, p.all().single().day)
        p.add("com.sms", listOf(entry(t0, title = "13812345678", pkg = "com.sms")), listOf(NoteSignal(listOf(0), "Someone sent a text")), utc)
        assertEquals("13812345678", p.all().last().title)
    }

    @Test fun purgeExpireAndRoundTrip() {
        val p = pool()
        p.add("com.chat", listOf(entry(t0)), listOf(NoteSignal(listOf(0), "a")), utc)
        p.add("com.mail", listOf(entry(t0 + day, pkg = "com.mail")), listOf(NoteSignal(listOf(0), "b")), utc)
        assertEquals(p.all(), pool(p.data()).all())
        assertFalse(p.expire(20_000 + LearnTuning.NOTES_KEEP_DAYS))
        assertTrue(p.expire(20_001 + LearnTuning.NOTES_KEEP_DAYS))
        assertEquals(listOf("b"), p.all().map { it.text })
        assertTrue(p.removePackages { it != "com.mail" })
        assertTrue(p.all().isEmpty())
        assertFalse(p.clear())
        p.add("com.chat", listOf(entry(t0)), listOf(NoteSignal(listOf(0), "c")), utc)
        assertTrue(p.delete(p.all().single().id))
    }

    private fun seeded(): DigestPool = pool().also { p ->
        p.add("com.chat", listOf(entry(t0)), listOf(NoteSignal(listOf(0), "The chat thing")), utc)
        p.add("com.mail", listOf(entry(t0 + 60_000, pkg = "com.mail")), listOf(NoteSignal(listOf(0), "The email thing")), utc)
        p.add("com.chat", listOf(entry(t0 + day)), listOf(NoteSignal(listOf(0), "The next day's thing")), utc)
    }

    @Test fun dueDayIsTheEarliestSettledPastDayWithoutAFullDigest() {
        val p = seeded()
        assertNull(p.dueDay(20_000) { true })
        assertEquals(20_000L, p.dueDay(20_001) { true })
        assertNull(p.dueDay(20_001) { false })
        assertEquals(20_000L, p.dueDay(20_005) { true })
        p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "x")), t0, partial = true)
        assertEquals(20_000L, p.dueDay(20_005) { true })
        p.setDay(20_000, p.dayInput(20_000), emptyList(), t0, partial = false)
        assertEquals(20_001L, p.dueDay(20_005) { true })
        assertEquals(emptyList<DigestLine>(), p.day(20_000)!!.lines)
        assertNull(p.dueDay(20_005) { it != 20_001L })
    }

    @Test fun dayLinesKeepTheirGrounds() {
        val p = seeded()
        val input = p.dayInput(20_000)
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0, 1), "Two things"), NoteSignal(listOf(7), "No evidence"), NoteSignal(listOf(1), " ")), t0 + 5, partial = false)
        val d = p.day(20_000)!!
        assertEquals(listOf(DigestLine("Two things", input.map { it.id }, listOf("com.chat", "com.mail"))), d.lines)
        assertEquals(2, d.noteCount)
        assertEquals(t0 + 5, d.madeAtMs)
        assertEquals(listOf(20_000L), p.days().map { it.day })
        assertEquals(p.data(), pool(p.data()).data())
    }

    @Test fun purgingAnAppRemovesTheDayLinesThatDrewOnIt() {
        val p = seeded()
        val input = p.dayInput(20_000)
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0, 1), "From both apps"), NoteSignal(listOf(1), "Email only")), t0, partial = false)
        assertTrue(p.removePackages { it != "com.chat" })
        assertEquals(listOf("Email only"), p.day(20_000)!!.lines.map { it.text })
        assertEquals(listOf("The email thing"), p.all().map { it.text })
        assertFalse(p.removePackages { it != "com.chat" })
    }

    @Test fun daysExpireAndCanBeDeleted() {
        val p = seeded()
        p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "x")), t0, partial = false)
        assertTrue(p.expire(20_000 + LearnTuning.NOTES_KEEP_DAYS + 1))
        assertEquals(1, p.days().size)
        assertTrue(p.expire(20_000 + LearnTuning.DAYS_KEEP + 1))
        assertTrue(p.days().isEmpty())
        p.setDay(20_010, emptyList(), emptyList(), t0, partial = false)
        assertTrue(p.deleteDay(20_010))
        assertFalse(p.deleteDay(20_010))
        p.setDay(20_011, emptyList(), emptyList(), t0, partial = false)
        assertTrue(p.clear())
        assertTrue(p.days().isEmpty())
    }

    @Test fun aDayIsRedoneWhenNotesAreWrittenAfterItsDigest() {
        val p = seeded()
        p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "Made in the morning")), 1_000, partial = false)
        assertEquals(20_001L, p.dueDay(20_005) { true })
        p.add("com.chat", listOf(entry(t0 + 3_600_000)), listOf(NoteSignal(listOf(0), "Received late")), utc, nowMs = 2_000)
        assertEquals(20_000L, p.dueDay(20_005) { true })
        p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(2), "Redone")), 3_000, partial = false)
        assertEquals(20_001L, p.dueDay(20_005) { true })
        val busy = pool()
        repeat(LearnTuning.DAY_NOTES_MAX + 5) { i -> busy.add("com.chat", listOf(entry(t0 + i)), listOf(NoteSignal(listOf(0), "n$i")), utc, nowMs = 10) }
        busy.setDay(20_000, busy.dayInput(20_000), emptyList(), 20, partial = false)
        assertNull(busy.dueDay(20_005) { true })
    }

    @Test fun everyLevelIsKeptTheSameWayCountedFromItsLastDay() {
        val today = 20_000L
        fun line() = listOf(DigestLine("x", apps = listOf("com.chat")))
        val week = DigestPool.weekOf(today - 300)
        val month = DigestPool.monthOf(today - 800)
        val monthEnd = java.time.LocalDate.ofEpochDay(month).plusMonths(1).toEpochDay() - 1
        val data = DigestData(
            notes = listOf(DigestNote("n", "com.chat", today, 1L, 1L, 1, text = "x", madeAtMs = 1L)),
            days = listOf(DayDigest(today, 1L, line())),
            weeks = listOf(SpanDigest(week, 1L, line())),
            months = listOf(SpanDigest(month, 1L, line())),
        )
        fun alive(at: Long) = pool(data).also { it.expire(at) }
        assertEquals(1, alive(today + LearnTuning.NOTES_KEEP_DAYS).all().size)
        assertEquals(0, alive(today + LearnTuning.NOTES_KEEP_DAYS + 1).all().size)
        assertEquals(1, alive(today + LearnTuning.DAYS_KEEP).days().size)
        assertEquals(0, alive(today + LearnTuning.DAYS_KEEP + 1).days().size)
        assertEquals(1, alive(week + 6 + LearnTuning.WEEKS_KEEP_DAYS).spans(SpanKind.Week).size)
        assertEquals(0, alive(week + 6 + LearnTuning.WEEKS_KEEP_DAYS + 1).spans(SpanKind.Week).size)
        assertEquals(1, alive(monthEnd + LearnTuning.MONTHS_KEEP_DAYS).spans(SpanKind.Month).size)
        assertEquals(0, alive(monthEnd + LearnTuning.MONTHS_KEEP_DAYS + 1).spans(SpanKind.Month).size)
        assertEquals(1, alive(month + LearnTuning.MONTHS_KEEP_DAYS + 1).spans(SpanKind.Month).size)
    }

    @Test fun aDayWithTooManyNotesKeepsEveryAppAndCountsWhatWasLeftOut() {
        val p = pool()
        val max = LearnTuning.DAY_NOTES_MAX
        p.add("com.mail", listOf(entry(t0, pkg = "com.mail")), listOf(NoteSignal(listOf(0), "Morning email")), utc, nowMs = 10)
        p.add("com.bank", listOf(entry(t0 + 1, pkg = "com.bank")), listOf(NoteSignal(listOf(0), "Morning deposit")), utc, nowMs = 10)
        repeat(max + 10) { i -> p.add("com.chat", listOf(entry(t0 + 100 + i)), listOf(NoteSignal(listOf(0), "Chat $i")), utc, nowMs = 10) }
        val input = p.dayInput(20_000)
        assertEquals(max, input.size)
        assertTrue(input.any { it.text == "Morning email" } && input.any { it.text == "Morning deposit" })
        assertTrue(input.any { it.text == "Chat ${max + 9}" })
        assertFalse(input.any { it.text == "Chat 0" })
        assertEquals(input.sortedBy { it.fromMs }, input)
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0), "This day")), 20, partial = false)
        assertEquals(12, p.day(20_000)!!.leftOut)
        assertEquals(max, p.day(20_000)!!.noteCount)
        assertNull(p.dueDay(20_005) { true })
        val small = seeded()
        small.setDay(20_000, small.dayInput(20_000), emptyList(), 20, partial = false)
        assertEquals(0, small.day(20_000)!!.leftOut)
    }

    @Test fun aSpanRecordsHowManyLowerLinesDidNotFit() {
        val long = "L".repeat(LearnTuning.SPAN_INPUT_CHARS / 2 - 10)
        val week = DigestPool.weekOf(20_000)
        val p = pool(DigestData(days = (0..2).map { d -> DayDigest(week + d, 1L, listOf(DigestLine("$d$long", apps = listOf("com.chat")))) }))
        val input = p.spanInput(SpanKind.Week, week, withPartial = false)
        assertEquals(2, input.size)
        p.setSpan(SpanKind.Week, week, input, listOf(NoteSignal(listOf(0), "This week")), 5, partial = false)
        assertEquals(1, p.spans(SpanKind.Week).single().leftOut)
        val month = DigestPool.monthOfWeek(week)
        val q = pool(DigestData(days = listOf(
            DayDigest(week, 1L, listOf(DigestLine("Monday", apps = listOf("com.chat"))), leftOut = 7),
            DayDigest(week + 1, 1L, listOf(DigestLine("Tuesday", apps = listOf("com.chat")))),
        )))
        q.setSpan(SpanKind.Week, week, q.spanInput(SpanKind.Week, week, withPartial = false), listOf(NoteSignal(listOf(0, 1), "This week")), 5, partial = false)
        assertEquals(7, q.spans(SpanKind.Week).single().leftOut)
        q.setSpan(SpanKind.Month, month, q.spanInput(SpanKind.Month, month, withPartial = false), listOf(NoteSignal(listOf(0), "This month")), 6, partial = false)
        assertEquals(7, q.spans(SpanKind.Month).single().leftOut)
    }

    @Test fun purgingAnAppAlsoDropsWeekAndMonthLinesThatCiteOnlyThem() {
        val p = pool(DigestData(
            weeks = listOf(SpanDigest(19_999, 1L, listOf(DigestLine("The chat week", apps = listOf("com.chat")), DigestLine("The email week", apps = listOf("com.mail"))))),
            months = listOf(SpanDigest(19_980, 1L, listOf(DigestLine("Both merged together", apps = listOf("com.chat", "com.mail"))))),
        ))
        assertTrue(p.removePackages { it != "com.chat" })
        assertEquals(listOf("The email week"), p.spans(SpanKind.Week).single().lines.map { it.text })
        assertTrue(p.spans(SpanKind.Month).single().lines.isEmpty())
        assertFalse(p.removePackages { it != "com.chat" })
    }

    @Test fun aLineThatDrewOnAPurgedNoteIsDroppedWhole() {
        val p = seeded()
        val input = p.dayInput(20_000)
        p.removePackages { it != "com.mail" }
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0, 1), "Chat and email merged together"), NoteSignal(listOf(0), "Chat only")), t0, partial = false)
        assertEquals(listOf("Chat only"), p.day(20_000)!!.lines.map { it.text })
        assertEquals(listOf("com.chat"), p.day(20_000)!!.lines.single().apps)
    }

    @Test fun deletingANoteRemovesTheDayLinesBuiltOnIt() {
        val p = pool()
        p.add("com.chat", listOf(entry(t0), entry(t0 + 1), entry(t0 + 2)),
            listOf(NoteSignal(listOf(0), "Sentence one"), NoteSignal(listOf(1), "Sentence two"), NoteSignal(listOf(2), "Sentence three")), utc, nowMs = t0 + 10)
        val input = p.dayInput(20_000)
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0, 1), "Merged one and two"), NoteSignal(listOf(2), "Only three")), t0 + 20, partial = false)
        assertTrue(p.delete(input[0].id))
        assertEquals(listOf("Only three"), p.day(20_000)!!.lines.map { it.text })
        assertEquals(2, p.notes(20_000).size)
        assertNull(p.dueDay(20_001) { true })
        assertFalse(p.delete("nope"))
    }

    @Test fun theBriefIsStoredWithTheDigestAndSurvivesARoundTrip() {
        val p = seeded()
        val input = p.dayInput(20_000)
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0), "From chat"), NoteSignal(listOf(1), "From email")), t0, partial = false, brief = "One each from chat and email")
        assertEquals("One each from chat and email", p.day(20_000)!!.brief)
        assertEquals("One each from chat and email", pool(p.data()).day(20_000)!!.brief)
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val old = json.decodeFromString(DigestData.serializer(), """{"days":[{"day":20000,"madeAtMs":1,"lines":[{"text":"x"}]}]}""")
        assertEquals("", pool(old).day(20_000)!!.brief)
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0), "From chat")), t0 + 1, partial = false)
        assertEquals("", p.day(20_000)!!.brief)
    }

    @Test fun theBriefIsNotKeptWhenALineWasNotStored() {
        val p = seeded()
        val input = p.dayInput(20_000)
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0), "From chat"), NoteSignal(listOf(7), "No evidence")), t0, partial = false, brief = "Two things")
        assertEquals("", p.day(20_000)!!.brief)
        p.setDay(20_000, input, emptyList(), t0, partial = false, brief = "Nothing much")
        assertEquals("", p.day(20_000)!!.brief)
        p.removePackages { it != "com.mail" }
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0), "From chat"), NoteSignal(listOf(1), "From email")), t0, partial = false, brief = "Chat and email")
        assertEquals(listOf("From chat"), p.day(20_000)!!.lines.map { it.text })
        assertEquals("", p.day(20_000)!!.brief)
    }

    @Test fun removingALineClearsThatDigestsBrief() {
        fun fresh() = seeded().also { p ->
            p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "From chat"), NoteSignal(listOf(1), "From email")), t0, partial = false, brief = "The day before")
            p.setDay(20_001, p.dayInput(20_001), listOf(NoteSignal(listOf(0), "From the second day")), t0 + day, partial = false, brief = "The second day")
        }
        fresh().let { p ->
            assertTrue(p.delete(p.notes(20_000).first().id))
            assertEquals(listOf("From email"), p.day(20_000)!!.lines.map { it.text })
            assertEquals("", p.day(20_000)!!.brief)
            assertEquals("The second day", p.day(20_001)!!.brief)
        }
        fresh().let { p ->
            assertTrue(p.removePackages { it != "com.mail" })
            assertEquals("", p.day(20_000)!!.brief)
            assertEquals("The second day", p.day(20_001)!!.brief)
        }
        seeded().let { p ->
            p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "Only chat was written")), t0, partial = false, brief = "Chat and email")
            val mail = p.notes(20_000).single { it.packageName == "com.mail" }
            assertTrue(p.delete(mail.id))
            assertEquals(listOf("Only chat was written"), p.day(20_000)!!.lines.map { it.text })
            assertEquals("", p.day(20_000)!!.brief)
        }
        seeded().let { p ->
            p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "Only chat was written")), t0, partial = false, brief = "Chat and email")
            assertTrue(p.removePackages { it != "com.mail" })
            assertEquals(1, p.day(20_000)!!.lines.size)
            assertEquals("", p.day(20_000)!!.brief)
        }
        seeded().let { p ->
            val sent = p.dayInput(20_000)
            assertTrue(p.delete(sent.single { it.packageName == "com.mail" }.id))
            val chat = sent.indexOfFirst { it.packageName == "com.chat" }
            p.setDay(20_000, sent, listOf(NoteSignal(listOf(chat), "Only chat was written")), t0, partial = false, brief = "Chat and email")
            assertEquals(listOf("Only chat was written"), p.day(20_000)!!.lines.map { it.text })
            assertEquals("", p.day(20_000)!!.brief)
        }
        seeded().let { p ->
            p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "The first day's thing")), t0, partial = false)
            p.setDay(20_001, p.dayInput(20_001), listOf(NoteSignal(listOf(0), "The next day's thing")), t0 + LearnTuning.DAY_MS, partial = false)
            val week = DigestPool.weekOf(20_000)
            val sent = p.spanInput(SpanKind.Week, week, true)
            assertEquals(2, sent.size)
            assertTrue(p.deleteDay(20_000))
            val kept = sent.indexOfFirst { it.line.text == "The next day's thing" }
            p.setSpan(SpanKind.Week, week, sent, listOf(NoteSignal(listOf(kept), "Only the second day was written")), t0 + 2 * LearnTuning.DAY_MS, partial = true, brief = "Things from two days")
            assertEquals(listOf("Only the second day was written"), p.span(SpanKind.Week, week)!!.lines.map { it.text })
            assertEquals("", p.span(SpanKind.Week, week)!!.brief)
        }
        seeded().let { p ->
            p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "Only chat was written")), t0, partial = false, brief = "Chat and email")
            p.setDay(20_001, p.dayInput(20_001), listOf(NoteSignal(listOf(0), "From the second day")), t0 + day, partial = false, brief = "The second day")
            assertEquals(listOf("com.chat", "com.mail"), p.day(20_000)!!.briefApps)
            assertTrue(p.expire(20_000 + LearnTuning.NOTES_KEEP_DAYS + 2))
            assertTrue(p.all().isEmpty())
            assertFalse("An app unrelated to these: nothing is touched", p.removePackages { it != "com.other" })
            assertTrue(p.removePackages { it != "com.mail" })
            assertEquals(listOf("Only chat was written"), p.day(20_000)!!.lines.map { it.text })
            assertEquals("", p.day(20_000)!!.brief)
            assertEquals("The second day", p.day(20_001)!!.brief)
        }
        seeded().let { p ->
            p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "From chat"), NoteSignal(listOf(1), "From email")), t0, partial = false)
            val week = DigestPool.weekOf(20_000)
            val sent = p.spanInput(SpanKind.Week, week, true)
            val chat = sent.indexOfFirst { it.line.apps == listOf("com.chat") }
            p.setSpan(SpanKind.Week, week, sent, listOf(NoteSignal(listOf(chat), "Only chat was written")), t0 + day, partial = true, brief = "Chat and email")
            assertTrue(p.removePackages { it != "com.mail" })
            assertEquals(listOf("Only chat was written"), p.span(SpanKind.Week, week)!!.lines.map { it.text })
            assertEquals("", p.span(SpanKind.Week, week)!!.brief)
        }
        pool(DigestData(days = listOf(DayDigest(20_000, t0, listOf(DigestLine("From chat", apps = listOf("com.chat"))), brief = "A summary saved earlier")))).let { p ->
            assertTrue(p.removePackages { it != "com.mail" })
            assertEquals("", p.day(20_000)!!.brief)
            assertEquals(1, p.day(20_000)!!.lines.size)
        }
        fresh().let { p ->
            assertTrue(p.expire(20_000 + LearnTuning.NOTES_KEEP_DAYS + 1))
            assertEquals(2, p.day(20_000)!!.lines.size)
            assertEquals("The day before", p.day(20_000)!!.brief)
        }
    }

    
    private fun today(p: DigestPool, n: Int, madeAt: Long) {
        val entries = (0 until n).map { entry(t0 + it) }
        p.add("com.chat", entries, entries.indices.map { NoteSignal(listOf(it), "Sentence ${p.all().size + it + 1}") }, utc, nowMs = madeAt)
    }

    @Test fun todaysDigestIsDueOnceEnoughNotesHaveGatheredOrWaited() {
        val hour = 3_600_000L
        val p = pool()
        assertFalse(p.todayAutoDue(20_000, t0))
        today(p, 1, t0)
        assertFalse("Only one sentence", p.todayAutoDue(20_000, t0 + 10 * hour))
        today(p, 1, t0 + hour)
        assertFalse("Two sentences, the earliest has waited just over an hour", p.todayAutoDue(20_000, t0 + LearnTuning.TODAY_AUTO_WAIT_MS - 1))
        assertTrue("Two sentences, the earliest has waited long enough", p.todayAutoDue(20_000, t0 + LearnTuning.TODAY_AUTO_WAIT_MS))
        today(p, LearnTuning.TODAY_AUTO_READY_NOTES - 2, t0 + hour)
        assertTrue("No need to wait once there are enough", p.todayAutoDue(20_000, t0 + hour))
        assertFalse(p.todayAutoDue(20_001, t0 + 10 * hour))
    }

    @Test fun afterOneDigestTheNextWaitsForNewNotesAndTheInterval() {
        val hour = 3_600_000L
        val p = pool()
        today(p, LearnTuning.TODAY_AUTO_READY_NOTES, t0)
        p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "Up to now")), t0 + hour, partial = true)
        assertFalse("No new sentences", p.todayAutoDue(20_000, t0 + 20 * hour))
        today(p, LearnTuning.TODAY_AUTO_READY_NOTES, t0 + 2 * hour)
        assertFalse("There are new sentences, but it is too soon after the last one", p.todayAutoDue(20_000, t0 + hour + LearnTuning.TODAY_AUTO_INTERVAL_MS - 1))
        assertTrue(p.todayAutoDue(20_000, t0 + hour + LearnTuning.TODAY_AUTO_INTERVAL_MS))
        assertTrue(p.deleteDay(20_000))
        assertFalse(p.todayAutoDue(20_000, t0 + 20 * hour))
    }
}
