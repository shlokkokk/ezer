package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.trigger.ConditionNotify
import com.shlok.ezer.core.trigger.ExecutionWindow
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSource
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState
import java.time.Instant
import java.time.LocalDate
import kotlin.random.Random

internal const val NEW_YORK = "America/New_York"
internal val PLACES = listOf(NEW_YORK, "Europe/Berlin", "Australia/Lord_Howe", "America/Sao_Paulo", "Asia/Beirut", "Asia/Kolkata", "Asia/Kathmandu", "Pacific/Apia", "UTC")

internal fun ms(instant: String): Long = Instant.parse(instant).toEpochMilli()

internal fun daily(clocks: List<String>, zone: String, next: Long, id: String = "p", days: List<Int> = emptyList()) = TriggerDefinition(id, "chat", "goal", next,
    calendarTime = clocks.first(), calendarTimes = clocks.takeIf { it.size > 1 }.orEmpty(), calendarZone = zone, calendarDays = days)

internal val ANA = Person("Ana", listOf("+91 95555 11111"), "1")
internal val OTHER_ANA = Person("Ana", listOf("+91 95555 22222"), "2")
internal val ODD_NAME = Person("Nora -", listOf("+1 (555) 010-0000"))

/** Plans, times and ledgers from a fixed seed. */
internal class PlanSamples(seed: Int) {
    val random = Random(seed)

    fun <T> any(vararg options: T): T = options[random.nextInt(options.size)]
    fun <T> any(options: List<T>): T = options[random.nextInt(options.size)]
    fun chance(percent: Int) = random.nextInt(100) < percent

    /** Mostly near the days on which clocks change. */
    fun moment(): Long {
        val day = LocalDate.parse(any("2026-03-08", "2026-03-29", "2026-04-05", "2026-10-04", "2026-10-25", "2026-11-01", "2011-12-29", "2018-11-04", "2017-02-19",
            "2022-03-27", "2028-02-29", "2026-12-31", "2026-06-10")).plusDays(random.nextLong(-3, 4))
        val at = day.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() + random.nextLong(0, 86_400_000)
        return when (random.nextInt(4)) { 0 -> at; 1 -> at / 1000 * 1000; 2 -> at / 60_000 * 60_000; else -> at / 1_800_000 * 1_800_000 }
    }

    fun clocks(max: Int = 3): List<String> = List(random.nextInt(1, max + 1)) {
        "%02d:%02d".format(any(0, 1, 2, 2, 3, 9, 23, random.nextInt(24)), any(0, 30, 30, random.nextInt(60)))
    }.distinct().sorted()

    fun days(): List<Int> = if (chance(50)) emptyList() else (1..7).filter { chance(40) }.ifEmpty { listOf(random.nextInt(1, 8)) }

    fun window(days: List<Int> = emptyList()): ExecutionWindow {
        val start = any(0, 60, 120, 150, 1320, random.nextInt(1440))
        return ExecutionWindow(start, any(0, 180, 360, 1440, random.nextInt(1441)).takeIf { it != start } ?: (start + 7), days)
    }

    fun plan(id: String, around: Long): TriggerDefinition {
        val next = (around + random.nextLong(-3, 4) * any(1L, 60_000L, 3_600_000L, 86_400_000L)).coerceAtLeast(0)
        val kind = random.nextInt(3)
        val zone = any(PLACES)
        val clocks = clocks()
        val reminder = chance(25)
        val condition = "is it so".takeIf { !reminder && chance(40) }
        val windows = when { chance(65) -> emptyList(); chance(30) -> DEEPSEEK_OFF_PEAK_WINDOWS; else -> listOf(window()) }
        val people = any(emptyList(), emptyList(), listOf(ANA), listOf(ANA, OTHER_ANA), listOf(ODD_NAME))
        return TriggerDefinition(id, "chat", any("tell them", "look"), if (kind == 2 && chance(80)) nextCalendarAt(clocks, zone, emptyList(), next) else next,
            intervalMs = any(1_000L, 60_000L, 90_000L, 3_600_000L, 86_400_000L).takeIf { kind == 1 },
            conditionGoal = condition, enabled = chance(75), idleOnly = chance(25), lastConditionMet = any(null, true, false).takeIf { condition != null },
            reminderText = "drink".takeIf { reminder },
            calendarTime = clocks.first().takeIf { kind == 2 }, calendarZone = zone.takeIf { kind == 2 },
            calendarDays = if (kind == 2) days() else emptyList(), calendarTimes = clocks.takeIf { kind == 2 && (it.size > 1 || chance(30)) }.orEmpty(),
            notifyWhen = if (condition != null && chance(40)) ConditionNotify.EachTimeMet else ConditionNotify.BecomesMet,
            cooldownMs = any(null, 60_000L, 86_400_000L).takeIf { condition != null },
            lastValue = any(null, "3").takeIf { condition != null }, baselineValue = any(null, "2").takeIf { condition != null },
            baselineAtMs = any(null, around - 5_000).takeIf { condition != null }, lastFiredAtMs = any(null, around - 60_000, around + 90_000).takeIf { condition != null },
            source = any(TriggerSource.entries), preauthorizedCallNumber = any(null, "+919555511111").takeIf { !reminder },
            executionWindowZone = (if (windows == DEEPSEEK_OFF_PEAK_WINDOWS) "UTC" else any(PLACES)).takeIf { windows.isNotEmpty() }, executionWindows = windows,
            miniappId = "app".takeIf { chance(20) }, miniappFeed = null,
            channelPeer = ChannelPeer("c", "someone", "t", "group", any(null, "message-1")).takeIf { chance(20) },
            people = if (reminder) emptyList() else people, openPeople = if (reminder) emptyList() else any(emptyList(), listOf("leo")),
            sendsAllowed = !reminder && people.isNotEmpty() && chance(50))
    }

    fun slots(plan: TriggerDefinition, around: Long): List<TriggerWindow> = List(random.nextInt(4)) {
        val due = if (chance(20)) plan.nextAtMs else around + random.nextLong(-5, 6) * any(1L, 60_000L, 3_600_000L, 86_400_000L * 40)
        TriggerWindow(plan.id, due, any(due, around, due + 1_000), any(0L, 2L), any(TriggerWindowState.entries), any(null, "why", "plan_edited", "plan_disabled"))
    }.distinctBy { it.key }
}
