package com.shlok.ezer.memory.ui

import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.core.engine.memory.MemoryKind
import com.shlok.ezer.core.engine.memory.MemorySource
import com.shlok.ezer.task.memoryStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime
import java.time.ZoneId
import com.shlok.ezer.chat.ui.draft
import com.shlok.ezer.settings.ui.models.edit

@OptIn(ExperimentalCoroutinesApi::class)
class MemoryViewModelTest {
    @get:Rule val texts = EnglishStrings()

    @get:Rule val tmp = TemporaryFolder()
    private val said = MemorySource("user_said", "no cilantro on any takeout from now on", "c1", LocalDateTime.of(2025, 10, 23, 12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
    private val store = memoryStore().apply {
        add(MemoryKind.fact, "user lives in Zhangjiang", listOf("house"), MemorySource("manual", atMs = 1)).getOrThrow()
        add(MemoryKind.preference, "user orders takeout without cilantro", listOf("takeout"), said).getOrThrow()
        add(MemoryKind.preference, "user drinks coffee without sugar", listOf("coffee"), said).getOrThrow()
        add(MemoryKind.procedure, "compare prices before ordering takeout", listOf("takeout"), said).getOrThrow()
    }
    private val broken = MutableStateFlow<String?>(null)

    private fun TestScope.vm(): MemoryViewModel {
        return MemoryViewModel(store, null, backgroundScope, broken).also { runCurrent() }
    }

    @Test fun inferredMemoryShowsItWasEzersConclusion() = runTest {
        store.add(MemoryKind.fact, "user is often around Zhangjiang Road", emptyList(), said.copy(type = com.shlok.ezer.core.engine.memory.MemoryContext.INFERRED, quote = "summarize a few points yourself and save them to memory")).getOrThrow()
        val vm = vm()
        assertEquals("Ezer's conclusion on Oct 23, at your request: “summarize a few points yourself and save them to memory”", vm.ui.value.rows.first { it.content == "user is often around Zhangjiang Road" }.source)
    }

    @Test fun memoriesListAllKindsWithKind() = runTest {
        val vm = vm()
        assertEquals(
            setOf("user lives in Zhangjiang", "user orders takeout without cilantro", "user drinks coffee without sugar", "compare prices before ordering takeout"),
            vm.ui.value.rows.map { it.content }.toSet(),
        )
        assertEquals(MemoryKind.fact, vm.ui.value.rows.first { it.content == "user lives in Zhangjiang" }.kind)
        assertEquals("Written by you", vm.ui.value.rows.first { it.content == "user lives in Zhangjiang" }.source)
        assertEquals("You said on Oct 23: “no cilantro on any takeout from now on”", vm.ui.value.rows.first { it.kind == MemoryKind.preference }.source)
    }

    
    @Test fun proceduresAreListedWithoutApproval() = runTest {
        val vm = vm()
        runCurrent()
        assertEquals(MemoryKind.procedure, vm.ui.value.rows.single { it.content == "compare prices before ordering takeout" }.kind)
    }

    @Test fun searchUsesIndex() = runTest {
        val vm = vm()
        vm.search("coffee"); runCurrent()
        assertEquals(listOf("user drinks coffee without sugar"), vm.ui.value.rows.map { it.content })
        vm.search(""); runCurrent()
        assertEquals(4, vm.ui.value.rows.size)
    }

    @Test fun searchListsEveryMemoryContainingTheWord() = runTest {
        store.add(MemoryKind.fact, "user lives in Shanghai", listOf("house"), MemorySource("manual", atMs = 1)).getOrThrow()
        store.add(MemoryKind.preference, "user likes Shanghai food", listOf("taste"), MemorySource("manual", atMs = 1)).getOrThrow()
        val vm = vm()
        vm.search("Shanghai"); runCurrent()
        assertEquals(setOf("user lives in Shanghai", "user likes Shanghai food"), vm.ui.value.rows.map { it.content }.toSet())
    }

    @Test fun editPersists() = runTest {
        val vm = vm()
        val id = vm.ui.value.rows.first { it.kind == MemoryKind.fact }.id
        assertEquals(null, vm.save(id, MemoryKind.fact, "user lives in Zhangjiang Hi-Tech", listOf("house", "home address"))); runCurrent()
        val row = vm.ui.value.rows.first { it.id == id }
        assertEquals("user lives in Zhangjiang Hi-Tech", row.content)
        assertEquals(listOf("house", "home address"), row.keywords)
        assertEquals("user lives in Zhangjiang", row.replaces)
        vm.setPinned(id, true); runCurrent()
        assertTrue(vm.ui.value.rows.first { it.id == id }.pinned)
        vm.delete(id); runCurrent()
        assertTrue(vm.ui.value.rows.none { it.id == id })
    }

    @Test fun saveReturnsReasonInsteadOfPoppingMessage() = runTest {
        val vm = vm()
        assertEquals("A memory must be 1 to 200 characters", vm.save(null, MemoryKind.fact, "j".repeat(201), emptyList()))
        assertEquals("A memory must be 1 to 200 characters", vm.save(null, MemoryKind.fact, "   ", emptyList()))
        assertEquals(null, vm.ui.value.message)
        assertEquals(4, vm.ui.value.rows.size)
        val id = vm.ui.value.rows.first { it.kind == MemoryKind.fact }.id
        assertEquals("A memory must be 1 to 200 characters", vm.save(id, MemoryKind.fact, "   ", emptyList()))
        assertEquals("user lives in Zhangjiang", store.items.value.first { it.id == id }.content)
        assertEquals(null, vm.ui.value.message)
        assertEquals(null, vm.save(null, MemoryKind.fact, "my home Wi-Fi the password is P@ssw0rd!", emptyList()))
        assertEquals(null, vm.save(null, MemoryKind.fact, "user's friend is called Max", listOf("Max")))
        assertEquals(null, vm.save(id, MemoryKind.fact, "user lives in Zhangjiang Hi-Tech", listOf("house")))
        runCurrent()
        assertEquals(6, vm.ui.value.rows.size)
        assertEquals("Written by you", vm.ui.value.rows.first { it.content == "user's friend is called Max" }.source)
        assertEquals("user lives in Zhangjiang Hi-Tech", vm.ui.value.rows.first { it.id == id }.content)
        assertEquals(null, vm.ui.value.message)
    }

    @Test fun brokenNoticeShown() = runTest {
        val vm = vm()
        broken.value = "memory.bin.broken-20261023120000"; runCurrent()
        assertEquals("memory.bin.broken-20261023120000", vm.ui.value.brokenNotice)
    }

    private fun skillMd(name: String, body: String) = "---\nname: $name\ndisplay: tidy meeting notes\ndescription: turn the meeting notes into decisions and to-dos\n---\n$body"
    private fun fullMd(name: String, steps: String) = skillMd(name, "## Entry point\nopen a meeting note\n## Steps\n$steps\n## Common pitfalls\nmissed decisions\n## What counts as done (evidence)\nthe notes include decisions and to-dos\n## When to stop and hand over to the user\nwhen sign-in is needed")

    private fun TestScope.skillsVm(skills: com.shlok.ezer.task.MapSkills, builtin: Set<String> = emptySet()): MemoryViewModel =
        MemoryViewModel(store, skills, backgroundScope, builtinSkillNames = builtin)
            .also { runCurrent() }

    @Test fun restoreSuspended() = runTest {
        val s = com.shlok.ezer.core.engine.skills.PersonalSkill("meeting-notes", skillMd("meeting-notes", "## Steps\n1. tap search"), com.shlok.ezer.core.engine.skills.SkillStatus.suspended, "r0", null, 0, listOf("failed", "verified", "unverified"))
        val skills = com.shlok.ezer.task.MapSkills(s)
        val vm = skillsVm(skills)
        val row = vm.ui.value.skills.installed.single()
        assertTrue(row.suspended)
        assertEquals(listOf("Didn’t work out", "Check passed", "Couldn’t verify"), row.recent)
        vm.restoreSkill("meeting-notes"); runCurrent()
        assertEquals(com.shlok.ezer.core.engine.skills.SkillStatus.active, skills.get("meeting-notes")!!.status)
        assertTrue(skills.get("meeting-notes")!!.outcomes.isEmpty())
        assertTrue(!vm.ui.value.skills.installed.single().suspended)
        vm.suspendSkill("meeting-notes"); runCurrent()
        assertTrue(vm.ui.value.skills.installed.single().suspended)
        vm.deleteSkill("meeting-notes"); runCurrent()
        assertTrue(vm.ui.value.skills.installed.isEmpty())
    }

    @Test fun editInstalledSkillKeepsSourceStatusAndOutcomes() = runTest {
        val s = com.shlok.ezer.core.engine.skills.PersonalSkill("meeting-notes", fullMd("meeting-notes", "1. use `phone_tap` tap search"),
            com.shlok.ezer.core.engine.skills.SkillStatus.active, null, null, 7, listOf("verified"), source = com.shlok.ezer.core.engine.skills.PersonalSkill.SOURCE_USER)
        val skills = com.shlok.ezer.task.MapSkills(s)
        val vm = skillsVm(skills)
        assertTrue(vm.editSkill("meeting-notes", skillMd("meeting-notes", "## Steps\n1. tap the search box"))!!.contains("five sections"))
        assertEquals(s, skills.get("meeting-notes"))
        assertEquals(null, vm.editSkill("meeting-notes", fullMd("renamed", "1. use `phone_tap` tap the search box\n2. confirm the date first"))); runCurrent()
        val got = skills.get("meeting-notes")!!
        assertTrue(got.markdown.startsWith("---\nname: meeting-notes\n"))
        assertTrue(got.markdown.contains("confirm the date first"))
        assertEquals(listOf(s.status, s.source, s.outcomes, s.createdAt), listOf(got.status, got.source, got.outcomes, got.createdAt))
    }
}
