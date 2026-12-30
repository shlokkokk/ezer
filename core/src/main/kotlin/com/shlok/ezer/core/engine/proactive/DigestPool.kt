package com.shlok.ezer.core.engine.proactive

import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.Serializable

/** One sentence the model wrote about a few notifications of one app. [day] is the day of the newest of them. */
@Serializable
data class DigestNote(
    val id: String,
    val packageName: String,
    val day: Long,
    val fromMs: Long,
    val toMs: Long,
    val count: Int,
    val title: String? = null,
    val text: String,
    val madeAtMs: Long = 0L,
)

/** One line of a day, week or month, with everything it was made from, so that it goes away together with its sources. */
@Serializable
data class DigestLine(
    val text: String,
    val notes: List<String> = emptyList(),
    val apps: List<String> = emptyList(),
    val days: List<Long> = emptyList(),
    val weeks: List<Long> = emptyList(),
)

enum class SpanKind { Week, Month }

/** A week or a month. [removed] stays behind after the user deleted it, so that it is not made again. */
@Serializable
data class SpanDigest(
    val start: Long,
    val madeAtMs: Long,
    val lines: List<DigestLine>,
    val partial: Boolean = false,
    val inputCount: Int = 0,
    val leftOut: Int = 0,
    val brief: String = "",
    val briefApps: List<String> = emptyList(),
    val removed: Boolean = false,
)

/** A line handed to the model for a week or month. [from] is the day (or week) it comes from. */
class SpanInput(val from: Long, val line: DigestLine)

/** One day. [removed] stays behind after the user deleted it, so that it is not made again. */
@Serializable
data class DayDigest(
    val day: Long,
    val madeAtMs: Long,
    val lines: List<DigestLine>,
    val partial: Boolean = false,
    val noteCount: Int = 0,
    val leftOut: Int = 0,
    val brief: String = "",
    val briefApps: List<String> = emptyList(),
    val removed: Boolean = false,
)

@Serializable
data class DigestData(
    val version: Int = 1,
    val notes: List<DigestNote> = emptyList(),
    val days: List<DayDigest> = emptyList(),
    val weeks: List<SpanDigest> = emptyList(),
    val months: List<SpanDigest> = emptyList(),
)

/**
 * Notes become days, days become weeks, weeks become months. Every level remembers what it was made from: when the user deletes something,
 * or takes an app out, all that was built on it goes too, on every level. Not safe for several threads; the caller keeps it on one.
 */
