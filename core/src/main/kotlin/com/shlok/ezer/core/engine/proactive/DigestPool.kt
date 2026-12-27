package com.shlok.ezer.core.engine.proactive

import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.Serializable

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

@Serializable
data class DigestLine(
    val text: String,
    val notes: List<String> = emptyList(),
    val apps: List<String> = emptyList(),
    val days: List<Long> = emptyList(),
    val weeks: List<Long> = emptyList(),
)

enum class SpanKind {
    Week,
    Month,
}

@Serializable
data class SpanDigest(
    val start: Long,
    val madeAtMs: Long = 0L,
    val lines: List<DigestLine> = emptyList(),
    val partial: Boolean = false,
    val inputCount: Int = 0,
    val leftOut: Int = 0,
    val brief: String? = null,
    val briefApps: List<String> = emptyList(),
    val removed: Boolean = false,
)

class SpanInput(
    val from: Long,
    val line: DigestLine,
)

@Serializable
data class DayDigest(
    val day: Long,
    val madeAtMs: Long = 0L,
    val lines: List<DigestLine> = emptyList(),
    val partial: Boolean = false,
    val noteCount: Int = 0,
    val leftOut: Int = 0,
    val brief: String? = null,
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

class DigestPool(
    data: DigestData = DigestData(),
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val notesMap = LinkedHashMap<String, DigestNote>()
    private val daysMap = LinkedHashMap<Long, DayDigest>()
    private val weeksMap = LinkedHashMap<Long, SpanDigest>()
    private val monthsMap = LinkedHashMap<Long, SpanDigest>()

    init {
        for (n in data.notes) notesMap[n.id] = n
        for (d in data.days) daysMap[d.day] = d
        for (w in data.weeks) weeksMap[w.start] = w
        for (m in data.months) monthsMap[m.start] = m
    }

    fun data(): DigestData = DigestData(
        version = 1,
        notes = notesMap.values.sortedBy { it.fromMs },
        days = daysMap.values.sortedBy { it.day },
        weeks = weeksMap.values.sortedBy { it.start },
        months = monthsMap.values.sortedBy { it.start },
    )

    fun days(): List<DayDigest> = daysMap.values.filter { !it.removed }.sortedByDescending { it.day }

    fun day(day: Long): DayDigest? = daysMap[day]?.takeIf { !it.removed }

    fun removedDays(): Set<Long> = daysMap.values.filter { it.removed }.mapTo(LinkedHashSet()) { it.day }

    fun dayRemoved(day: Long): Boolean = daysMap[day]?.removed == true

    fun removedSpans(kind: SpanKind): Set<Long> =
        mapOf(kind).values.filter { it.removed }.mapTo(LinkedHashSet()) { it.start }

    fun dueDay(today: Long, settled: (Long) -> Boolean): Long? {
        val candidateDays = notesMap.values.map { it.day }.filter { it < today }.distinct().sorted()
        for (d in candidateDays) {
            if (needsDigest(d) && settled(d)) return d
        }
        return null
    }

    private fun needsDigest(day: Long): Boolean {
        val d = daysMap[day] ?: return true
        if (d.removed) return false
        return d.partial || notesMap.values.any { it.day == day && it.madeAtMs > d.madeAtMs }
    }

    fun dayInput(day: Long): List<DigestNote> {
        val byApp = notesMap.values
            .filter { it.day == day }
            .sortedBy { it.fromMs }
            .groupBy { it.packageName }
        if (byApp.isEmpty()) return emptyList()
        val queues = byApp.values.map { ArrayDeque(it) }
        val out = ArrayList<DigestNote>(minOf(LearnTuning.DAY_NOTES_MAX, byApp.values.sumOf { it.size }))
        while (out.size < LearnTuning.DAY_NOTES_MAX) {
            var added = false
            for (q in queues) {
                if (out.size >= LearnTuning.DAY_NOTES_MAX) break
                val next = q.removeFirstOrNull()
                if (next != null) {
                    out.add(next)
                    added = true
                }
            }
            if (!added) break
        }
        return out.sortedBy { it.fromMs }
    }

    fun setDay(
        day: Long,
        given: List<DigestNote>,
        signals: List<NoteSignal>,
        nowMs: Long,
        partial: Boolean = false,
        brief: String? = null,
    ) {
        val storedIds = notesMap.keys
        val validGiven = given.filter { it.id in storedIds }
        val lines = ArrayList<DigestLine>()
        for (sig in signals) {
            val cited = sig.entries.mapNotNull { given.getOrNull(it) }.filter { it.id in storedIds }
            if (cited.isEmpty()) continue
            val apps = cited.map { it.packageName }.distinct()
            lines.add(DigestLine(text = sig.text, notes = cited.map { it.id }, apps = apps))
        }
        val keepBrief = brief != null && validGiven.size == given.size && given.isNotEmpty()
        val briefApps = if (keepBrief) validGiven.map { it.packageName }.distinct() else emptyList()
        val totalNotes = notesMap.values.count { it.day == day }
        daysMap[day] = DayDigest(
            day = day,
            madeAtMs = maxOf(nowMs, given.maxOfOrNull { it.madeAtMs } ?: 0L),
            lines = lines,
            partial = partial,
            noteCount = given.size,
            leftOut = (totalNotes - validGiven.size).coerceAtLeast(0),
            brief = if (keepBrief && lines.size == signals.size && lines.isNotEmpty()) brief else null,
            briefApps = if (keepBrief && lines.size == signals.size && lines.isNotEmpty()) briefApps else emptyList(),
            removed = false,
        )
    }

    fun spans(kind: SpanKind): List<SpanDigest> =
        mapOf(kind).values.filter { !it.removed }.sortedByDescending { it.start }

    fun span(kind: SpanKind, start: Long): SpanDigest? =
        mapOf(kind)[start]?.takeIf { !it.removed }

    private fun dayOwed(day: Long): Boolean = notesMap.values.any { it.day == day } && needsDigest(day)

    private fun weekOwed(week: Long): Boolean = needsSpan(SpanKind.Week, week) || (week..week + 6).any(::dayOwed)

    private fun needsSpan(kind: SpanKind, start: Long): Boolean {
        val made = when (kind) {
            SpanKind.Week -> daysMap.values.filter { !it.removed && !it.partial && weekOf(it.day) == start }.map { it.madeAtMs }
            SpanKind.Month -> weeksMap.values.filter { !it.removed && !it.partial && monthOfWeek(it.start) == start }.map { it.madeAtMs }
        }
        if (made.isEmpty()) return false
        val d = mapOf(kind)[start] ?: return true
        if (d.removed) return false
        return d.partial || made.any { it > d.madeAtMs }
    }

    fun dueWeek(
        today: Long,
        dayReady: (Long, Boolean) -> Boolean,
        canTry: (Long) -> Boolean,
    ): Long? {
        val thisWeek = weekOf(today)
        return daysMap.keys.asSequence().map(::weekOf).distinct().sorted().firstOrNull { w ->
            w < thisWeek && needsSpan(SpanKind.Week, w) && !canTry(w) && (w..w + 6).none { dayReady(it, dayOwed(it)) }
        }
    }

    fun dueMonth(
        today: Long,
        weekReady: (Long, Boolean) -> Boolean,
        canTry: (Long) -> Boolean,
    ): Long? {
        val thisMonth = monthOf(today)
        val known = (daysMap.keys.asSequence() + notesMap.values.asSequence().map { it.day }).map(::weekOf).distinct().toList()
        return weeksMap.keys.asSequence().map(::monthOfWeek).distinct().sorted().firstOrNull { m ->
            m < thisMonth && needsSpan(SpanKind.Month, m) && !canTry(m) &&
                known.none { w -> monthOfWeek(w) == m && weekReady(w, weekOwed(w)) }
        }
    }

    fun todayAutoDue(today: Long, nowMs: Long): Boolean {
        val todayNotes = notesMap.values.filter { it.day == today }
        if (todayNotes.size < LearnTuning.TODAY_AUTO_MIN_NOTES) return false
        val existing = daysMap[today]
        if (existing == null) {
            val oldest = todayNotes.minOf { it.fromMs }
            return todayNotes.size >= LearnTuning.TODAY_AUTO_READY_NOTES ||
                nowMs - oldest >= LearnTuning.TODAY_AUTO_WAIT_MS
        }
        if (existing.removed) return false
        val newerCount = todayNotes.size - existing.noteCount
        return newerCount > 0 && nowMs - existing.madeAtMs >= LearnTuning.TODAY_AUTO_INTERVAL_MS
    }

    fun todayStale(today: Long): Boolean {
        val existing = daysMap[today] ?: return false
        if (existing.removed) return false
        val currentCount = notesMap.values.count { it.day == today }
        return currentCount != existing.noteCount
    }

    fun spanInput(kind: SpanKind, start: Long, withPartial: Boolean): List<SpanInput> {
        val groups: List<List<SpanInput>> = when (kind) {
            SpanKind.Week -> (start until start + 7).mapNotNull { d ->
                val dd = daysMap[d]?.takeIf { !it.removed && (withPartial || !it.partial) } ?: return@mapNotNull null
                dd.lines.map { SpanInput(d, it) }.takeIf { it.isNotEmpty() }
            }
            SpanKind.Month -> weeksMap.values
                .filter { !it.removed && monthOfWeek(it.start) == start && (withPartial || !it.partial) }
                .sortedBy { it.start }
                .mapNotNull { w ->
                    w.lines.map { SpanInput(w.start, it) }.takeIf { it.isNotEmpty() }
                }
        }
        if (groups.isEmpty()) return emptyList()
        val queues = groups.map { ArrayDeque(it) }
        val out = ArrayList<SpanInput>()
        var chars = 0
        while (chars < LearnTuning.SPAN_INPUT_CHARS) {
            var added = false
            for (q in queues) {
                val next = q.removeFirstOrNull() ?: continue
                if (out.isNotEmpty() && chars + next.line.text.length > LearnTuning.SPAN_INPUT_CHARS) {
                    return out.sortedBy { it.from }
                }
                out.add(next)
                chars += next.line.text.length
                added = true
            }
            if (!added) break
        }
        return out.sortedBy { it.from }
    }

    fun setSpan(
        kind: SpanKind,
        start: Long,
        given: List<SpanInput>,
        signals: List<NoteSignal>,
        nowMs: Long,
        partial: Boolean = false,
        brief: String? = null,
    ) {
        val lines = ArrayList<DigestLine>()
        val allApps = LinkedHashSet<String>()
        for (sig in signals) {
            val cited = sig.entries.mapNotNull { given.getOrNull(it) }
            if (cited.isEmpty()) continue
            val apps = cited.flatMap { it.line.apps }.distinct()
            allApps.addAll(apps)
            val days = if (kind == SpanKind.Week) {
                cited.map { it.from }.distinct().sorted()
            } else {
                cited.flatMap { it.line.days }.distinct().sorted()
            }
            val weeks = if (kind == SpanKind.Month) {
                cited.map { it.from }.distinct().sorted()
            } else {
                emptyList()
            }
            lines.add(
                DigestLine(
                    text = sig.text,
                    notes = cited.flatMap { it.line.notes }.distinct().filter { it in notesMap },
                    apps = apps,
                    days = days,
                    weeks = weeks,
                ),
            )
        }
        val keepBrief = brief != null && given.isNotEmpty()
        val totalLines = when (kind) {
            SpanKind.Week -> (start until start + 7).sumOf { d ->
                daysMap[d]?.takeIf { !it.removed && (partial || !it.partial) }?.lines?.size ?: 0
            }
            SpanKind.Month -> weeksMap.values
                .filter { !it.removed && monthOfWeek(it.start) == start && (partial || !it.partial) }
                .sumOf { it.lines.size }
        }
        val lowerMadeMax = when (kind) {
            SpanKind.Week -> daysMap.values.filter { !it.removed && weekOf(it.day) == start }.maxOfOrNull { it.madeAtMs } ?: 0L
            SpanKind.Month -> weeksMap.values.filter { !it.removed && monthOfWeek(it.start) == start }.maxOfOrNull { it.madeAtMs } ?: 0L
        }
        val map = mapOf(kind)
        map[start] = SpanDigest(
            start = start,
            madeAtMs = maxOf(nowMs, lowerMadeMax),
            lines = lines,
            partial = partial,
            inputCount = given.size,
            leftOut = (totalLines - given.size).coerceAtLeast(0),
            brief = if (keepBrief && lines.size == signals.size && lines.isNotEmpty()) brief else null,
            briefApps = if (keepBrief && lines.size == signals.size && lines.isNotEmpty()) allApps.toList() else emptyList(),
            removed = false,
        )
    }

    fun deleteSpan(kind: SpanKind, start: Long): Boolean {
        val map = mapOf(kind)
        val existing = map[start] ?: return false
        if (existing.removed) return false
        map[start] = existing.copy(lines = emptyList(), brief = null, briefApps = emptyList(), removed = true)
        if (kind == SpanKind.Week) {
            dropWeekFromMonths(start)
        }
        return true
    }

    fun all(): List<DigestNote> = notesMap.values.sortedBy { it.fromMs }

    fun notes(day: Long): List<DigestNote> = notesMap.values.filter { it.day == day }.sortedBy { it.fromMs }

    fun add(
        packageName: String,
        entries: List<NoticeEntry>,
        signals: List<NoteSignal>,
        zone: ZoneId,
        nowMs: Long,
    ): Int {
        var added = 0
        for (sig in signals) {
            val cited = sig.entries.mapNotNull { entries.getOrNull(it) }
            if (cited.isEmpty()) continue
            val fromMs = cited.minOf { it.atMs }
            val toMs = cited.maxOf { it.atMs }
            val day = TopicPool.dayOf(fromMs, zone)
            val title = cited.map { it.title }.distinct().singleOrNull()?.takeIf { it.isNotBlank() }
            val id = newId()
            notesMap[id] = DigestNote(
                id = id,
                packageName = packageName,
                day = day,
                fromMs = fromMs,
                toMs = toMs,
                count = cited.size,
                title = title,
                text = sig.text,
                madeAtMs = nowMs,
            )
            added++
        }
        return added
    }

    fun expire(today: Long): Boolean {
        val noteCutoff = today - LearnTuning.NOTES_KEEP_DAYS
        val dayCutoff = today - LearnTuning.DAYS_KEEP
        val weekCutoff = today - LearnTuning.WEEKS_KEEP_DAYS
        val monthCutoff = today - LearnTuning.MONTHS_KEEP_DAYS
        var changed = false
        changed = notesMap.entries.removeAll { it.value.day < noteCutoff } || changed
        changed = daysMap.entries.removeAll { it.key < dayCutoff } || changed
        changed = weeksMap.entries.removeAll { it.key < weekCutoff } || changed
        changed = monthsMap.entries.removeAll { it.key < monthCutoff } || changed
        return changed
    }

    fun removePackages(keep: (String) -> Boolean): Boolean {
        var changed = false
        val removedIds = notesMap.values.filter { !keep(it.packageName) }.mapTo(HashSet()) { it.id }
        if (removedIds.isNotEmpty()) {
            notesMap.keys.removeAll(removedIds)
            changed = true
        }
        for ((d, dd) in daysMap.entries.toList()) {
            val nextLines = dd.lines.filter { l -> l.apps.all(keep) && l.notes.none { it in removedIds } }
            val nextBriefApps = dd.briefApps.filter(keep)
            val dropBrief = dd.briefApps.any { !keep(it) }
            if (nextLines.size != dd.lines.size || dropBrief) {
                daysMap[d] = dd.copy(
                    lines = nextLines,
                    brief = if (dropBrief) null else dd.brief,
                    briefApps = if (dropBrief) emptyList() else nextBriefApps,
                )
                changed = true
            }
        }
        if (pruneSpansByPackage(weeksMap, keep)) changed = true
        if (pruneSpansByPackage(monthsMap, keep)) changed = true
        return changed
    }

    fun deleteDay(day: Long): Boolean {
        val existing = daysMap[day]
        if (existing != null) {
            if (existing.removed) return false
            daysMap[day] = existing.copy(lines = emptyList(), brief = null, briefApps = emptyList(), removed = true)
        } else {
            daysMap[day] = DayDigest(day = day, madeAtMs = 0L, removed = true)
        }
        dropDayFromSpans(weeksMap, day)
        dropDayFromSpans(monthsMap, day)
        return true
    }

    fun delete(id: String): Boolean {
        val removed = notesMap.remove(id) ?: return false
        for ((d, dd) in daysMap.entries.toList()) {
            val nextLines = dd.lines.filter { id !in it.notes }
            if (nextLines.size != dd.lines.size) {
                daysMap[d] = dd.copy(lines = nextLines, brief = "", briefApps = emptyList())
            }
        }
        for (m in listOf(weeksMap, monthsMap)) {
            for ((k, s) in m.entries.toList()) {
                val nextLines = s.lines.filter { id !in it.notes }
                if (nextLines.size != s.lines.size) {
                    m[k] = s.copy(lines = nextLines, brief = "", briefApps = emptyList())
                }
            }
        }
        daysMap[removed.day]?.takeIf { !it.brief.isNullOrEmpty() }?.let {
            daysMap[removed.day] = it.copy(brief = "", briefApps = emptyList())
        }
        val wk = weekOf(removed.day)
        weeksMap[wk]?.takeIf { !it.brief.isNullOrEmpty() }?.let {
            weeksMap[wk] = it.copy(brief = "", briefApps = emptyList())
        }
        val mo = monthOfWeek(wk)
        monthsMap[mo]?.takeIf { !it.brief.isNullOrEmpty() }?.let {
            monthsMap[mo] = it.copy(brief = "", briefApps = emptyList())
        }
        return true
    }

    fun clear(): Boolean {
        val changed = notesMap.isNotEmpty() || daysMap.isNotEmpty() || weeksMap.isNotEmpty() || monthsMap.isNotEmpty()
        notesMap.clear()
        daysMap.clear()
        weeksMap.clear()
        monthsMap.clear()
        return changed
    }

    private fun mapOf(kind: SpanKind): LinkedHashMap<Long, SpanDigest> = when (kind) {
        SpanKind.Week -> weeksMap
        SpanKind.Month -> monthsMap
    }

    private fun dropDayFromSpans(map: LinkedHashMap<Long, SpanDigest>, day: Long) {
        for ((k, s) in map.entries.toList()) {
            val nextLines = s.lines.filter { day !in it.days }
            if (nextLines.size != s.lines.size) {
                map[k] = s.copy(lines = nextLines, brief = null, briefApps = emptyList())
            }
        }
    }

    private fun dropWeekFromMonths(week: Long) {
        for ((k, s) in monthsMap.entries.toList()) {
            val nextLines = s.lines.filter { week !in it.weeks }
            if (nextLines.size != s.lines.size) {
                monthsMap[k] = s.copy(lines = nextLines, brief = null, briefApps = emptyList())
            }
        }
    }

    private fun pruneSpansByPackage(map: LinkedHashMap<Long, SpanDigest>, keep: (String) -> Boolean): Boolean {
        var changed = false
        for ((k, s) in map.entries.toList()) {
            val nextLines = s.lines.filter { l -> l.apps.all(keep) }
            val dropBrief = s.briefApps.any { !keep(it) }
            if (nextLines.size != s.lines.size || dropBrief) {
                map[k] = s.copy(
                    lines = nextLines,
                    brief = if (dropBrief) null else s.brief,
                    briefApps = if (dropBrief) emptyList() else s.briefApps,
                )
                changed = true
            }
        }
        return changed
    }

    companion object {
        fun weekOf(day: Long): Long = day - Math.floorMod(day + 3L, 7L)

        fun monthOf(day: Long): Long = LocalDate.ofEpochDay(day).withDayOfMonth(1).toEpochDay()

        fun monthOfWeek(week: Long): Long = monthOf(week + 6L)

        fun monthCover(month: Long): LongRange {
            val firstDay = LocalDate.ofEpochDay(month).withDayOfMonth(1).toEpochDay()
            val lastDay = LocalDate.ofEpochDay(month).withDayOfMonth(1).plusMonths(1).minusDays(1).toEpochDay()
            val firstWeek = weekOf(firstDay).let { if (monthOfWeek(it) == month) it else it + 7L }
            val lastWeek = weekOf(lastDay).let { if (monthOfWeek(it) == month) it else it - 7L }
            return firstWeek..(lastWeek + 6L)
        }
    }
}
