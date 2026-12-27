package com.shlok.ezer.proactive

import com.shlok.ezer.core.engine.proactive.DigestData
import com.shlok.ezer.core.engine.proactive.DigestPool
import com.shlok.ezer.core.engine.proactive.LearnTuning
import com.shlok.ezer.core.engine.proactive.ProactiveCall
import com.shlok.ezer.core.engine.proactive.NoticeDay
import com.shlok.ezer.core.engine.proactive.DigestLevel
import com.shlok.ezer.core.engine.proactive.DigestLine
import com.shlok.ezer.core.engine.proactive.DigestView
import com.shlok.ezer.core.engine.proactive.DigestViewLine
import com.shlok.ezer.core.engine.proactive.DigestsView
import com.shlok.ezer.core.engine.proactive.NoticeSpan
import com.shlok.ezer.core.engine.proactive.SpanKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import com.shlok.ezer.proactive.LearnRunner.Companion.MARK_ALL
import com.shlok.ezer.proactive.LearnRunner.Companion.MARK_NOTE
import com.shlok.ezer.proactive.LearnRunner.Companion.MARK_DAY
import com.shlok.ezer.proactive.LearnRunner.Companion.MARK_WEEK
import com.shlok.ezer.proactive.LearnRunner.Companion.MARK_MONTH
import com.shlok.ezer.proactive.LearnRunner.Companion.AUTO_SPANS_MAX

internal fun LearnRunner.digests(which: DigestLevel): DigestsView? {
    if (!on() || !digest()) return null
    val ok: (String) -> Boolean = { eligible(it) }
    val pool = freshDigest() ?: return null
    var withheld = 0
    fun view(start: Long, end: Long, madeAtMs: Long, partial: Boolean, lines: List<DigestLine>, leftOut: Int): DigestView? {
        val (given, rest) = lines.filter { it.apps.isNotEmpty() }.partition { it.apps.all(ok) }
        withheld += rest.size
        return if (given.isEmpty()) null else DigestView(start, end, madeAtMs, partial, given.map { DigestViewLine(it.text, it.apps) }, leftOut)
    }
    val out = when (which) {
        DigestLevel.Day -> pool.days().mapNotNull { view(it.day, it.day, it.madeAtMs, it.partial, it.lines, it.leftOut) }
        DigestLevel.Week -> pool.spans(SpanKind.Week).mapNotNull { view(it.start, it.start + 6, it.madeAtMs, it.partial, it.lines, it.leftOut) }
        DigestLevel.Month -> pool.spans(SpanKind.Month).mapNotNull {
            val cover = DigestPool.monthCover(it.start)
            view(cover.first, cover.last, it.madeAtMs, it.partial, it.lines, it.leftOut)
        }
    }
    return DigestsView(out, withheld)
}

internal fun LearnRunner.freshDigest(): DigestPool? = loadedDigest()?.also { if (it.expire(dayOf(clock()))) saveDigest(it) }

