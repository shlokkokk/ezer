package com.shlok.ezer.task

import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerWindowState
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** What cannot be read is kept and never costs the other plans. */
class UnreadablePlanTest {
    private val file = Files.createTempDirectory("trigger-unreadable").resolve("triggers.json").toFile()
    private val sidecar = File(file.parentFile, file.name + ".conditions")
    private val good = """{"id":"good","threadId":"t","goal":"g","nextAtMs":1000,"intervalMs":60000}"""
    private val blank = """{"id":"bad","threadId":"t","goal":" ","nextAtMs":1000}"""
    private fun write(vararg plans: String, windows: String = "") = file.writeText("""{"triggers":[${plans.joinToString(",")}],"windows":[$windows]}""")
    private fun ids() = FileTriggerStore(file).all().map { it.id }

    @Test fun oneInvalidPlanCostsNoOtherPlanAndIsNeverDropped() {
        for (bad in listOf(blank, blank.replace("1000", "-5"), blank.replace("\" \"", "\"g\",\"newField\":1"), "\"text\"", "{}")) {
            sidecar.delete()
            write(bad, good)
            val store = FileTriggerStore(file)
            assertEquals(listOf("good"), store.all().map { it.id })
            assertEquals(1, store.claimDue(1_000).size)
            repeat(2) { FileTriggerStore(file).upsert(TriggerDefinition("n$it", "t", "g", 5_000)) }
            assertEquals(listOf("good", "n0", "n1"), ids())
            assertTrue("kept as it was", Json.parseToJsonElement(bad).toString() in sidecar.readText())
            assertEquals("older versions can read the main file", 3, Json.decodeFromString<TriggerSnapshot>(file.readText()).triggers.size)
        }
    }

    @Test fun aKeptPlanComesBackWithAllItsSettingsOnceItCanBeRead() {
        write(blank, good)
        sidecar.writeText("""{"states":{"bad":{"people":[{"name":"Max"}],"sendsAllowed":true}}}""")
        FileTriggerStore(file).claimDue(1_000)
        sidecar.writeText(sidecar.readText().replace("\"goal\":\" \"", "\"goal\":\"again\""))
        val back = FileTriggerStore(file).get("bad")!!
        assertEquals(Triple("again", listOf(Person("Max")), true), Triple(back.goal, back.people, back.sendsAllowed))
        FileTriggerStore(file).upsert(back.copy(goal = "saved"))
        assertEquals(listOf("good", "bad"), ids())
        assertEquals("saved", FileTriggerStore(file).get("bad")!!.goal)
        FileTriggerStore(file).remove("bad")
        assertEquals(listOf("good"), ids())
    }

    @Test fun aKeptPlanCanBeRemovedAndSurvivesAFailedWrite() {
        write(blank, good)
        val store = FileTriggerStore(file)
        val blocker = File(file.parentFile, "triggers.json.tmp").also { it.mkdir() }
        assertThrows(IOException::class.java) { store.remove("bad") }
        assertEquals(listOf("good"), ids())
        blocker.delete()
        store.claimDue(1_000)
        assertTrue("\"bad\"" in sidecar.readText())
        store.remove("bad")
        FileTriggerStore(file).upsert(TriggerDefinition("n", "t", "g", 5_000))
        assertFalse("\"bad\"" in sidecar.readText() + file.readText())
    }

    @Test fun unreadableSettingsOfOnePlanCostNoOtherPlanItsSettings() {
        write(blank.replace("\" \"", "\"g\""), good)
        sidecar.writeText("""{"states":{"bad":{"source":"Newer"},"good":{"people":[{"name":"Max"}]}}}""")
        val store = FileTriggerStore(file)
        assertEquals(listOf("good"), store.all().map { it.id })
        assertEquals(listOf(Person("Max")), store.get("good")!!.people)
        store.claimDue(1_000)
        FileTriggerStore(file).claimDue(100_000)
        assertTrue("\"Newer\"" in sidecar.readText())
        assertEquals(listOf("good"), ids())
    }

    @Test fun anUnreadableOccurrenceCountsAsUsedSoItIsNotRunAgain() {
        write(good, windows = """{"triggerId":"good","dueAtMs":1000,"claimedAtMs":1000,"state":"Newer"}""")
        val store = FileTriggerStore(file)
        assertTrue(store.claimDue(1_000).isEmpty())
        assertEquals(TriggerWindowState.Unknown, store.windows().single().state)
    }

    @Test fun aFileThatCannotBeReadAtAllIsCopiedOnceTogetherWithItsSettings() {
        file.writeText("not json")
        sidecar.writeText("""{"states":{"p":{"people":[{"name":"Max"}]}}}""")
        repeat(3) { assertTrue(ids().isEmpty()) }
        FileTriggerStore(file).upsert(TriggerDefinition("n", "t", "g", 5_000))
        assertEquals("not json", file.corruptCopies().single().readText())
        assertTrue("Max" in sidecar.corruptCopies().single().readText())
        assertEquals(listOf("n"), ids())
    }
}
