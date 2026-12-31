package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.ConditionNotify
import com.shlok.ezer.core.trigger.ExecutionWindow
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerSource
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedPlansTest {
    private val oldFile = """{"triggers":[{"id":"t1","threadId":"th","goal":"Check the weather","nextAtMs":1000,"intervalMs":60000}],"windows":[{"triggerId":"t1","dueAtMs":1000,"claimedAtMs":1000,"state":"Delivered"}]}"""

    @Test fun theOldestFileIsReadAndWrittenAgainWithoutNewFields() {
        val read = readSavedPlans(oldFile)!!
        assertTrue(read.unread.isEmpty())
        assertEquals(TriggerDefinition("t1", "th", "Check the weather", 1_000, 60_000), read.snapshot.triggers.single())
        assertEquals(oldFile, writeSavedPlans(PlanBook(read.snapshot).snapshot()))
        assertEquals("09:00", readSavedPlans("""{"triggers":[{"id":"a","threadId":"b","goal":"c","nextAtMs":1,"enabled":true,"calendarTime":"09:00","calendarZone":"UTC"}],"windows":[]}""")!!.snapshot.triggers.single().calendarTime)
    }

    @Test fun oneBrokenPlanDoesNotTakeTheOthersAlongAndIsHandedBack() {
        val blank = """{"id":"x","threadId":"th","goal":" ","nextAtMs":1000}"""
        val negative = """{"id":"y","threadId":"th","goal":"g","nextAtMs":-1}"""
        val newer = """{"id":"z","threadId":"th","goal":"g","nextAtMs":1,"onlyTo":"somebody"}"""
        val read = readSavedPlans(oldFile.replace("[{\"id\":\"t1\"", "[$blank,$negative,7,$newer,{\"id\":\"t1\""))!!
        assertEquals("t1", read.snapshot.triggers.single().id)
        assertEquals("a plan with a rule this version does not know is not run", listOf(blank, negative, "7", newer), read.unread)
    }

    @Test fun aRunInUnknownWordsNeverRunsAgain() {
        val read = readSavedPlans("""{"triggers":[{"id":"a","threadId":"b","goal":"c","nextAtMs":5}],"windows":[{"triggerId":"a","dueAtMs":5,"claimedAtMs":6,"state":"Paid"},{"dueAtMs":5}]}""")!!
        assertEquals(TriggerWindow("a", 5, 6, state = TriggerWindowState.Unknown), read.snapshot.windows.single())
        assertTrue(PlanBook(read.snapshot).claimDue(10).isEmpty())
        assertEquals(listOf("""{"dueAtMs":5}"""), read.unread)
    }

    @Test fun whatIsNoPlanFileIsNull() = listOf("", "{", "[]", "{\"triggers\":[]}", "{\"triggers\":{},\"windows\":[]}").forEach { assertNull(it, readSavedPlans(it)) }

    @Test fun savedNamesDoNotChange() {
        fun names(d: kotlinx.serialization.descriptors.SerialDescriptor) = d.elementNames.joinToString(",")
        assertEquals("id,threadId,goal,nextAtMs,intervalMs,conditionGoal,enabled,idleOnly,lastConditionMet,reminderText,calendarTime,calendarZone,calendarDays,notifyWhen,cooldownMs,lastValue," +
            "baselineValue,baselineAtMs,lastFiredAtMs,calendarTimes,source,preauthorizedCallNumber,executionWindowZone,executionWindows,miniappId,miniappFeed,channelPeer,people,openPeople,sendsAllowed",
            names(TriggerDefinition.serializer().descriptor))
        assertEquals("triggerId,dueAtMs,claimedAtMs,missedIntervals,state,reason", names(TriggerWindow.serializer().descriptor))
        assertEquals("triggers,windows", names(TriggerSnapshot.serializer().descriptor))
        assertEquals("startMinute,endMinute,days", names(ExecutionWindow.serializer().descriptor))
        assertEquals("Claimed,Dispatched,ActionDispatched,Delivered,Skipped,Failed,Unknown", TriggerWindowState.entries.joinToString(","))
        assertEquals("User,Model,External", TriggerSource.entries.joinToString(",")); assertEquals("BecomesMet,EachTimeMet", ConditionNotify.entries.joinToString(","))
        assertEquals("a:5", TriggerWindow("a", 5, 6).key)
        assertFalse(writeSavedPlans(TriggerSnapshot(listOf(TriggerDefinition("a", "b", "c", 1)), listOf(TriggerWindow("a", 5, 6)))).contains("key"))
    }

    @Test fun everyStateSurvivesARestartWithTheSameDecisions() {
        val some = PlanSamples(66)
        repeat(500) {
            val at = some.moment(); val plan = some.plan("p", at)
            val book = PlanBook(TriggerSnapshot(listOf(plan), some.slots(plan, at)))
            val again = PlanBook(readSavedPlans(writeSavedPlans(book.snapshot()))!!.snapshot)
            assertEquals(book.snapshot(), again.snapshot())
            assertEquals(book.claimDue(at), again.claimDue(at)); assertEquals(book.undoFutureRuns(at - 1_000_000), again.undoFutureRuns(at - 1_000_000))
            assertEquals(Json.encodeToString(TriggerSnapshot.serializer(), book.snapshot()), writeSavedPlans(again.snapshot()))
        }
    }

    /** The plan type itself refuses such a zone, so the entry can only be kept as text. */
    @Test fun aPlanWhoseWindowZoneIsUnknownIsKeptAsText() {
        fun entry(id: String, zone: String) = """{"id":"$id","threadId":"b","goal":"c","nextAtMs":1,"enabled":true,"executionWindowZone":"$zone","executionWindows":[{"startMinute":60,"endMinute":120}]}"""
        val saved = readSavedPlans("""{"triggers":[${entry("odd", "Mars/Base")},${entry("fine", "UTC")}],"windows":[]}""")!!
        assertEquals(listOf("fine"), saved.snapshot.triggers.map { it.id })
        assertEquals(listOf(entry("odd", "Mars/Base")), saved.unread)
    }
}