internal fun LearnRunner.loadedDigest(): DigestPool? {
    digestPool?.let { return it }
    return try {
        DigestPool(digestStore.load()).also {
            digestPool = it
            notesFlow.value = it.all()
            daysFlow.value = it.days()
            weeksFlow.value = it.spans(SpanKind.Week)
            monthsFlow.value = it.spans(SpanKind.Month)
            removedFlow.value = removedOf(it)
            removedDaysFlow.value = it.removedDays()
            val pending = purges.digestPurges
            if (pending.isNotEmpty()) {
                applyDigestPurges(it, pending)
                digestPurgesApplied = digestPurgesApplied + pending
                saveDigest(it)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn digest unavailable: ${e.javaClass.simpleName}")
        null
    }
}

internal fun LearnRunner.saveDigest(pool: DigestPool): Boolean {
    notesFlow.value = pool.all()
    daysFlow.value = pool.days()
    weeksFlow.value = pool.spans(SpanKind.Week)
    monthsFlow.value = pool.spans(SpanKind.Month)
    removedFlow.value = removedOf(pool)
    removedDaysFlow.value = pool.removedDays()
    return try {
        digestStore.save(pool.data())
        digestUnsaved = false
        if (digestPurgesApplied.isNotEmpty()) {
            purges.digestPurges = purges.digestPurges - digestPurgesApplied
            digestPurgesApplied = emptySet()
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn digest save failed: ${e.javaClass.simpleName}")
        digestUnsaved = true
        false
    }
}

internal fun LearnRunner.restoreDigest(data: DigestData) {
    val pool = DigestPool(data)
    digestPool = pool
    notesFlow.value = pool.all()
    daysFlow.value = pool.days()
    weeksFlow.value = pool.spans(SpanKind.Week)
    monthsFlow.value = pool.spans(SpanKind.Month)
    removedFlow.value = removedOf(pool)
    removedDaysFlow.value = pool.removedDays()
}

internal fun LearnRunner.removedOf(pool: DigestPool): Set<Pair<SpanKind, Long>> =
    SpanKind.entries.flatMapTo(HashSet()) { kind -> pool.removedSpans(kind).map { kind to it } }

internal fun LearnRunner.deleteNote(id: String) = digestRemove(setOf(MARK_NOTE + id))

internal fun LearnRunner.dropDigest() {
    if (notesApp != null || dayInFlight != null || spanInFlight != null) stopRequest()
    digestPool = null
    digestUnsaved = false
    todayWanted = false
    weekWanted = false
    monthWanted = false
    dayTries.clear()
    partialTries.clear()
    spanTries.clear()
    if (notesFlow.value.isNotEmpty()) notesFlow.value = emptyList()
    if (daysFlow.value.isNotEmpty()) daysFlow.value = emptyList()
    if (weeksFlow.value.isNotEmpty()) weeksFlow.value = emptyList()
    if (monthsFlow.value.isNotEmpty()) monthsFlow.value = emptyList()
    if (removedFlow.value.isNotEmpty()) removedFlow.value = emptySet()
    if (removedDaysFlow.value.isNotEmpty()) removedDaysFlow.value = emptySet()
    digestPurgesApplied = emptySet()
    purges.digestPurges = if (wipe("digest") { digestStore.wipe() }) emptySet() else setOf(MARK_ALL)
}

internal fun LearnRunner.topicsGone(ids: Set<String>) {
    if (ids.isEmpty()) return
    buffer.forgetTopics(ids)
    val c = contactPool ?: loadedContacts() ?: return
    if (c.forgetTopics(ids)) saveContacts(c)
}

internal fun LearnRunner.dayToDigest(now: Long): Pair<Long, Boolean>? {
    if (!digest()) {
        digestPool?.let { if (it.expire(dayOf(now))) saveDigest(it) }
        return null
    }
    val pool = freshDigest() ?: return null
    val today = dayOf(now)
    if (todayWanted) {
        if (pool.dayInput(today).isNotEmpty()) return today to true
        todayWanted = false
    }
    val j = journal
    pool.dueDay(today) { d ->
        (dayTries[d] ?: 0) < LearnTuning.DAY_TRIES_MAX && (j == null || !j.hasPending(startOf(d), startOf(d + 1), eligible))
    }?.let { return it to false }
    if ((partialTries[today] ?: 0) < LearnTuning.DAY_TRIES_MAX && pool.todayAutoDue(today, now)) return today to true
    return null
}

internal fun LearnRunner.startOf(day: Long): Long = java.time.LocalDate.ofEpochDay(day).atStartOfDay(zone()).toInstant().toEpochMilli()

internal fun LearnRunner.digestToday() {
    if (!on() || !digest()) return
    todayWanted = true
    holdUntilMs = 0L
    if (host != null) evaluate()
}

internal fun LearnRunner.deleteDay(day: Long) {
    loadedDigest() ?: return
    if (dayInFlight == day) stopRequest()
    if (day == dayOf(clock())) todayWanted = false
    digestRemove(setOf(MARK_DAY + day))
}

internal fun LearnRunner.sendDay(scope: CoroutineScope, day: Long, partial: Boolean) {
    val pool = loadedDigest() ?: return publish(LearnStatus.StoreUnavailable)
    if (consent() == null) return publish(LearnStatus.NeedsConsent)
    val input = pool.dayInput(day)
    if (input.isEmpty()) return publish(LearnStatus.Idle)
    sendRollup(
        scope, "day digest", ProactiveCall.Day, pool,
        begin = {
            dayInFlight = day
            if (partial) todayWanted = false
        },
        request = { model, lang, z -> NoticeDay(model, lang).digest(input, z, appLabel) },
        apply = {
            pool.setDay(day, input, it.lines, clock(), partial, it.brief)
            "${input.size} notes, ${pool.day(day)?.lines?.size ?: 0} lines, partial=$partial, brief=${pool.day(day)?.brief?.isNotEmpty() == true}"
        },
        tried = { (if (partial) partialTries else dayTries).let { it[day] = (it[day] ?: 0) + 1 } },
    )
}

internal fun LearnRunner.spanToDigest(now: Long): Triple<SpanKind, Long, Boolean>? {
    if (!digest()) return null
    val pool = loadedDigest() ?: return null
    val today = dayOf(now)
    val j = journal
    fun given(kind: SpanKind, start: Long) = (spanTries[kind to start] ?: 0) >= LearnTuning.SPAN_TRIES_MAX
    fun auto(kind: SpanKind, due: () -> Long?): Long? {
        repeat(AUTO_SPANS_MAX) {
            val start = due() ?: return null
            if (pool.spanInput(kind, start, withPartial = false).isNotEmpty()) return start
            pool.setSpan(kind, start, emptyList(), emptyList(), now, partial = false)
            saveDigest(pool)
            log("${kind.name.lowercase()} digest: nothing to merge, recorded empty")
        }
        return null
    }
    if (weekWanted) {
        val week = DigestPool.weekOf(today)
        if (pool.spanInput(SpanKind.Week, week, withPartial = true).isNotEmpty()) return Triple(SpanKind.Week, week, true)
        weekWanted = false
    }
    auto(SpanKind.Week) {
        pool.dueWeek(
            today,
            dayReady = { d, owed ->
                (owed && (dayTries[d] ?: 0) < LearnTuning.DAY_TRIES_MAX) || (j != null && j.hasPending(startOf(d), startOf(d + 1), eligible))
            },
            canTry = { !given(SpanKind.Week, it) },
        )
    }?.let { return Triple(SpanKind.Week, it, false) }
    if (monthWanted) {
        val month = DigestPool.monthOf(today)
        if (pool.spanInput(SpanKind.Month, month, withPartial = true).isNotEmpty()) return Triple(SpanKind.Month, month, true)
        monthWanted = false
    }
    auto(SpanKind.Month) {
        pool.dueMonth(today, weekReady = { w, owed -> owed && !given(SpanKind.Week, w) }, canTry = { !given(SpanKind.Month, it) })
    }?.let { return Triple(SpanKind.Month, it, false) }
    return null
}

internal fun LearnRunner.digestWeek() {
    if (!on() || !digest()) return
    if (loadedDigest()?.todayStale(dayOf(clock())) == true) todayWanted = true
    weekWanted = true
    holdUntilMs = 0L
    if (host != null) evaluate()
}

internal fun LearnRunner.digestMonth() {
    if (!on() || !digest()) return
    val today = dayOf(clock())
    val pool = loadedDigest()
    if (pool?.todayStale(today) == true) todayWanted = true
    val week = DigestPool.weekOf(today)
    if (DigestPool.monthOfWeek(week) == DigestPool.monthOf(today) && pool?.removedSpans(SpanKind.Week)?.contains(week) != true) weekWanted = true
    monthWanted = true
    holdUntilMs = 0L
    if (host != null) evaluate()
}

internal fun LearnRunner.deleteSpan(kind: SpanKind, start: Long) {
    loadedDigest() ?: return
    if (spanInFlight == kind to start) stopRequest()
    val today = dayOf(clock())
    if (kind == SpanKind.Week && start == DigestPool.weekOf(today)) weekWanted = false
    if (kind == SpanKind.Month && start == DigestPool.monthOf(today)) monthWanted = false
    digestRemove(setOf((if (kind == SpanKind.Week) MARK_WEEK else MARK_MONTH) + start))
}

internal fun LearnRunner.sendSpan(scope: CoroutineScope, kind: SpanKind, start: Long, partial: Boolean) {
    val pool = loadedDigest() ?: return publish(LearnStatus.StoreUnavailable)
    if (consent() == null) return publish(LearnStatus.NeedsConsent)
    val input = pool.spanInput(kind, start, withPartial = partial)
    if (input.isEmpty()) return publish(LearnStatus.Idle)
    val name = "${kind.name.lowercase()} digest"
    sendRollup(
        scope, name, ProactiveCall.Span, pool,
        begin = {
            spanInFlight = kind to start
            if (partial) { if (kind == SpanKind.Week) weekWanted = false else monthWanted = false }
        },
        request = { model, lang, _ -> NoticeSpan(model, lang).digest(kind, start, input, appLabel) },
        apply = {
            pool.setSpan(kind, start, input, it.lines, clock(), partial, it.brief)
            "${input.size} lines in, ${pool.span(kind, start)?.lines?.size ?: 0} lines, partial=$partial, brief=${pool.span(kind, start)?.brief?.isNotEmpty() == true}"
        },
        tried = { spanTries[kind to start] = (spanTries[kind to start] ?: 0) + 1 },
    )
}
