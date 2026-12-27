package com.shlok.ezer.memory

import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.skills.SkillOutcomes
import com.shlok.ezer.core.engine.skills.SkillResult
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.engine.skills.SkillOrigin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class PersonalSkillFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun files() = PersonalSkillFiles(tmp.root)
    private fun skill(name: String, body: String = "body", status: SkillStatus = SkillStatus.active, replaces: String? = null) =
        PersonalSkill(name, "---\nname: $name\n---\n$body", status, "run-7", replaces, 123L, listOf("pass", "fail"))

    @Test fun roundTripActiveAndPending() {
        val a = skill("lao-ma-msg")
        val s = skill("my-trip", status = SkillStatus.suspended)
        files().apply { put(a); put(s); putPending("d1", skill("draft-one")) }
        val f = files()
        assertEquals(listOf(a, s), f.list())
        assertEquals(a, f.get("lao-ma-msg"))
        assertNull(f.get("nope"))
        assertEquals(listOf(skill("draft-one", status = SkillStatus.pending)), f.pending())
        assertTrue(File(tmp.root, "skills/personal/lao-ma-msg/SKILL.md").exists())
        assertTrue(File(tmp.root, "skills/pending/d1/meta.json").exists())
        f.remove("my-trip")
        assertEquals(listOf(a), files().list())
        assertTrue(runCatching { f.put(skill("../evil")) }.isFailure)
    }

    @Test fun whatWasDeclinedIsRemembered() {
        val f = files()
        f.putPending("repair-a-1", skill("a", replaces = "a"))
        assertFalse(f.rejected("repair-a-1"))
        f.reject("repair-a-1")
        assertTrue(files().rejected("repair-a-1"))
        assertFalse(files().rejected("repair-a-2"))
        f.putPending("repair-a-2", skill("a", replaces = "a"))
        f.approve("repair-a-2")
        assertFalse(files().rejected("repair-a-2"))
    }

    @Test fun approveMovesDraftAndAppliesEdit() {
        val f = files()
        f.putPending("d1", skill("draft-one"))
        val got = f.approve("d1", editedMarkdown = "---\nname: draft-one\n---\nedited body")!!
        assertEquals(SkillStatus.trial, got.status)
        assertEquals(listOf(got), files().list())
        assertEquals("---\nname: draft-one\n---\nedited body", files().get("draft-one")!!.markdown)
        assertFalse(File(tmp.root, "skills/pending/d1").exists())
        assertNull(f.approve("d1"))
        f.putPending("d2", skill("draft-two", body = "new version", replaces = "draft-one"))
        f.approve("d2")
        assertEquals(listOf("draft-one"), files().list().map { it.name })
        assertTrue(files().get("draft-one")!!.markdown.endsWith("new version"))
        assertNull(files().get("draft-one")!!.replacesDraftOf)
    }

    @Test fun approveRewritesNameLine() {
        val f = files()
        f.put(skill("draft-one"))
        f.putPending("d2", skill("other-name", replaces = "draft-one"))
        f.approve("d2", editedMarkdown = "---\nname: typed-by-user\n---\nedited")
        assertEquals("---\nname: draft-one\n---\nedited", files().get("draft-one")!!.markdown)
    }

    @Test fun staleUpdateDraftDoesNotOverwriteChangedOriginal() {
        val f = files()
        val original = skill("draft-one", body = "original text")
        f.put(original)
        f.putPending("d2", skill("other-name", replaces = "draft-one")
            .copy(baseHash = PersonalSkills.fingerprint(original.markdown)))
        f.put(skill("draft-one", body = "changed by someone else"))
        assertNull(f.approve("d2"))
        assertTrue(f.get("draft-one")!!.markdown.endsWith("changed by someone else"))
        assertEquals(1, f.pending().size)
    }

    @Test fun rejectDeletesDraft() {
        val f = files()
        f.putPending("d1", skill("draft-one"))
        f.reject("d1")
        assertTrue(f.pending().isEmpty())
        assertFalse(File(tmp.root, "skills/pending/d1").exists())
        assertTrue(f.list().isEmpty())
    }

    @Test fun overwrittenSkillCanBeRestoredFromAppendOnlyJournal() {
        val f = files()
        f.put(skill("my-trip", body = "old version"))
        f.put(skill("my-trip", body = "new version"))
        val lines = File(tmp.root, "skills/changes.jsonl").readLines()
        val revision = (Json.parseToJsonElement(lines.last()) as JsonObject)["revision"] as JsonPrimitive
        assertTrue(f.restore(revision.content))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("old version"))
        assertTrue(File(tmp.root, "skills/changes.jsonl").readLines().size > lines.size)
        f.remove("my-trip")
        assertTrue(File(tmp.root, "skills/archive").listFiles().orEmpty().isNotEmpty())
    }

    @Test fun singleRestoreBringsBackOverwrittenText() {
        val f = files()
        f.put(skill("my-trip", body = "old version"))
        assertTrue(f.revisions("my-trip").isEmpty())
        f.put(skill("my-trip", body = "new version"))
        val revision = f.revisions("my-trip").first()
        assertEquals("put", revision.operation)
        assertTrue("restore put revision", f.restore(revision.id))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("old version"))
    }

    @Test fun restoreCanBeUndoneByRestoringAgain() {
        val f = files()
        f.put(skill("my-trip", body = "old version"))
        f.put(skill("my-trip", body = "new version"))
        assertTrue("first restore", f.restore(f.revisions("my-trip").first().id))
        assertTrue(f.get("my-trip")!!.markdown.endsWith("old version"))
        assertTrue("second restore", f.restore(f.revisions("my-trip").first().id))
        assertTrue(f.get("my-trip")!!.markdown.endsWith("new version"))
        assertTrue("third restore", f.restore(f.revisions("my-trip").first().id))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("old version"))
    }

    @Test fun missingSkillFileStillListed() {
        files().put(skill("lao-ma-msg"))
        File(tmp.root, "skills/personal/lao-ma-msg/SKILL.md").delete()
        assertEquals("", files().get("lao-ma-msg")!!.markdown)
    }

    @Test fun recordingOutcomesDoesNotArchiveOrJournal() {
        val f = files()
        f.put(skill("my-trip", status = SkillStatus.trial))
        val archives = File(tmp.root, "skills/archive")
        val journal = File(tmp.root, "skills/changes.jsonl")
        val archiveCount = archives.listFiles().orEmpty().size
        val journalLines = journal.readLines().size
        val got = f.update("my-trip") { SkillOutcomes.record(it, SkillResult.verified, followed = true) }!!
        assertEquals(SkillStatus.active, got.status)
        assertEquals(archiveCount, archives.listFiles().orEmpty().size)
        assertEquals(journalLines, journal.readLines().size)
        val saved = files().get("my-trip")!!
        assertEquals(listOf("pass", "fail", "verified"), saved.outcomes)
        assertEquals(SkillStatus.active, saved.status)
    }

    @Test fun editingMarkdownStillArchivesAndJournals() {
        val f = files()
        f.put(skill("my-trip", body = "old version"))
        f.put(skill("my-trip", body = "new version"))
        val archives = File(tmp.root, "skills/archive")
        val journal = File(tmp.root, "skills/changes.jsonl")
        val archiveCount = archives.listFiles().orEmpty().size
        val journalLines = journal.readLines().size
        f.update("my-trip") { it.copy(markdown = it.markdown + "\naddition") }
        assertEquals(archiveCount + 1, archives.listFiles().orEmpty().size)
        assertEquals(journalLines + 1, journal.readLines().size)
        assertTrue(files().get("my-trip")!!.markdown.endsWith("addition"))
    }

    @Test fun importedSkillKeepsOriginalFilesAndReachesSandbox() {
        val md = "---\nname: pdf\ndescription: PDF tools\n---\nRun scripts/extract.py\n"
        val origin = SkillOrigin(kind = SkillOrigin.KIND_GITHUB, url = "https://github.com/o/r", importedAt = 1, format = SkillOrigin.FORMAT_STANDARD)
        val s = PersonalSkill("pdf", md, SkillStatus.trial, null, null, 1L, emptyList(), origin = origin)
        files().putImported(s, mapOf("scripts/extract.py" to "import pypdf\n".toByteArray(), "reference.md" to "# r".toByteArray()))
        val f = files()
        val got = f.get("pdf")!!
        assertEquals(md, got.markdown)
        assertEquals("https://github.com/o/r", got.origin!!.url)
        assertEquals(listOf("reference.md", "scripts/extract.py"), f.files("pdf"))
        assertEquals("# r", f.readFile("pdf", "reference.md")!!.decodeToString())
        val synced = f.importedFiles()
        assertEquals(md, synced.getValue("imported/pdf/SKILL.md").decodeToString())
        assertTrue("imported/pdf/scripts/extract.py" in synced)
        assertTrue(synced.getValue("imported/pdf/scripts/manifest.json").decodeToString().contains("py:pypdf"))
        f.update("pdf") { com.shlok.ezer.core.engine.skills.SkillOutcomes.record(it, com.shlok.ezer.core.engine.skills.SkillResult.verified, followed = true) }
        val after = files().get("pdf")!!
        assertEquals(SkillStatus.active, after.status)
        assertEquals("https://github.com/o/r", after.origin?.url)
        assertTrue("imported/pdf/scripts/extract.py" in files().importedFiles())
        f.putImported(s.copy(name = "other", status = SkillStatus.pending), emptyMap(), pendingId = "p1")
        assertEquals(1, f.pending().size)
        assertFalse(f.importedFiles().keys.any { it.startsWith("imported/other/") })
    }

    @Test fun clearAllDropsSkillsAndCachedImportedFiles() {
        val f = files()
        f.put(skill("my-trip"))
        val md = "---\nname: pdf\ndescription: PDF tools\n---\nRun scripts/extract.py\n"
        val origin = SkillOrigin(kind = SkillOrigin.KIND_GITHUB, url = "https://github.com/o/r", importedAt = 1, format = SkillOrigin.FORMAT_STANDARD)
        f.putImported(PersonalSkill("pdf", md, SkillStatus.trial, null, null, 1L, emptyList(), origin = origin),
            mapOf("scripts/extract.py" to "import pypdf\n".toByteArray()))
        assertTrue("imported/pdf/scripts/extract.py" in f.importedFiles())
        f.clearAll()
        assertTrue(f.list().isEmpty())
        assertTrue(f.pending().isEmpty())
        assertFalse(File(tmp.root, "skills").exists())
        assertTrue(f.importedFiles().isEmpty())
    }

    @Test fun repeatedEditsKeepOnlyTheMostRecentRevisions() {
        val f = files()
        f.put(skill("my-trip", body = "v0"))
        for (i in 1..9) f.put(skill("my-trip", body = "v$i"))
        val archives = File(tmp.root, "skills/archive").listFiles().orEmpty()
        assertTrue("archives should be trimmed within the limit,actual ${archives.size} copies", archives.size <= 6)
        val kept = f.revisions("my-trip").map { File(File(tmp.root, "skills/archive"), it.id).resolve("SKILL.md").readText() }
        assertEquals(5, kept.size)
        assertTrue("revisions() reverse order,the first is newest", kept[0].endsWith("v8"))
        assertTrue(kept.last().endsWith("v4"))
        assertTrue(f.restore(f.revisions("my-trip").first().id))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("v8"))
    }

    @Test fun failedRestoreKeepsCurrentFilesAndHistory() {
        val f = files()
        val path = "scripts/old.py"
        val current = "current".toByteArray()
        f.putImported(skill("sample", body = "older"), mapOf(path to "older".toByteArray()))
        f.putImported(skill("sample", body = "current"), mapOf("scripts/current.py" to current))
        val revisions = f.revisions("sample")
        val badFile = File(tmp.root, "skills/archive/${revisions.first().id}/$path").toPath()
        Files.delete(badFile)
        try {
            Files.createSymbolicLink(badFile, badFile.resolveSibling("missing.py"))
        } catch (e: IOException) {
            assumeNoException(e)
        } catch (e: UnsupportedOperationException) {
            assumeNoException(e)
        }

        assertFalse(f.restore(revisions.first().id))
        assertTrue(files().get("sample")!!.markdown.endsWith("current"))
        assertArrayEquals(current, f.readFile("sample", "scripts/current.py"))
        assertNull(f.readFile("sample", path))
        assertEquals(revisions, f.revisions("sample"))
    }

    @Test fun reopensWithPreviousSkillAfterInterruptedSwap() {
        val current = skill("sample", body = "current")
        files().put(current)
        val stage = File(tmp.root, "skills/restore-staging/sample").apply { mkdirs() }
        File(stage, "next").mkdirs()
        Files.move(File(tmp.root, "skills/personal/sample").toPath(), File(stage, "previous").toPath())

        assertEquals(current, files().get("sample"))
        assertFalse(stage.exists())
    }

    @Test fun prunedRevisionsDisappearFromHistoryAndJournal() {
        val f = files()
        f.put(skill("my-trip", body = "v0"))
        f.put(skill("my-trip", body = "v1"))
        val oldest = Json.parseToJsonElement(File(tmp.root, "skills/changes.jsonl").readLines().last()) as JsonObject
        val pruned = (oldest["revision"] as JsonPrimitive).content
        for (i in 2..9) f.put(skill("my-trip", body = "v$i"))
        assertFalse(File(tmp.root, "skills/archive/$pruned").exists())
        assertNull(f.revisions("my-trip").firstOrNull { it.id == pruned })
        assertFalse("trimmed old versions cannot be restored", f.restore(pruned))
        val journal = File(tmp.root, "skills/changes.jsonl").readLines()
        assertTrue("logs should settle,actual ${journal.size} row", journal.size <= 6)
        assertTrue(journal.none { it.contains(pruned) })
    }

    @Test fun retentionIsPerSkillSoOtherSkillsKeepTheirOwnHistory() {
        val f = files()
        f.put(skill("alpha", body = "a0"))
        f.put(skill("beta", body = "b0"))
        f.put(skill("beta", body = "b1"))
        for (i in 1..9) f.put(skill("alpha", body = "a$i"))
        assertEquals(1, f.revisions("beta").size)
        assertTrue(f.restore(f.revisions("beta").first().id))
        assertTrue(files().get("beta")!!.markdown.endsWith("b0"))
        assertEquals(5, f.revisions("alpha").size)
    }

    @Test fun rejectedDraftsAreAlsoBounded() {
        val f = files()
        for (i in 1..8) {
            f.putPending("d$i", skill("draft-$i"))
            f.reject("d$i")
        }
        val archives = File(tmp.root, "skills/archive").listFiles().orEmpty()
        assertTrue("rejected drafts should be trimmed within the limit,actual ${archives.size} copies", archives.size <= 3)
        assertTrue(f.pending().isEmpty())
        assertTrue(f.list().isEmpty())
    }

    @Test fun orphanArchiveDirectoriesAreCleanedUp() {
        val f = files()
        f.put(skill("my-trip", body = "v0"))
        f.put(skill("my-trip", body = "v1"))
        val orphan = File(tmp.root, "skills/archive/orphan-half-written").apply { mkdirs() }
        File(orphan, "SKILL.md").writeText("half copy")
        f.put(skill("my-trip", body = "v2"))
        assertFalse(orphan.exists())
        assertEquals(2, f.revisions("my-trip").size)
        assertTrue(f.restore(f.revisions("my-trip").first().id))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("v1"))
    }

    @Test fun pruningSurvivesACorruptJournalLine() {
        val f = files()
        f.put(skill("my-trip", body = "v0"))
        f.put(skill("my-trip", body = "v1"))
        val journal = File(tmp.root, "skills/changes.jsonl")
        journal.appendText("no it is not json\n")
        f.put(skill("my-trip", body = "v2"))
        assertEquals(2, f.revisions("my-trip").size)
        assertTrue(f.restore(f.revisions("my-trip").first().id))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("v1"))
    }

    @Test fun importedSkillSnapshotsAreBoundedToo() {
        val md = "---\nname: pdf\ndescription: PDF tools\n---\nRun scripts/extract.py\n"
        val origin = SkillOrigin(kind = SkillOrigin.KIND_GITHUB, url = "https://github.com/o/r", importedAt = 1, format = SkillOrigin.FORMAT_STANDARD)
        val big = "x".repeat(200_000).toByteArray()
        fun imported(body: String) = PersonalSkill("pdf", md.replace("PDF tools", body), SkillStatus.trial, null, null, 1L, emptyList(), origin = origin)
        val f = files()
        for (i in 1..8) f.putImported(imported("v$i"), mapOf("scripts/extract.py" to big, "reference.md" to big))
        val archives = File(tmp.root, "skills/archive").listFiles().orEmpty()
        assertTrue("a fully imported skill also keeps only a snapshot within the limit,actual ${archives.size} copies", archives.size <= 6)
        assertTrue(f.restore(f.revisions("pdf").first().id))
        val restored = files()
        assertEquals(big.size, restored.readFile("pdf", "scripts/extract.py")!!.size)
        assertEquals("v7", restored.get("pdf")!!.markdown.substringAfter("description: ").substringBefore("\n"))
    }

    private val importOrigin =
        SkillOrigin(kind = SkillOrigin.KIND_GITHUB, url = "https://github.com/o/r", importedAt = 1, format = SkillOrigin.FORMAT_STANDARD)
    private fun importedSkill(body: String) =
        PersonalSkill("pdf", "---\nname: pdf\ndescription: $body\n---\nRead PDFs.\n", SkillStatus.trial, null, null, 1L, emptyList(), origin = importOrigin)

    
    @Test fun restoringAnOlderImportLeavesNoFilesFromTheNewerOne() {
        val old = "old script".toByteArray()
        val f = files()
        f.putImported(importedSkill("PDF tools v1"), mapOf("scripts/extract.py" to old, "reference.md" to "# r".toByteArray()))
        f.putImported(importedSkill("PDF tools v2"), mapOf("scripts/extract2.py" to "new script".toByteArray()))

        assertTrue(f.restore(f.revisions("pdf").first().id))
        val restored = files()
        assertTrue(restored.get("pdf")!!.markdown.contains("description: PDF tools v1\n"))
        assertEquals(listOf("reference.md", "scripts/extract.py"), restored.files("pdf"))
        assertArrayEquals(old, restored.readFile("pdf", "scripts/extract.py"))
        assertNull(restored.readFile("pdf", "scripts/extract2.py"))
        assertFalse("imported/pdf/scripts/extract2.py" in restored.importedFiles())

        assertTrue(restored.restore(restored.revisions("pdf").first().id))
        val undone = files()
        assertTrue(undone.get("pdf")!!.markdown.contains("description: PDF tools v2\n"))
        assertEquals(listOf("scripts/extract2.py"), undone.files("pdf"))
    }

    
    @Test fun restoringARemovedImportBringsBackItsFiles() {
        val f = files()
        f.putImported(importedSkill("PDF tools"), mapOf("reference.md" to "# r".toByteArray()))
        f.remove("pdf")
        assertFalse(File(tmp.root, "skills/personal/pdf").exists())

        assertTrue(f.restore(f.revisions("pdf").first().id))
        assertEquals(listOf("reference.md"), files().files("pdf"))
        assertEquals("# r", files().readFile("pdf", "reference.md")!!.decodeToString())
    }
}