class DigestPool(
    data: DigestData = DigestData(),
    private val newId: () -> String = { "d" + UUID.randomUUID().toString().filter { it != '-' }.substring(0, 12) },
) {
    private val notes = data.notes.toMutableList()
    private val days = data.days.associateByTo(LinkedHashMap()) { it.day }
    private val weeks = data.weeks.associateByTo(LinkedHashMap()) { it.start }
    private val months = data.months.associateByTo(LinkedHashMap()) { it.start }

    private fun spansOf(kind: SpanKind): MutableMap<Long, SpanDigest> = when (kind) {
        SpanKind.Week -> weeks
        SpanKind.Month -> months
    }

    private fun noteIds(): Set<String> = notes.mapTo(HashSet()) { it.id }

    fun data(): DigestData = DigestData(
        notes = notes.toList(),
        days = days.values.sortedBy(DayDigest::day),
        weeks = weeks.values.sortedBy(SpanDigest::start),
        months = months.values.sortedBy(SpanDigest::start),
    )

    // Notes

    fun all(): List<DigestNote> = notes.toList()

    fun notes(day: Long): List<DigestNote> = notes.filter { it.day == day }.sortedBy(DigestNote::fromMs)

    /** Stores what the model wrote about [entries]. A signal that names no entry, or says nothing, is not kept. */
    fun add(packageName: String, entries: List<NoticeEntry>, signals: List<NoteSignal>, zone: ZoneId, nowMs: Long = 0L): Int {
        val before = notes.size
        for (signal in signals) {
            if (signal.text.isBlank()) continue
            val about = signal.entries.distinct().mapNotNull(entries::getOrNull)
            if (about.isEmpty()) continue
            val to = about.maxOf(NoticeEntry::atMs)
            notes += DigestNote(
                id = freeId(),
                packageName = packageName,
                day = TopicPool.dayOf(to, zone),
                fromMs = about.minOf(NoticeEntry::atMs),
                toMs = to,
                count = about.size,
                title = sharedTitle(about),
                text = signal.text,
                madeAtMs = nowMs,
            )
        }
        return notes.size - before
    }

    private fun freeId(): String {
        val taken = noteIds()
        return generateSequence(newId).first { it !in taken }
    }

    private fun sharedTitle(about: List<NoticeEntry>): String? {
        val title = about.first().title
        return if (title.isBlank() || about.any { it.title != title }) null else ContactIdentity.displayName(title)
    }

    // Days

    fun days(): List<DayDigest> = days.values.filterNot(DayDigest::removed).sortedByDescending(DayDigest::day)

    fun day(day: Long): DayDigest? = days[day]?.takeUnless(DayDigest::removed)

    fun removedDays(): Set<Long> = days.values.filter(DayDigest::removed).mapTo(HashSet(), DayDigest::day)

    fun dayRemoved(day: Long): Boolean = days[day]?.removed ?: false

    /** The oldest day before [today] that still has to be written, or written again because newer notes came in. */
    fun dueDay(today: Long, settled: (Long) -> Boolean): Long? =
        notes.mapTo(sortedSetOf(), DigestNote::day).firstOrNull { it < today && dayOpen(it) && settled(it) }

    private fun dayOpen(day: Long): Boolean {
        val made = days[day] ?: return true
        return !made.removed && (made.partial || newerNotes(day, made.madeAtMs))
    }

    private fun newerNotes(day: Long, thanMs: Long): Boolean = notes.any { it.day == day && it.madeAtMs > thanMs }

    /**
     * The notes of a day for the model. When there are too many, the apps take turns, each with its newest note first, so that one noisy app
     * cannot push the others out.
     */
    fun dayInput(day: Long): List<DigestNote> {
        val ofDay = notes(day)
        if (ofDay.size <= LearnTuning.DAY_NOTES_MAX) return ofDay
        val turns = ofDay.groupBy(DigestNote::packageName).values
            .flatMapIndexed { app, list -> list.asReversed().mapIndexed { turn, note -> Turn(turn, app, note.id) } }
            .sortedWith(compareBy(Turn::turn, Turn::app))
        val chosen = turns.take(LearnTuning.DAY_NOTES_MAX).mapTo(HashSet(), Turn::id)
        return ofDay.filter { it.id in chosen }
    }

    private class Turn(val turn: Int, val app: Int, val id: String)

    /**
     * Stores the day the model wrote from [input]. Notes deleted while the model was writing take their lines with them, and the overview
     * goes as soon as one line or one note is missing, because it may talk about it.
     */
    fun setDay(day: Long, input: List<DigestNote>, lines: List<NoteSignal>, nowMs: Long, partial: Boolean = false, brief: String? = null) {
        val here = noteIds()
        val kept = lines.mapNotNull { line ->
            val from = line.entries.distinct().mapNotNull(input::getOrNull)
            if (line.text.isBlank() || from.isEmpty() || from.any { it.id !in here }) return@mapNotNull null
            DigestLine(line.text, notes = from.map(DigestNote::id), apps = from.map(DigestNote::packageName).distinct())
        }
        val overview = brief.orEmpty().takeIf { kept.isNotEmpty() && kept.size == lines.size && input.all { it.id in here } }.orEmpty()
        days[day] = DayDigest(
            day = day,
            madeAtMs = input.fold(nowMs) { latest, note -> maxOf(latest, note.madeAtMs) },
            lines = kept,
            partial = partial,
            noteCount = input.size,
            leftOut = maxOf(0, notes.count { it.day == day } - input.size),
            brief = overview,
            briefApps = if (overview.isEmpty()) emptyList() else input.map(DigestNote::packageName).distinct(),
        )
    }

    /** Whether today is worth writing by itself: enough news since the last time, and the news has had time to gather. */
    fun todayAutoDue(today: Long, nowMs: Long): Boolean {
        val made = days[today]
        if (made != null && (made.removed || nowMs - made.madeAtMs < LearnTuning.TODAY_AUTO_INTERVAL_MS)) return false
        val news = notes.filter { it.day == today && (made == null || it.madeAtMs > made.madeAtMs) }
        return when {
            news.size < LearnTuning.TODAY_AUTO_MIN_NOTES -> false
            news.size >= LearnTuning.TODAY_AUTO_READY_NOTES -> true
            else -> nowMs - news.minOf(DigestNote::madeAtMs) >= LearnTuning.TODAY_AUTO_WAIT_MS
        }
    }

    fun todayStale(today: Long): Boolean {
        val made = days[today] ?: return notes.any { it.day == today }
        return !made.removed && newerNotes(today, made.madeAtMs)
    }

    // Weeks and months

    fun spans(kind: SpanKind): List<SpanDigest> = spansOf(kind).values.filterNot(SpanDigest::removed).sortedByDescending(SpanDigest::start)

    fun span(kind: SpanKind, start: Long): SpanDigest? = spansOf(kind)[start]?.takeUnless(SpanDigest::removed)

    fun removedSpans(kind: SpanKind): Set<Long> = spansOf(kind).values.filter(SpanDigest::removed).mapTo(HashSet(), SpanDigest::start)

    /** A day of a week, or a week of a month: what the next level up is made from. */
    private class Part(val key: Long, val madeAtMs: Long, val partial: Boolean, val lines: List<DigestLine>, val leftOut: Int) {
        val written: List<DigestLine> get() = lines.filter { it.text.isNotBlank() }
    }

    private fun parts(kind: SpanKind, start: Long): List<Part> = when (kind) {
        SpanKind.Week -> days.values.filter { !it.removed && weekOf(it.day) == start }
            .map { Part(it.day, it.madeAtMs, it.partial, it.lines, it.leftOut) }
        SpanKind.Month -> weeks.values.filter { !it.removed && monthOfWeek(it.start) == start }
            .map { Part(it.start, it.madeAtMs, it.partial, it.lines, it.leftOut) }
    }.sortedBy(Part::key)

    private fun spanOpen(kind: SpanKind, start: Long): Boolean {
        val finished = parts(kind, start).filterNot(Part::partial)
        if (finished.isEmpty()) return false
        val made = spansOf(kind)[start] ?: return true
        return !made.removed && (made.partial || finished.any { it.madeAtMs > made.madeAtMs })
    }

    private fun dayOwed(day: Long): Boolean = dayOpen(day) && notes.any { it.day == day }

    private fun weekOwed(week: Long): Boolean = spanOpen(SpanKind.Week, week) || daysOf(week).any(::dayOwed)

    /** The oldest finished week to write. It waits while [waitForDay] says a day of it is still to come; [skip] leaves a week out. */
    fun dueWeek(today: Long, waitForDay: (day: Long, owed: Boolean) -> Boolean, skip: (Long) -> Boolean): Long? {
        val current = weekOf(today)
        return days.keys.mapTo(sortedSetOf(), ::weekOf).firstOrNull { week ->
            week < current && spanOpen(SpanKind.Week, week) && !skip(week) && daysOf(week).none { waitForDay(it, dayOwed(it)) }
        }
    }

    /** The oldest finished month to write. Weeks that have notes or days but no text yet are waited for as well. */
    fun dueMonth(today: Long, waitForWeek: (week: Long, owed: Boolean) -> Boolean, skip: (Long) -> Boolean): Long? {
        val current = monthOf(today)
        val weeksWithNews = LinkedHashSet(weeks.keys)
        days.keys.mapTo(weeksWithNews, ::weekOf)
        notes.mapTo(weeksWithNews) { weekOf(it.day) }
        return weeks.keys.mapTo(sortedSetOf(), ::monthOfWeek).firstOrNull { month ->
            month < current && spanOpen(SpanKind.Month, month) && !skip(month) &&
                weeksWithNews.none { monthOfWeek(it) == month && waitForWeek(it, weekOwed(it)) }
        }
    }

    /** Lines for the model, one from each day (or week) in turn until the room is used up, then back in the order of time. */
    fun spanInput(kind: SpanKind, start: Long, withPartial: Boolean): List<SpanInput> {
        val sources = parts(kind, start).filter { withPartial || !it.partial }.map { it.key to it.written }
        val taken = IntArray(sources.size)
        var room = LearnTuning.SPAN_INPUT_CHARS
        val turns = sources.maxOfOrNull { it.second.size } ?: 0
        gather@ for (turn in 0 until turns) for ((i, source) in sources.withIndex()) {
            val line = source.second.getOrNull(turn) ?: continue
            val first = taken.all { it == 0 }
            if (!first && line.text.length > room) break@gather
            room -= line.text.length
            taken[i]++
        }
        return sources.flatMapIndexed { i, (key, lines) -> lines.take(taken[i]).map { SpanInput(key, it) } }
    }

    /** The same rules as [setDay], one level up. */
    fun setSpan(
        kind: SpanKind, start: Long, input: List<SpanInput>, lines: List<NoteSignal>, nowMs: Long, partial: Boolean = false, brief: String? = null,
    ) {
        val here = noteIds()
        val parts = parts(kind, start)
        val lineOf = spanLines(kind)
        fun stands(i: SpanInput): Boolean = lineOf(i.from).any { it.text == i.line.text && it.apps == i.line.apps }
        val kept = lines.mapNotNull { line ->
            val from = line.entries.distinct().mapNotNull(input::getOrNull)
            if (line.text.isBlank() || from.isEmpty() || !from.all(::stands)) return@mapNotNull null
            val keys = from.map(SpanInput::from).distinct()
            DigestLine(
                text = line.text,
                notes = from.flatMap { it.line.notes }.distinct().filter(here::contains),
                apps = from.flatMap { it.line.apps }.distinct(),
                days = if (kind == SpanKind.Week) keys else from.flatMap { it.line.days }.distinct(),
                weeks = if (kind == SpanKind.Month) keys else emptyList(),
            )
        }
        val overview = brief.orEmpty().takeIf { kept.isNotEmpty() && kept.size == lines.size && input.all(::stands) }.orEmpty()
        val used = parts.filter { partial || !it.partial }
        spansOf(kind)[start] = SpanDigest(
            start = start,
            madeAtMs = parts.fold(nowMs) { latest, part -> maxOf(latest, part.madeAtMs) },
            lines = kept,
            partial = partial,
            inputCount = input.size,
            leftOut = maxOf(0, used.sumOf { it.written.size } - input.size) + used.sumOf(Part::leftOut),
            brief = overview,
            briefApps = if (overview.isEmpty()) emptyList() else input.flatMap { it.line.apps }.distinct(),
        )
    }

    private fun spanLines(kind: SpanKind): (Long) -> List<DigestLine> = when (kind) {
        SpanKind.Week -> { key -> days[key]?.lines.orEmpty() }
        SpanKind.Month -> { key -> weeks[key]?.lines.orEmpty() }
    }

    // Taking things out

    /** Deletes a note and every line on every level that used it. */
    fun delete(id: String): Boolean {
        val day = notes.find { it.id == id }?.day ?: return false
        notes.removeAll { it.id == id }
        dropDayLines { id in it.notes }
        dropSpanLines { id in it.notes }
        dropOverviews(day, ofDay = true)
        return true
    }

    fun deleteDay(day: Long): Boolean {
        val made = day(day) ?: return false
        days[day] = DayDigest(day, made.madeAtMs, lines = emptyList(), removed = true)
        dropSpanLines { day in it.days }
        dropOverviews(day, ofDay = false)
        return true
    }

    fun deleteSpan(kind: SpanKind, start: Long): Boolean {
        val made = span(kind, start) ?: return false
        spansOf(kind)[start] = SpanDigest(start, made.madeAtMs, lines = emptyList(), removed = true)
        if (kind == SpanKind.Week) {
            dropSpanLines { start in it.weeks }
            dropOverviews(start, ofDay = false)
        }
        return true
    }

    /** Takes out all apps [keep] refuses. An overview written with one of them goes too, and one whose apps are not known. */
    fun removePackages(keep: (String) -> Boolean): Boolean {
        val gone = notes.filterNot { keep(it.packageName) }
        var changed = notes.removeAll(gone)
        fun named(line: DigestLine) = !line.apps.all(keep)
        changed = dropDayLines(::named) or changed
        changed = dropSpanLines(::named) or changed
        for (day in gone.mapTo(HashSet(), DigestNote::day)) changed = dropOverviews(day, ofDay = true) or changed
        fun told(brief: String, apps: List<String>) = brief.isNotEmpty() && (apps.isEmpty() || !apps.all(keep))
        changed = days.edit { it.takeIf { told(it.brief, it.briefApps) }?.copy(brief = "", briefApps = emptyList()) } or changed
        for (spans in listOf(weeks, months)) {
            changed = spans.edit { it.takeIf { told(it.brief, it.briefApps) }?.copy(brief = "", briefApps = emptyList()) } or changed
        }
        return changed
    }

    /** Lets go of what is too old on each level. Lines stay when only their notes were let go. */
    fun expire(today: Long): Boolean {
        val oldNotes = notes.removeAll { it.day < today - LearnTuning.NOTES_KEEP_DAYS }
        val oldDays = days.keys.removeAll { it < today - LearnTuning.DAYS_KEEP }
        val oldWeeks = weeks.keys.removeAll { it + 6 < today - LearnTuning.WEEKS_KEEP_DAYS }
        val oldMonths = months.keys.removeAll { nextMonth(it) - 1 < today - LearnTuning.MONTHS_KEEP_DAYS }
        if (oldNotes) forgetNotes()
        return oldNotes || oldDays || oldWeeks || oldMonths
    }

    private fun forgetNotes() {
        val here = noteIds()
        fun without(lines: List<DigestLine>): List<DigestLine>? =
            lines.takeIf { all -> all.any { !here.containsAll(it.notes) } }?.map { it.copy(notes = it.notes.filter(here::contains)) }
        days.edit { day -> without(day.lines)?.let { day.copy(lines = it) } }
        for (spans in listOf(weeks, months)) spans.edit { span -> without(span.lines)?.let { span.copy(lines = it) } }
    }

    fun clear(): Boolean {
        val all = listOf(days, weeks, months)
        if (notes.isEmpty() && all.all { it.isEmpty() }) return false
        notes.clear()
        all.forEach { it.clear() }
        return true
    }

    private fun dropDayLines(gone: (DigestLine) -> Boolean): Boolean =
        days.edit { day -> day.takeIf { it.lines.any(gone) }?.let { it.copy(lines = it.lines.filterNot(gone), brief = "") } }

    private fun dropSpanLines(gone: (DigestLine) -> Boolean): Boolean {
        fun edit(spans: MutableMap<Long, SpanDigest>) =
            spans.edit { span -> span.takeIf { it.lines.any(gone) }?.let { it.copy(lines = it.lines.filterNot(gone), brief = "") } }
        return edit(weeks) or edit(months)
    }

    /** The overviews that may talk about [day]: its week, its month and, with [ofDay], the day. */
    private fun dropOverviews(day: Long, ofDay: Boolean): Boolean {
        fun MutableMap<Long, SpanDigest>.hush(key: Long): Boolean {
            val span = this[key]?.takeIf { it.brief.isNotEmpty() } ?: return false
            this[key] = span.copy(brief = "")
            return true
        }
        val told = days[day]?.takeIf { ofDay && it.brief.isNotEmpty() }
        if (told != null) days[day] = told.copy(brief = "")
        val week = weekOf(day)
        return weeks.hush(week) or months.hush(monthOfWeek(week)) or (told != null)
    }

    /** Puts in what [change] returns; null leaves an entry as it is. */
    private inline fun <T> MutableMap<Long, T>.edit(change: (T) -> T?): Boolean {
        var changed = false
        for (entry in entries) change(entry.value)?.let { entry.setValue(it); changed = true }
        return changed
    }

    /** Days are counted from 1970-01-01. A week is named by its Monday, a month by its first day. */
    companion object {
        fun weekOf(day: Long): Long = day - Math.floorMod(day + 3, 7L)

        fun monthOf(day: Long): Long = LocalDate.ofEpochDay(day).withDayOfMonth(1).toEpochDay()

        /** A week belongs to the month its Sunday is in. */
        fun monthOfWeek(week: Long): Long = monthOf(week + 6)

        private fun daysOf(week: Long): LongRange = week..week + 6

        private fun nextMonth(month: Long): Long = LocalDate.ofEpochDay(month).plusMonths(1).toEpochDay()

        /** From the first to the last day of all weeks that belong to [month]. */
        fun monthCover(month: Long): LongRange {
            val next = nextMonth(month)
            val lastSunday = next - 1 - Math.floorMod(next + 3, 7L)
            return weekOf(month)..lastSunday
        }
    }
}
