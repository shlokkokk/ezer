package com.shlok.ezer.task

import com.shlok.ezer.core.trigger.ConditionNotify
import com.shlok.ezer.core.trigger.PlanDraft
import com.shlok.ezer.core.trigger.PlanExecutionWindow
import com.shlok.ezer.core.trigger.PlanRepeat
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.engine.trigger.PlanRunner
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerSource
import com.shlok.ezer.core.trigger.TriggerWindowState
import com.shlok.ezer.core.engine.trigger.editedTrigger
import com.shlok.ezer.core.engine.trigger.rescheduledTo
import com.shlok.ezer.core.engine.trigger.toPlanDraft
import com.shlok.ezer.core.engine.trigger.upcoming
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FileTriggerStoreTest {
    @Test fun whomAPlanWritesToSurvivesARestart() {
        val file = Files.createTempDirectory("trigger-people").resolve("triggers.json").toFile()
        val dash = com.shlok.ezer.core.person.Person("Nora -", listOf("+91 91234 56789"), "2")
        val plan = TriggerDefinition("plan", "thread", "text nora and leo", 1_000_000, people = listOf(dash), openPeople = listOf("leo"), sendsAllowed = true)
        FileTriggerStore(file).upsert(plan)
        assertEquals(plan, FileTriggerStore(file).get("plan"))
        assertEquals("Opening and saving it in the editor keeps them", listOf(plan.people, plan.openPeople, plan.sendsAllowed),
            editedTrigger(plan.toPlanDraft(), plan, "x", "x", 0).let { listOf(it.people, it.openPeople, it.sendsAllowed) })
    }

    @Test fun savingTextKeepsTheDelayedStartOfDailyAndWeeklyReminders() {
        val now = Instant.parse("2026-12-14T08:00:00Z").toEpochMilli()
        val early = Instant.parse("2026-12-14T09:00:00Z").toEpochMilli()
        val first = Instant.parse("2026-12-30T09:00:00Z").toEpochMilli()
        val second = Instant.parse("2026-12-30T17:00:00Z").toEpochMilli()

        for (days in listOf(emptyList(), listOf(3, 1))) {
            val file = Files.createTempDirectory("trigger-calendar-edit").resolve("triggers.json").toFile()
            val store = FileTriggerStore(file)
            store.upsert(TriggerDefinition(
                "reminder", "chat", "old text", first, reminderText = "old text",
                calendarTime = "09:00", calendarTimes = listOf("09:00", "17:00"),
                calendarZone = "UTC", calendarDays = days,
            ))
            val opened = store.get("reminder")!!
            val draft = opened.toPlanDraft().copy(content = "new text")
            val preview = editedTrigger(draft, opened, "unused", "unused", now)
            assertEquals(listOf(first, second), upcoming(preview, now, 2))

            val savedAt = now + 60_000
            val edited = editedTrigger(draft, opened, "unused", "unused", savedAt)
            assertTrue(store.edit(edited, original = opened))
            val reopened = FileTriggerStore(file)
            val saved = reopened.get(opened.id)!!
            assertEquals(first, saved.nextAtMs)
            assertEquals("new text", saved.reminderText)

            var armed: Long? = null
            val delivered = mutableListOf<Pair<Long, String?>>()
            val engine = PlanRunner(reopened, { armed = it }) { trigger, window ->
                delivered += window.dueAtMs to trigger.reminderText
                reopened.mark(window.key, TriggerWindowState.Delivered)
            }
            engine.rearm(savedAt)
            assertEquals(first, armed)
            engine.fire(early)
            assertTrue(delivered.isEmpty())
            engine.fire(first)
            assertEquals(listOf(first to "new text"), delivered)
            assertEquals(second, armed)
        }
    }

    @Test fun savingTaskTextKeepsTheRunWaitingForItsWindowUnlessTheClockChanges() {
        val due = Instant.parse("2026-12-14T08:00:00Z").toEpochMilli()
        val now = Instant.parse("2026-12-14T08:30:00Z").toEpochMilli()
        val opens = Instant.parse("2026-12-14T09:00:00Z").toEpochMilli()
        val moved = Instant.parse("2026-12-14T09:30:00Z").toEpochMilli()
        val original = editedTrigger(windowedTask, null, "task", "thread", due - 60_000)

        val draft = original.toPlanDraft().copy(content = "new goal")
        for ((edit, slot) in listOf(draft to due, draft.copy(clock = "09:30") to moved)) {
            val expected = maxOf(slot, opens)
            val file = Files.createTempDirectory("trigger-window-edit").resolve("triggers.json").toFile()
            val store = FileTriggerStore(file)
            store.upsert(original)
            assertTrue(store.edit(editedTrigger(edit, original, "unused", "unused", now), original))

            val reopened = FileTriggerStore(file)
            var armed: Long? = null
            val dispatched = mutableListOf<Pair<Long, String>>()
            val engine = PlanRunner(reopened, { armed = it }) { trigger, window ->
                dispatched += window.dueAtMs to trigger.goal
                reopened.mark(window.key, TriggerWindowState.Delivered)
            }
            engine.rearm(now)
            assertEquals(expected, armed)
            engine.fire(expected - 1)
            assertTrue(dispatched.isEmpty())
            engine.fire(expected)
            engine.fire(expected)
            assertEquals(listOf(slot to "new goal"), dispatched)
            assertEquals(expected + 86_400_000, armed)
        }
    }

    @Test fun savingTaskTextWhileWaitingForIdleKeepsTheRunEvenIfTheWindowClosed() {
        val due = Instant.parse("2026-12-14T08:00:00Z").toEpochMilli()
        val opens = Instant.parse("2026-12-14T09:00:00Z").toEpochMilli()
        val savedAt = Instant.parse("2026-12-14T09:05:00Z").toEpochMilli()
        val idleAt = Instant.parse("2026-12-14T09:10:00Z").toEpochMilli()
        val tomorrow = Instant.parse("2026-12-15T09:00:00Z").toEpochMilli()
        val monday = windowedTask.copy(repeat = PlanRepeat.Weekly, weekdays = setOf(1), windowEnd = "09:01")
        for ((plan, runAt) in listOf(windowedTask to idleAt, monday to tomorrow)) {
            val file = Files.createTempDirectory("trigger-window-idle").resolve("triggers.json").toFile()
            val store = FileTriggerStore(file)
            store.upsert(editedTrigger(plan.copy(whenIdle = true), null, "task", "thread", due - 60_000))
            var idle = false
            var armed: Long? = null
            val dispatched = mutableListOf<Pair<Long, String>>()
            fun engine(store: FileTriggerStore) = PlanRunner(store, { armed = it }, isIdle = { idle }) { trigger, window ->
                dispatched += window.dueAtMs to trigger.goal
                store.mark(window.key, TriggerWindowState.Delivered)
            }
            engine(store).fire(opens)
            assertTrue(store.windows().isEmpty())

            val original = store.get("task")!!
            val draft = original.toPlanDraft().copy(content = "new goal")
            assertTrue(store.edit(editedTrigger(draft, original, "unused", "unused", savedAt), original))
            val reopened = engine(FileTriggerStore(file))
            idle = true
            reopened.rearm(idleAt)
            assertEquals(runAt, armed)
            reopened.fire(runAt)
            assertEquals(listOf(due to "new goal"), dispatched)
        }
    }

    @Test fun savingTaskTextKeepsTheIdleWaitOfTasksWithoutAnExecutionWindow() {
        val due = Instant.parse("2026-12-14T08:00:00Z").toEpochMilli()
        val savedAt = Instant.parse("2026-12-14T08:30:00Z").toEpochMilli()
        val idleAt = Instant.parse("2026-12-14T08:35:00Z").toEpochMilli()
        val file = Files.createTempDirectory("trigger-anytime-idle").resolve("triggers.json").toFile()
        val store = FileTriggerStore(file)
        store.upsert(editedTrigger(anytimeTask.copy(whenIdle = true), null, "task", "thread", due - 60_000))
        var idle = false
        val dispatched = mutableListOf<Pair<Long, String>>()
        fun engine(store: FileTriggerStore) = PlanRunner(store, {}, isIdle = { idle }) { trigger, window ->
            dispatched += window.dueAtMs to trigger.goal
            store.mark(window.key, TriggerWindowState.Delivered)
        }
        engine(store).fire(due)
        assertTrue(store.windows().isEmpty())
        val original = store.get("task")!!
        assertEquals(due, original.nextAtMs)

        val draft = original.toPlanDraft().copy(content = "new goal")
        assertTrue(store.edit(editedTrigger(draft, original, "unused", "unused", savedAt), original))
        val reopened = FileTriggerStore(file)
        assertEquals(due, reopened.get("task")!!.nextAtMs)
        idle = true
        engine(reopened).fire(idleAt)
        assertEquals(listOf(due to "new goal"), dispatched)
    }

    private val windowedTask = PlanDraft("old goal", repeat = PlanRepeat.Daily, firstAt = "", clock = "08:00", zone = "UTC",
        executionWindow = PlanExecutionWindow.Custom, windowStart = "09:00", windowEnd = "10:00")
    private val anytimeTask = PlanDraft("old goal", repeat = PlanRepeat.Daily, firstAt = "", clock = "08:00", zone = "UTC")

    @Test fun savingAnOpenCalendarEditorKeepsTheChatRescheduleUnlessTheClockWasEdited() {
        val openedAt = Instant.parse("2026-12-14T08:00:00Z").toEpochMilli()
        val movedTo = Instant.parse("2026-12-14T09:00:00Z").toEpochMilli()
        val delayedStart = Instant.parse("2026-12-30T09:00:00Z").toEpochMilli()
        val changedClock = Instant.parse("2026-12-14T11:00:00Z").toEpochMilli()

        for ((clock, expected) in listOf("09:00" to movedTo, "11:00" to changedClock)) {
            val file = Files.createTempDirectory("trigger-calendar-reschedule").resolve("triggers.json").toFile()
            FileTriggerStore(file).upsert(TriggerDefinition(
                "reminder", "chat", "old text", delayedStart, reminderText = "old text",
                calendarTime = "09:00", calendarZone = "UTC",
            ))
            val opened = FileTriggerStore(file).get("reminder")!!
            val draft = opened.toPlanDraft().copy(content = "new text", clock = clock)

            val chatStore = FileTriggerStore(file)
            val current = chatStore.get(opened.id)!!
            chatStore.upsert(current.rescheduledTo(movedTo, chatStore.windows()))

            val savedAt = openedAt + 60_000
            val edited = editedTrigger(draft, opened, "unused", "unused", savedAt)
            assertTrue(FileTriggerStore(file).edit(edited, original = opened))
            val reopened = FileTriggerStore(file)
            val saved = reopened.get(opened.id)!!
            assertEquals(expected, saved.nextAtMs)
            assertEquals(listOf(clock), saved.calendarClocks())
            assertEquals("new text", saved.reminderText)

            var armed: Long? = null
            val delivered = mutableListOf<String?>()
            val engine = PlanRunner(reopened, { armed = it }) { trigger, window ->
                delivered += trigger.reminderText
                reopened.mark(window.key, TriggerWindowState.Delivered)
            }
            engine.rearm(savedAt)
            assertEquals(expected, armed)
            engine.fire(expected - 1)
            assertTrue(delivered.isEmpty())
            engine.fire(expected)
            assertEquals(listOf("new text"), delivered)
            assertEquals(expected + 86_400_000, armed)
        }
    }

    @Test fun savingReminderTextAfterDeliveryKeepsTheAdvancedSchedule() {
        assertReminderEditKeepsCadence(openAfterDelivery = false, saveAfterDelivery = true)
    }

    @Test fun savingReminderTextBeforeDeliveryKeepsTheSchedule() {
        assertReminderEditKeepsCadence(openAfterDelivery = false, saveAfterDelivery = false)
    }

    @Test fun reopeningTheEditorAfterDeliveryKeepsTheAdvancedSchedule() {
        assertReminderEditKeepsCadence(openAfterDelivery = true, saveAfterDelivery = true)
    }

    private fun assertReminderEditKeepsCadence(openAfterDelivery: Boolean, saveAfterDelivery: Boolean) {
        val file = Files.createTempDirectory("trigger-reminder-edit").resolve("triggers.json").toFile()
        val first = 1_800_000_000_123L
        val interval = 120_000L
        val second = first + interval
        val original = editedTrigger(
            PlanDraft("old text", reminder = true, repeat = PlanRepeat.Interval,
                firstAt = Instant.ofEpochMilli(first).toString(), zone = "UTC", intervalMinutes = "2"),
            null, "reminder", "thread", first - 1_000,
        )
        val store = FileTriggerStore(file)
        store.upsert(original)
        var armed: Long? = null
        val delivered = mutableListOf<Pair<Long, String?>>()
        fun engine(store: FileTriggerStore) = PlanRunner(store, { armed = it }) { trigger, window ->
            delivered += window.dueAtMs to trigger.reminderText
            store.mark(window.key, TriggerWindowState.Delivered)
            store.retireDeliveredOneShots()
        }
        val initialEngine = engine(store)
        initialEngine.rearm(first - 1_000)
        assertEquals(first, armed)

        if (openAfterDelivery) initialEngine.fire(first + 1_000)
        val opened = store.get(original.id)!!
        val draft = opened.toPlanDraft().copy(content = "new text")
        if (saveAfterDelivery && !openAfterDelivery) initialEngine.fire(first + 1_000)
        val savedAt = first + if (saveAfterDelivery) 2_000 else -100
        val edited = editedTrigger(draft, opened, "unused", "unused", savedAt)
        val savingStore = FileTriggerStore(file)
        assertTrue(savingStore.edit(edited, original = opened))
        val saved = FileTriggerStore(file).get(original.id)!!
        assertTrue(saved.enabled)
        assertEquals("new text", saved.reminderText)
        assertEquals(if (saveAfterDelivery) second else first, saved.nextAtMs)

        val updatedEngine = engine(savingStore)
        updatedEngine.rearm(savedAt)
        assertEquals(if (saveAfterDelivery) second else first, armed)
        if (!saveAfterDelivery) updatedEngine.fire(first + 1_000)
        assertEquals(second, armed)
        updatedEngine.fire(second + 1_000)
        val firstText = if (saveAfterDelivery) "old text" else "new text"
        assertEquals(listOf(first to firstText, second to "new text"), delivered)
        assertEquals(second + interval, armed)
    }

    @Test fun changingTheReminderScheduleReplacesTheAdvancedTime() {
        val file = Files.createTempDirectory("trigger-reminder-reschedule").resolve("triggers.json").toFile()
        val first = 1_800_000_000_123L
        val opened = TriggerDefinition("reminder", "thread", "text", first, intervalMs = 120_000, reminderText = "text")
        val store = FileTriggerStore(file)
        store.upsert(opened)
        val window = store.claimDue(first + 1_000).single()
        store.mark(window.key, TriggerWindowState.Delivered)
        val newTime = first + 180_000
        val draft = opened.toPlanDraft().copy(firstAt = Instant.ofEpochMilli(newTime).toString())
        for (minutes in listOf("2", "4")) {
            val edited = editedTrigger(draft.copy(intervalMinutes = minutes), opened, "unused", "unused", first + 2_000)
            assertTrue(store.edit(edited, original = opened))
            var armed: Long? = null
            val reopened = FileTriggerStore(file)
            PlanRunner(reopened, { armed = it }) { _, _ -> }.rearm(first + 2_000)
            assertEquals(newTime, armed)
            assertEquals(minutes.toLong() * 60_000, reopened.get(opened.id)!!.intervalMs)
        }
    }

    @Test fun failedSidecarWriteKeepsPreviousScheduleInMemoryAndOnDisk() {
        assertInterruptedEditKeepsPreviousSchedule("triggers.json.conditions.tmp")
    }

    @Test fun failedPrimaryWriteKeepsPreviousScheduleInMemoryAndOnDisk() {
        assertInterruptedEditKeepsPreviousSchedule("triggers.json.tmp")
    }

    private fun assertInterruptedEditKeepsPreviousSchedule(blockedWrite: String) {
        val dir = Files.createTempDirectory("trigger-interrupted-edit").toFile()
        val file = File(dir, "triggers.json")
        val original = TriggerDefinition("multi", "thread", "remind", 1_000,
            calendarTime = "08:00", calendarZone = "UTC", calendarTimes = listOf("08:00", "12:30"))
        val edited = original.copy(nextAtMs = 2_000, calendarTimes = listOf("08:00", "20:00"))
        val store = FileTriggerStore(file)
        store.upsert(original)
        val blocker = File(dir, blockedWrite)
        assertTrue(blocker.mkdir())

        assertThrows(IOException::class.java) { store.edit(edited) }
        assertEquals(original, FileTriggerStore(file).get(original.id))
        assertEquals(original, store.get(original.id))

        assertTrue(blocker.delete())
        assertTrue(store.edit(edited))
        assertEquals(edited, FileTriggerStore(file).get(original.id))
    }

    @Test fun changingOnlyAnAdditionalClockCommitsWithIdenticalPrimaryContents() {
        val file = Files.createTempDirectory("trigger-times").resolve("triggers.json").toFile()
        val store = FileTriggerStore(file)
        val original = TriggerDefinition("multi", "thread", "remind", 1_000,
            calendarTime = "08:00", calendarZone = "UTC", calendarTimes = listOf("08:00", "12:30"))
        store.upsert(original)
        val primary = file.readText()
        val edited = original.copy(calendarTimes = listOf("08:00", "20:00"))

        assertTrue(store.edit(edited))
        assertEquals(primary, file.readText())
        assertEquals(edited, FileTriggerStore(file).get(original.id))
    }

    @Test fun multipleClocksSurviveClaimsAndReopenWithoutChangingLegacySchema() {
        val file = Files.createTempDirectory("trigger-times").resolve("triggers.json").toFile()
        val now = java.time.Instant.parse("2026-11-10T00:00:00Z").toEpochMilli()
        val store = FileTriggerStore(file)
        store.upsert(TriggerDefinition("multi", "thread", "remind", now,
            reminderText = "break", calendarTime = "08:00", calendarZone = "Asia/Shanghai",
            calendarTimes = listOf("08:00", "12:30", "20:00")))
        store.claimDue(now)
        val restored = FileTriggerStore(file)
        assertEquals(listOf("08:00", "12:30", "20:00"), restored.get("multi")!!.calendarClocks())
        assertEquals(java.time.Instant.parse("2026-11-10T04:30:00Z").toEpochMilli(), restored.get("multi")!!.nextAtMs)
        assertEquals(1, restored.windows().size)
        assertEquals(false, file.readText().contains("calendarTimes"))
        assertEquals("08:00", Json.decodeFromString<TriggerSnapshot>(file.readText()).triggers.single().calendarTime)
    }

    @Test fun invalidOrStaleClockExtensionFallsBackToTheLegacyClock() {
        val file = Files.createTempDirectory("trigger-times").resolve("triggers.json").toFile()
        FileTriggerStore(file).upsert(TriggerDefinition("multi", "thread", "check", 1000,
            calendarTime = "08:00", calendarZone = "UTC", calendarTimes = listOf("08:00", "20:00")))
        val sidecar = File(file.parentFile, file.name + ".conditions")
        sidecar.writeText("""{"states":{"multi":{"calendarTimes":["08:00","20:00"]}}}""")
        assertEquals(listOf("08:00", "20:00"), FileTriggerStore(file).get("multi")!!.calendarClocks())
        sidecar.writeText("""{"states":{"multi":{"calendarTimes":["08:00","bad"]}}}""")
        assertEquals(listOf("08:00"), FileTriggerStore(file).get("multi")!!.calendarClocks())
        assertEquals(emptyList<File>(), file.corruptCopies())
        sidecar.writeText("""{"states":{"multi":{"calendarTimes":["09:00","20:00"]}}}""")
        assertEquals(listOf("08:00"), FileTriggerStore(file).get("multi")!!.calendarClocks())
    }

    @Test fun claimAndLedgerSurviveStoreReopen() {
        val file = Files.createTempDirectory("trigger-test").resolve("triggers.json").toFile()
        val first = FileTriggerStore(file)
        first.upsert(TriggerDefinition("hourly", "thread", "check", 1_000, 1_000))
        first.claimDue(3_100)
        val restored = FileTriggerStore(file)
        assertEquals(4_000L, restored.get("hourly")!!.nextAtMs)
        assertEquals(2L, restored.windows().single().missedIntervals)
        assertEquals(TriggerWindowState.Claimed, restored.windows().single().state)
        assertEquals(emptyList<Any>(), restored.claimDue(3_100))
    }

    @Test fun reminderAndCalendarSettingsSurviveStoreReopen() {
        val file = Files.createTempDirectory("trigger-test").resolve("triggers.json").toFile()
        FileTriggerStore(file).upsert(TriggerDefinition("daily", "thread", "remind", 1_000,
            reminderText = "time to drink water", calendarTime = "09:00", calendarZone = "Asia/Shanghai",
            calendarDays = listOf(1, 5)))
        val restored = FileTriggerStore(file).get("daily")!!
        assertEquals("time to drink water", restored.reminderText)
        assertEquals("09:00", restored.calendarTime)
        assertEquals(listOf(1, 5), restored.calendarDays)
    }

    @Test fun conditionStateSurvivesStoreReopen() {
        val file = Files.createTempDirectory("trigger-test").resolve("triggers.json").toFile()
        FileTriggerStore(file).upsert(TriggerDefinition("price", "thread", "tell me", 1_000, conditionGoal = "price drop over 50",
            notifyWhen = ConditionNotify.EachTimeMet, cooldownMs = 60_000, lastValue = "¥680",
            baselineValue = "¥700", baselineAtMs = 10, lastFiredAtMs = 10))
        val restored = FileTriggerStore(file).get("price")!!
        assertEquals(ConditionNotify.EachTimeMet, restored.notifyWhen)
        assertEquals(60_000L, restored.cooldownMs)
        assertEquals("¥680", restored.lastValue)
        assertEquals("¥700", restored.baselineValue)
        assertEquals(10L, restored.baselineAtMs)
        assertEquals(10L, restored.lastFiredAtMs)
    }

    @Test fun preauthorizedCallNumberSurvivesReopenWithoutEnteringTheMainFile() {
        val file = Files.createTempDirectory("trigger-preauth").resolve("triggers.json").toFile()
        FileTriggerStore(file).upsert(TriggerDefinition("call", "thread", "make a call", 1_000, preauthorizedCallNumber = "+12025550123"))

        assertEquals("+12025550123", FileTriggerStore(file).get("call")!!.preauthorizedCallNumber)
        assertEquals(false, file.readText().contains("preauthorized"))
        Json.decodeFromString<TriggerSnapshot>(file.readText())
    }

    @Test fun severalNumbersSurviveReopen() {
        val file = Files.createTempDirectory("trigger-preauth").resolve("triggers.json").toFile()
        FileTriggerStore(file).upsert(TriggerDefinition("call", "thread", "make two calls", 1_000, preauthorizedCallNumber = "+12025550123;+12025550124"))
        assertEquals("+12025550123;+12025550124", FileTriggerStore(file).get("call")!!.preauthorizedCallNumber)
    }

    @Test fun sourceSurvivesStoreReopenWithoutEnteringTheMainFile() {
        val file = Files.createTempDirectory("trigger-source").resolve("triggers.json").toFile()
        val store = FileTriggerStore(file)
        store.upsert(TriggerDefinition("ext", "thread", "check", 1_000, source = TriggerSource.External))
        store.upsert(TriggerDefinition("mine", "thread", "reminder", 2_000, reminderText = "drink water", source = TriggerSource.User))

        val restored = FileTriggerStore(file)
        assertEquals(TriggerSource.External, restored.get("ext")!!.source)
        assertEquals(TriggerSource.User, restored.get("mine")!!.source)

        assertEquals(false, file.readText().contains("source"))
        Json.decodeFromString<TriggerSnapshot>(file.readText())
    }

    @Test fun planFileFromBeforeConditionStateStillLoads() {
        val file = Files.createTempDirectory("trigger-test").resolve("triggers.json").toFile()
        file.writeText("""{"triggers":[{"id":"old","threadId":"thread","goal":"tell me","nextAtMs":1000,"conditionGoal":"raining","lastConditionMet":true}],"windows":[]}""")
        val restored = FileTriggerStore(file).get("old")!!
        assertEquals(true, restored.lastConditionMet)
        assertEquals(ConditionNotify.BecomesMet, restored.notifyWhen)
        assertEquals(null, restored.baselineValue)
        assertEquals(emptyList<File>(), file.corruptCopies())
    }

    @Test fun oldReaderCanStillReadEveryPlanAfterConditionStateIsSaved() {
        val file = Files.createTempDirectory("trigger-test").resolve("triggers.json").toFile()
        val store = FileTriggerStore(file)
        store.upsert(TriggerDefinition("fixed", "thread", "reminder", 1_000, reminderText = "drink water"))
        store.upsert(TriggerDefinition("price", "thread", "tell me", 2_000, conditionGoal = "price drop",
            notifyWhen = ConditionNotify.EachTimeMet, cooldownMs = 60_000, baselineValue = "¥700"))

        val oldSchema = Json.decodeFromString<TriggerSnapshot>(file.readText())
        assertEquals(setOf("fixed", "price"), oldSchema.triggers.map { it.id }.toSet())
        assertEquals(false, file.readText().contains("baselineValue"))
        assertEquals(ConditionNotify.EachTimeMet, FileTriggerStore(file).get("price")!!.notifyWhen)
    }

    @Test fun executionWindowsSurviveEditsAndReopenWithoutChangingLegacySchema() {
        val file = Files.createTempDirectory("trigger-window").resolve("triggers.json").toFile()
        val store = FileTriggerStore(file)
        val original = TriggerDefinition("windowed", "thread", "check", 1_000)
        store.upsert(original)
        val primary = file.readText()
        val edited = original.copy(
            executionWindowZone = "Asia/Shanghai",
            executionWindows = listOf(com.shlok.ezer.core.trigger.ExecutionWindow(22 * 60, 2 * 60)),
        )

        assertTrue(store.edit(edited))
        assertEquals(primary, file.readText())
        assertEquals(edited, FileTriggerStore(file).get(original.id))
        assertEquals(false, file.readText().contains("executionWindow"))
        Json.decodeFromString<TriggerSnapshot>(file.readText())
    }

    @Test fun damagedExecutionWindowExtensionDoesNotDamageMainPlans() {
        val file = Files.createTempDirectory("trigger-window").resolve("triggers.json").toFile()
        FileTriggerStore(file).upsert(TriggerDefinition("windowed", "thread", "check", 1_000))
        val sidecar = File(file.parentFile, file.name + ".conditions")
        sidecar.writeText("""{"states":{"windowed":{"executionWindowZone":"not/a zone","executionWindows":[{"startMinute":1320,"endMinute":120,"days":[]}]}}}""")

        val restored = FileTriggerStore(file).get("windowed")!!
        assertEquals("windowed", restored.id)
        assertTrue(restored.executionWindows.isEmpty())
        assertEquals(emptyList<File>(), file.corruptCopies())
    }

    @Test fun damagedConditionSidecarDoesNotDamageMainPlans() {
        val file = Files.createTempDirectory("trigger-test").resolve("triggers.json").toFile()
        FileTriggerStore(file).upsert(TriggerDefinition("fixed", "thread", "reminder", 1_000, reminderText = "drink water"))
        val sidecar = File(file.parentFile, file.name + ".conditions")
        sidecar.writeText("not json")

        val restored = FileTriggerStore(file)
        assertEquals("fixed", restored.all().single().id)
        assertEquals(1, sidecar.corruptCopies().size)
        assertEquals(emptyList<File>(), file.corruptCopies())
    }
    @Test fun miniAppFeedFieldsRoundTripThroughTheSidecarOnly() {
        val file = Files.createTempDirectory("trigger-miniapp").resolve("triggers.json").toFile()
        val plan = TriggerDefinition("feed-1", "conv", "look at the current price", 1_000, intervalMs = 3_600_000,
            source = TriggerSource.User, miniappId = "price-8c21", miniappFeed = "daily")
        FileTriggerStore(file).upsert(plan)

        assertEquals(plan, FileTriggerStore(file).get("feed-1"))
        assertEquals(false, file.readText().contains("miniapp"))
        assertEquals(null, Json.decodeFromString<TriggerSnapshot>(file.readText()).triggers.single().miniappId)
    }

    @Test fun plansWrittenBeforeMiniAppsStillLoad() {
        val file = Files.createTempDirectory("trigger-old").resolve("triggers.json").toFile()
        val old = TriggerDefinition("plain", "conv", "reminder", 1_000, reminderText = "drink water")
        file.writeText(Json.encodeToString(TriggerSnapshot.serializer(), TriggerSnapshot(listOf(old), emptyList())))
        File(file.parentFile, file.name + ".conditions").writeText("""{"states":{"plain":{"source":"User"}}}""")

        val restored = FileTriggerStore(file).get("plain")!!
        assertEquals(old.copy(source = TriggerSource.User), restored)
        assertEquals(null, restored.miniappId)
        assertEquals(null, restored.miniappFeed)
    }

    @Test fun channelOriginRoundTripsThroughTheSidecarOnly() {
        val file = Files.createTempDirectory("trigger-channel").resolve("triggers.json").toFile()
        val plan = TriggerDefinition("ch-1", "telegram-t", "report the weather every morning", 1_000, intervalMs = 86_400_000,
            channelPeer = com.shlok.ezer.core.run.ChannelPeer("telegram", "42", "telegram-t"))
        FileTriggerStore(file).upsert(plan)

        assertEquals(plan, FileTriggerStore(file).get("ch-1"))
        assertEquals(false, file.readText().contains("telegram\""))
        assertEquals(null, Json.decodeFromString<TriggerSnapshot>(file.readText()).triggers.single().channelPeer)
    }

    @Test fun aPlanMadeInAGroupKeepsWhoItIsForButNotTheMessageItWasMadeFrom() {
        val file = Files.createTempDirectory("trigger-channel-reply").resolve("triggers.json").toFile()
        val peer = com.shlok.ezer.core.run.ChannelPeer("slack", "U1", "slack-group_C1_U1", group = "C1", replyReference = "123.1")
        val plan = TriggerDefinition("ch-2", peer.threadId, "report the weather every morning", 1_000, intervalMs = 86_400_000, channelPeer = peer)
        val store = FileTriggerStore(file)
        store.upsert(plan)
        assertEquals(peer.withoutReplyReference(), store.get("ch-2")!!.channelPeer)
        assertTrue(store.edit(plan.copy(goal = "report weather and air every morning")))
        assertEquals(peer.withoutReplyReference(), FileTriggerStore(file).get("ch-2")!!.channelPeer)
    }
}
