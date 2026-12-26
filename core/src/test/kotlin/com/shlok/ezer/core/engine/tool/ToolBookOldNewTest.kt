package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.assembly.toolDispatcher
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.allCapabilitiesDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The list the model gets, letter by letter as before: a changed one would cost the model service's cache on every turn. */
class ToolBookOldNewTest {
    private val screens = setOf("phone", "web")

    private fun ToolDispatcher.asBook(): ToolBook {
        val tools = definitions().map { ContractTool(declared(it.name)!!, ctx) }
        val hidden = tools.filter { t -> t.name !in offeredNow().map(ToolSpec::name) }.mapNotNull { it.capability }.toSet() + tools.filter { it.door != Door.Inside }.mapNotNull { it.capability }
        val shelves = tools.mapNotNull { it.capability }.distinct().map { id -> ToolShelf(id, id in hidden, id in screens) { tools.filter { it.capability == id } } }
        return ToolBook(tools.filter { it.capability == null }, shelves) { error(it) }
    }

    private fun runs() = listOf(allCapabilitiesDispatcher(), toolDispatcher(FakeScreen())) +
        listOf(RunProvenance(), RunProvenance(RunOrigin.Trigger, Attendance.Unattended), RunProvenance(RunOrigin.Child, ownerParent = true)).flatMap { p ->
            listOf(false, true).map { readOnly -> toolDispatcher(FakeScreen(), runSpec = RunSpec(RunId("r"), "g", "t", provenance = p, readOnly = readOnly)) }
        }

    @Test fun `closed, open and whole lists are the same`() {
        for (old in runs()) {
            val new = old.asBook()
            val extra = listOf(ToolBook.spec("do_steps", ToolSheet("x")))
            assertEquals(old.offeredNow(all = true), new.offered(all = true))
            assertEquals(old.offeredNow(), new.offered())
            assertEquals(old.offeredNow(extra), new.offered(extra))
            for (group in new.tools().mapNotNull { it.capability }.distinct()) {
                assertEquals(group, old.expand(group), new.open(group))
                assertEquals(group, old.offeredNow(extra), new.offered(extra))
                assertEquals(old.expanded, new.expanded)
            }
            // Before, steps could also name tools that this task does not have.
            val here = old.definitions().map { it.name }
            assertEquals(old.batchable().filter(here::contains), new.batchable())
        }
    }

    /** What a read-only, helper or unattended run does not get, compared with the whole set. */
    @Test fun `a run is given the same general tools`() {
        val whole = allCapabilitiesDispatcher().let { d -> d.definitions().map { ContractTool(d.declared(it.name)!!, d.ctx) } }.filter { it.capability == null }
        val here = toolDispatcher(FakeScreen()).definitions().map { it.name }.toSet()
        for (origin in RunOrigin.entries) for (attendance in Attendance.entries) for (readOnly in listOf(false, true)) {
            val run = RunProvenance(origin, attendance, ownerParent = true)
            val old = toolDispatcher(FakeScreen(), runSpec = RunSpec(RunId("r"), "g", "t", provenance = run, readOnly = readOnly))
                .let { d -> d.definitions().map { d.declared(it.name)!! }.filter { it.capability == null }.map { it.name }.toSet() }
            val filter = RunFilter(run, readOnly)
            val new = whole.filter { it.name in here && filter.general(it) }.map { it.name }.toSet()
            assertTrue("$run readOnly=$readOnly gives more: ${new - old}", old.containsAll(new))
            assertEquals("$run readOnly=$readOnly", if (readOnly) SAVES_AS_READ intersect old else emptySet<String>(), old - new)
        }
    }

    private companion object {
        /** They call themselves a read and save something all the same, so a read-only task no longer gets them. */
        val SAVES_AS_READ = setOf("memory_save", "profile_edit", "memory_edit")
    }
}
