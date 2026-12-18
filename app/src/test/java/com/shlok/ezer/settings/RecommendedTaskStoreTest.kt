package com.shlok.ezer.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecommendedTaskStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private var nextId = 0
    private fun store(name: String = "recommended-tasks.json") =
        RecommendedTaskStore(File(tmp.root, name)) { "id-${nextId++}" }

    @Test fun seedsOnceAndKeepsEditsAcrossReload() {
        val file = File(tmp.root, "recommended-tasks.json")
        val first = RecommendedTaskStore(file) { "id-${nextId++}" }
        first.ensureLoaded { listOf("summarize group messages" to "open the chat app, summarize today's messages.", "  " to " ") }
        assertEquals(listOf("summarize group messages"), first.tasks.value.map { it.title })
        assertNull(first.update("id-0", "summary", "open the chat app, summarize today's messages.\nlist the ones to reply to."))
        assertNull(first.add("another one", "another prompt"))
        assertNull(first.delete("id-0"))

        val second = RecommendedTaskStore(file) { "new one" }
        second.ensureLoaded { listOf("should not come back" to "should not come back") }
        assertEquals(listOf("another one" to "another prompt"), second.tasks.value.map { it.title to it.prompt })
        assertFalse(file.readText().contains("should not come back"))
        assertFalse(File(tmp.root, "recommended-tasks.json.tmp").exists())
    }

    @Test fun reorderedTasksPersistAndStaleOrdersCannotLoseTasks() {
        val tasks = store()
        tasks.ensureLoaded { listOf("one" to "prompt one", "two" to "prompt two", "three" to "prompt three") }
        val original = tasks.tasks.value
        val order = original.map { it.id }.reversed()
        assertNull(tasks.reorder(order))
        val reloaded = store()
        reloaded.ensureLoaded { emptyList() }
        assertEquals(order, reloaded.tasks.value.map { it.id })
        assertEquals(RecommendedTaskError.SaveFailed, tasks.reorder(order.dropLast(1)))
        assertEquals(RecommendedTaskError.SaveFailed, tasks.reorder(listOf(order[0], order[0], order[1])))
        assertEquals(order, tasks.tasks.value.map { it.id })
        val file = File(tmp.root, "recommended-tasks.json")
        assertTrue(file.delete())
        assertTrue(file.mkdir())
        assertEquals(RecommendedTaskError.SaveFailed, tasks.reorder(original.map { it.id }))
        assertEquals(order, tasks.tasks.value.map { it.id })
    }

    @Test fun emptyListStaysEmpty() {
        val file = File(tmp.root, "recommended-tasks.json")
        val first = RecommendedTaskStore(file) { "id" }
        first.ensureLoaded { listOf("default" to "default prompt") }
        assertNull(first.delete("id"))
        assertEquals("[]", file.readText())

        val second = RecommendedTaskStore(file) { "new one" }
        second.ensureLoaded { listOf("default" to "default prompt") }
        assertTrue(second.tasks.value.isEmpty())
        assertFalse(second.unreadable.value)
    }

    @Test fun trimsEndsButKeepsInternalSpacingAndDuplicateTitles() {
        val tasks = store()
        tasks.ensureLoaded { emptyList() }
        assertNull(tasks.add("  summary  ", "  first part\n\nsecond part  "))
        assertNull(tasks.add("summary", "another segment"))
        assertEquals(listOf("summary" to "first part\n\nsecond part", "summary" to "another segment"), tasks.tasks.value.map { it.title to it.prompt })
        val reloaded = RecommendedTaskStore(File(tmp.root, "recommended-tasks.json")) { "new one" }
        reloaded.ensureLoaded { emptyList() }
        assertEquals(tasks.tasks.value, reloaded.tasks.value)
    }

    @Test fun rejectsBlankAndOverlongTextWithoutWriting() {
        val tasks = store()
        tasks.ensureLoaded { emptyList() }
        assertEquals(RecommendedTaskError.BlankTitle, tasks.add("  ", "prompt"))
        assertEquals(RecommendedTaskError.BlankPrompt, tasks.add("title", " \n "))
        assertEquals(RecommendedTaskError.TooLong, tasks.add("h".repeat(RecommendedTaskStore.TITLE_MAX + 1), "prompt"))
        assertEquals(RecommendedTaskError.TooLong, tasks.add("😀".repeat(RecommendedTaskStore.TITLE_MAX + 1), "prompt"))
        assertNull(tasks.add("😀".repeat(RecommendedTaskStore.TITLE_MAX), "short"))
        assertEquals(RecommendedTaskError.TooLong, tasks.update("id-0", "title", "j".repeat(RecommendedTaskStore.PROMPT_MAX + 1)))
        assertEquals("short", tasks.tasks.value.single().prompt)
    }

    @Test fun stopsAtTheTaskLimit() {
        val tasks = store()
        tasks.ensureLoaded { emptyList() }
        repeat(RecommendedTaskStore.MAX_TASKS) { assertNull(tasks.add("title $it", "prompt $it")) }
        assertEquals(RecommendedTaskError.TooMany, tasks.add("one more", "one more"))
        assertEquals(RecommendedTaskStore.MAX_TASKS, tasks.tasks.value.size)
    }

    @Test fun corruptFileIsKeptUntilTheUserDiscardsIt() {
        val file = File(tmp.root, "recommended-tasks.json")
        file.writeText("{not a list")
        val tasks = RecommendedTaskStore(file) { "id" }
        tasks.ensureLoaded { listOf("default" to "default prompt") }
        assertTrue(tasks.unreadable.value)
        assertTrue(tasks.tasks.value.isEmpty())
        assertEquals(RecommendedTaskError.Unreadable, tasks.add("new one", "new prompt"))
        assertEquals("{not a list", file.readText())

        assertNull(tasks.discardUnreadable())
        assertFalse(tasks.unreadable.value)
        assertEquals("[]", file.readText())
        val reloaded = RecommendedTaskStore(file) { "new one" }
        reloaded.ensureLoaded { listOf("default" to "default prompt") }
        assertTrue(reloaded.tasks.value.isEmpty())
    }

    @Test fun failedSaveLeavesThePreviousListUntouched() {
        val file = File(tmp.root, "recommended-tasks.json")
        val tasks = RecommendedTaskStore(file) { "id-${nextId++}" }
        tasks.ensureLoaded { listOf("originally" to "the original prompt") }
        assertTrue(file.delete())
        assertTrue(file.mkdir())
        assertEquals(RecommendedTaskError.SaveFailed, tasks.add("new one", "new prompt"))
        assertEquals(listOf("originally"), tasks.tasks.value.map { it.title })
    }
    @Test fun retiredSeedIsRemovedOnlyWhenUntouched() {
        val file = File(tmp.root, "recommended-tasks.json")
        file.writeText(
            """[{"id":"a","title":"tidy PDF digest","prompt":"take what was sent PDF turn it into a summary"},""" +
                """{"id":"b","title":"set a few alarms","prompt":"book tomorrow morning for me 9:40, 9:50, 10:00 alarm"},""" +
                """{"id":"c","title":"my own task","prompt":"take what was sent PDF turn it into a summary"}]""",
        )
        val retired = listOf("tidy PDF digest" to "take what was sent PDF turn it into a summary")
        val tasks = RecommendedTaskStore(file)
        tasks.ensureLoaded(seed = { emptyList() }, retired = { retired })
        assertEquals(listOf("set a few alarms", "my own task"), tasks.tasks.value.map { it.title })
        assertNull(tasks.add("new one", "new prompt"))
        val reopened = RecommendedTaskStore(file)
        reopened.ensureLoaded(seed = { emptyList() }, retired = { retired })
        assertEquals(listOf("set a few alarms", "my own task", "new one"), reopened.tasks.value.map { it.title })
    }

    @Test fun legacyMarkersStayLiteralAndFillInOptInSurvivesReloadAndEdit() {
        val file = File(tmp.root, "tasks.json")
        file.writeText("""[{"id":"old","title":"old task","prompt":"keep{{as is}}"}]""")
        val tasks = RecommendedTaskStore(file)
        tasks.ensureLoaded { emptyList() }
        assertFalse(tasks.tasks.value.single().fillIn)
        assertNull(tasks.add("sort requirements", "view{{contact}}", fillIn = true))
        val id = tasks.tasks.value.last().id
        assertNull(tasks.update(id, "sort new requirements", "view{{contact}} recent messages"))
        val reopened = RecommendedTaskStore(file).also { it.ensureLoaded { emptyList() } }
        assertFalse(reopened.tasks.value.first().fillIn)
        assertTrue(reopened.tasks.value.last().fillIn)
        assertEquals(tasks.tasks.value, reopened.tasks.value)
        assertNull(reopened.update(id, "ordinary task", "view{{contact}}", fillIn = false))
        assertFalse(reopened.tasks.value.last().fillIn)
    }

    @Test fun tooManyFieldsDoNotOverwriteStoredTasks() {
        val tasks = store()
        tasks.ensureLoaded { emptyList() }
        assertNull(tasks.add("existing", "{{contact}}", fillIn = true))
        val before = tasks.tasks.value
        val prompt = (1..TaskTemplate.MAX_FIELDS + 1).joinToString { "{{field $it}}" }
        assertEquals(RecommendedTaskError.TooManyFields, tasks.add("Added", prompt, fillIn = true))
        assertEquals(RecommendedTaskError.TooManyFields, tasks.update(before.single().id, "change", prompt))
        assertEquals(before, tasks.tasks.value)
        assertNull(tasks.add("ordinary words", prompt))
    }

}
