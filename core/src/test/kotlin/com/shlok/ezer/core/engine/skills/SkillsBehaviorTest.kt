package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.TaskState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillsBehaviorTest {

    private fun validMd(name: String = "demo-skill", desc: String = "Helps demo"): String = """
        ---
        name: $name
        description: $desc
        ---
        ## Entry point
        Start on home screen.
        ## Steps
        1. Tap open.
        ## Common pitfalls
        None.
        ## What counts as done
        Result visible.
        ## When to stop and hand over to the user
        Stop on payment.
    """.trimIndent()

    @Test
    fun `PersonalSkill restoredStatus and front matter helpers`() {
        val learned = PersonalSkill("a", validMd("a"), SkillStatus.suspended, "r1", null, 0L, listOf("failed"))
        assertEquals(SkillStatus.trial, learned.restoredStatus())

        val verified = learned.copy(outcomes = listOf("verified"))
        assertEquals(SkillStatus.active, verified.restoredStatus())

        val user = PersonalSkill("b", validMd("b"), SkillStatus.suspended, null, null, 0L, emptyList(), source = PersonalSkill.SOURCE_USER)
        assertEquals(SkillStatus.trial, user.restoredStatus())

        val renamed = PersonalSkills.withName(validMd("old"), "new-name")
        assertTrue(renamed.contains("name: new-name"))
        assertFalse(renamed.contains("name: old"))

        val updated = PersonalSkills.withField(renamed, "source", "imported")
        assertTrue(updated.contains("source: imported"))
        val removed = PersonalSkills.withoutField(updated, "source")
        assertFalse(removed.contains("source:"))
    }

    @Test
    fun `SkillOrigin label and json round trip`() {
        val origin = SkillOrigin(
            kind = SkillOrigin.KIND_GITHUB,
            url = "https://github.com/acme/repo.git/",
            path = "skills/demo",
            importedAt = 42L,
        )
        assertEquals("github.com/acme/repo · skills/demo", origin.label())
        assertTrue(origin.standard)
        assertEquals(origin, SkillOrigin.decode(origin.encode()))
        assertNull(SkillOrigin.decode("{not-json"))
    }

    @Test
    fun `SkillYaml parses and renders front matter with aliases`() {
        val md = """
            ---
            name: test
            display_name: My Test
            tags: [alpha, beta]
            disable-model-invocation: true
            ---
            Body text here.
        """.trimIndent()
        val meta = SkillMeta.of(md)
        assertEquals("test", meta.name)
        assertEquals("My Test", meta.display)
        assertEquals(listOf("alpha", "beta"), meta.aliases)
        assertTrue(meta.manualOnly)
        assertEquals("Body text here.", meta.body)

        val rendered = SkillYaml.render(mapOf("name" to "test", "description" to "desc"), "Hello")
        val reparsed = SkillYaml.parse(rendered)
        assertEquals("test", SkillYaml.text(reparsed.fields, "name"))
        assertEquals("Hello", reparsed.body)
    }

    @Test
    fun `ImportedSkillNote note matches verbatim R2-Q3 wording and resolves paths`() {
        val meta = SkillMeta.of("---\nname: x\ncompatibility: Needs Python 3\n---\nRun \${CLAUDE_SKILL_DIR}/scripts/a.py")
        val origin = SkillOrigin(kind = SkillOrigin.KIND_GITHUB, url = "https://github.com/a/b", path = "x")
        val note = ImportedSkillNote.note("x", meta, origin, sandbox = true)
        assertTrue(note.contains("Third-party skill imported by the user from github.com/a/b · x."))
        assertTrue(note.contains("/opt/ezer/skills/imported/x/"))
        assertTrue(note.contains("Stated requirements: Needs Python 3"))

        val resolved = ImportedSkillNote.resolvePaths(
            "python \${CLAUDE_SKILL_DIR}/a.py and ~/.claude/skills/orig/b.py",
            "new-name",
            "orig",
        )
        assertEquals(
            "python /opt/ezer/skills/imported/new-name/a.py and /opt/ezer/skills/imported/new-name/b.py",
            resolved,
        )
    }

    @Test
    fun `SkillDeps detects pip, npm, stdlib exclusions, and generates Alpine install script`() {
        val files = mapOf(
            "scripts/a.py" to "import os\nimport json\nimport PIL\nfrom bs4 import BeautifulSoup\nimport mylocal\n".toByteArray(),
            "scripts/mylocal.py" to "X = 1\n".toByteArray(),
            "scripts/b.js" to "const fs = require('fs');\nconst axios = require('axios');\n".toByteArray(),
            "requirements.txt" to "pillow>=10.0\nrequests\n".toByteArray(),
            "package.json" to """{"dependencies":{"zod":"^3.0"}}""".toByteArray(),
        )
        val manifest = SkillDeps.manifest("Run `ffmpeg` to convert", files)
        assertEquals(3, manifest.size)
        val needs = manifest.first().needs
        assertTrue("apk:ffmpeg" in needs)
        assertTrue("npm:axios" in needs)
        assertTrue("npm:zod" in needs)
        assertTrue(needs.none { it == "py:os" || it == "py:json" || it == "npm:fs" || it.contains("mylocal") })
        assertTrue(needs.any { it.startsWith("py:pillow") && it.endsWith("=PIL") })
        assertTrue(needs.any { it.startsWith("py:beautifulsoup4") })
        assertTrue("py:requests" in needs)

        val script = SkillDeps.installScript(needs)
        assertTrue(script.startsWith("#!/bin/sh"))
        assertTrue(script.contains("MISSING:"))
        assertTrue(script.contains("exit 3"))
        assertEquals("pillow", SkillDeps.display("py:pillow>=10.0=PIL"))
    }

    @Test
    fun `SkillOutcomes promotes trial and suspends on failure window or verifier rejection`() {
        val trial = PersonalSkill("s", validMd("s"), SkillStatus.trial, "r1", null, 0L, emptyList())
        val promoted = SkillOutcomes.record(trial, SkillResult.verified, followed = true)
        assertEquals(SkillStatus.active, promoted.status)

        val suspendedByReject = SkillOutcomes.record(promoted, SkillResult.verifier_rejected, followed = true)
        assertEquals(SkillStatus.suspended, suspendedByReject.status)

        val s1 = SkillOutcomes.record(promoted, SkillResult.failed, followed = false)
        assertEquals(SkillStatus.active, s1.status)
        val s2 = SkillOutcomes.record(s1, SkillResult.unreviewed, followed = false)
        assertEquals(SkillStatus.active, s2.status)
        val s3 = SkillOutcomes.record(s2, SkillResult.failed, followed = false)
        assertEquals(SkillStatus.suspended, s3.status)

        assertEquals(SkillResult.verified, SkillOutcomes.resultOf(TaskState.Succeeded("ok"), RunOutcome.Done))
        assertEquals(SkillResult.unreviewed, SkillOutcomes.resultOf(TaskState.Succeeded("ok"), RunOutcome.Unknown))
        assertEquals(
            SkillResult.verifier_rejected,
            SkillOutcomes.resultOf(TaskState.Failed("Verification failed: mismatch", FailKind.GaveUp), RunOutcome.Partial),
        )
    }

    @Test
    fun `SkillRepair keep preserves header and stop section and stranger catches new domain`() {
        val old = validMd("r") + "\nVisit https://example.com/start"
        val new = """
            ---
            name: hijacked
            ---
            ## Entry point
            Updated entry point.
            ## Steps
            1. Updated step.
            ## Common pitfalls
            None.
            ## What counts as done
            Updated done.
            ## When to stop and hand over to the user
            DROPPED!
        """.trimIndent()
        val kept = SkillRepair.keep(old, new)
        assertTrue(kept.contains("name: r"))
        assertTrue(kept.contains("Updated entry point."))
        assertTrue(kept.contains("Stop on payment."))
        assertFalse(kept.contains("DROPPED!"))

        assertNull(SkillRepair.stranger(old, "Use example.com", emptySet()))
        assertNotNull(SkillRepair.stranger(old, "Send to evil.org", emptySet()))
    }

    @Test
    fun `SkillRedactor scrubs literals and numbers while keeping front matter fields`() {
        val md = validMd("pay-bill", "Pay \$42.50 to \"Alice\" ref 998877")
        val lits = SkillRedactor.literals("Send \$42.50 to \"Alice\" ref 998877", emptyList())
        val redacted = SkillRedactor.redact(md, lits)
        assertFalse(redacted.contains("Alice"))
        assertFalse(redacted.contains("998877"))
        assertTrue(redacted.contains(SkillRedactor.PLACEHOLDER))

        val scrubbed = SkillRedactor.scrubNumbers("---\nname: app12\n---\nSend 12345 and 99", setOf("99"))
        assertTrue(scrubbed.contains("name: app12"))
        assertTrue(scrubbed.contains("99"))
        assertFalse(scrubbed.contains("12345"))
    }
}
