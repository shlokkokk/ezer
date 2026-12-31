package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.TaskState
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random
import com.shlok.ezer.core.learn.skills.PersonalSkill as OldPersonalSkill
import com.shlok.ezer.core.learn.skills.PersonalSkills as OldPersonalSkills
import com.shlok.ezer.core.learn.skills.SkillDeps as OldSkillDeps
import com.shlok.ezer.core.learn.skills.SkillDiscovery as OldSkillDiscovery
import com.shlok.ezer.core.learn.skills.SkillDrafter as OldSkillDrafter
import com.shlok.ezer.core.learn.skills.SkillFetch as OldSkillFetch
import com.shlok.ezer.core.learn.skills.SkillOrigin as OldSkillOrigin
import com.shlok.ezer.core.learn.skills.SkillOutcomes as OldSkillOutcomes
import com.shlok.ezer.core.learn.skills.SkillRedactor as OldSkillRedactor
import com.shlok.ezer.core.learn.skills.SkillRepair as OldSkillRepair
import com.shlok.ezer.core.learn.skills.SkillResult as OldSkillResult
import com.shlok.ezer.core.learn.skills.SkillStatus as OldSkillStatus
import com.shlok.ezer.core.learn.skills.SkillTree as OldSkillTree
import com.shlok.ezer.core.learn.skills.SkillYaml as OldSkillYaml

/**
 * Fixed-seed differential test comparing old `core.learn.skills` (black box)
 * against new `core.engine.skills` across 2,000+ randomized calls.
 */
class SkillsOldNewTest {

    private val rng = Random(20261226)
    private val pathTokens = listOf("a", "b", "c", "..", ".", "", ".git", "scripts", "SKILL.md", "run.py", "x\\y", "z\u0000")
    private val nameChars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_./ !@#"

    private fun randPath(): String {
        val prefix = if (rng.nextInt(5) == 0) "/" else ""
        val count = rng.nextInt(0, 5)
        return prefix + (0 until count).joinToString("/") { pathTokens[rng.nextInt(pathTokens.size)] }
    }

    private fun randRawName(): String {
        val len = rng.nextInt(0, 72)
        return buildString(len) {
            repeat(len) { append(nameChars[rng.nextInt(nameChars.length)]) }
        }
    }

    private fun randMd(): String {
        val n = randRawName().replace('\n', ' ').replace("---", "x")
        return "---\nname: $n\ndescription: desc ${rng.nextInt(1000)}\n---\n## Entry point\nStep ${rng.nextInt(10000)}"
    }

    @Test
    fun `2000 plus fixed-seed random calls match old and new public interfaces`() {
        var calls = 0

        // 1. SkillTree.safe (400 calls) - stricter on bare ".git" (Rule 1.10)
        repeat(400) {
            val p = randPath()
            val oldSafe = OldSkillTree.safe(p)
            val newSafe = SkillTree.safe(p)
            if (p == ".git" && oldSafe && !newSafe) {
                calls++
                return@repeat
            }
            assertEquals("safe($p)", oldSafe, newSafe)
            calls++
        }

        // 2. SkillDiscovery.normalizeName (400 calls)
        repeat(400) {
            val raw = randRawName()
            assertEquals("normalizeName($raw)", OldSkillDiscovery.normalizeName(raw), SkillDiscovery.normalizeName(raw))
            calls++
        }

        // 3. PersonalSkills.version / fingerprint (300 calls)
        repeat(300) {
            val md = randMd()
            assertEquals(OldPersonalSkills.version(md), PersonalSkills.version(md))
            assertEquals(OldPersonalSkills.fingerprint(md), PersonalSkills.fingerprint(md))
            calls += 2
        }

        // 4. SkillOutcomes.shouldSuspend + resultOf + record (500 calls)
        val resultNames = SkillResult.entries.map { it.name }
        val statuses = SkillStatus.entries
        repeat(250) {
            val list = List(rng.nextInt(0, 8)) { resultNames[rng.nextInt(resultNames.size)] }
            val rejected = rng.nextBoolean()
            assertEquals(
                "shouldSuspend($list, $rejected)",
                OldSkillOutcomes.shouldSuspend(list, rejected),
                SkillOutcomes.shouldSuspend(list, rejected),
            )
            calls++
        }
        val states = listOf(
            TaskState.Succeeded("ok", verified = true),
            TaskState.Succeeded("ok", verified = false, reviewed = true),
            TaskState.Succeeded("ok", unconfirmed = listOf("item")),
            TaskState.Failed("Verification failed: x", FailKind.GaveUp),
            TaskState.Failed("boom", FailKind.StepLimit),
            TaskState.Failed("boom", FailKind.Model),
            TaskState.Cancelled,
        )
        val outcomes = RunOutcome.entries
        repeat(150) {
            val st = states[rng.nextInt(states.size)]
            val oc = outcomes[rng.nextInt(outcomes.size)]
            assertEquals(
                OldSkillOutcomes.resultOf(st, oc)?.name,
                SkillOutcomes.resultOf(st, oc)?.name,
            )
            calls++
        }
        repeat(100) {
            val status = statuses[rng.nextInt(statuses.size)]
            val list = List(rng.nextInt(0, 6)) { resultNames[rng.nextInt(resultNames.size)] }
            val r = SkillResult.entries[rng.nextInt(SkillResult.entries.size)]
            val followed = rng.nextBoolean()
            val oldSkill = OldPersonalSkill("s", "md", OldSkillStatus.valueOf(status.name), "r1", null, 0L, list)
            val newSkill = PersonalSkill("s", "md", status, "r1", null, 0L, list)
            val oldOut = OldSkillOutcomes.record(oldSkill, OldSkillResult.valueOf(r.name), followed)
            val newOut = SkillOutcomes.record(newSkill, r, followed)
            assertEquals(oldOut.status.name, newOut.status.name)
            assertEquals(oldOut.outcomes, newOut.outcomes)
            calls++
        }

        // 5. SkillFetch.github (200 calls)
        val owners = listOf("acme", "foo-bar", "user1")
        val repos = listOf("skills", "my_repo", "demo.git")
        val refs = listOf("main", "v1.0", "dev")
        repeat(200) {
            val o = owners[rng.nextInt(owners.size)]
            val r = repos[rng.nextInt(repos.size)]
            val ref = refs[rng.nextInt(refs.size)]
            val src = when (rng.nextInt(5)) {
                0 -> "$o/$r"
                1 -> "$o/$r@$ref"
                2 -> "https://github.com/$o/$r/tree/$ref/skills/a"
                3 -> "https://github.com/$o/$r/releases/download/v1/a.zip"
                else -> "https://raw.githubusercontent.com/$o/$r/$ref/SKILL.md"
            }
            val oldRef = OldSkillFetch.github(src)
            val newRef = SkillFetch.github(src)
            assertEquals("github($src) nullability", oldRef == null, newRef == null)
            if (oldRef != null && newRef != null) {
                assertEquals(oldRef.owner, newRef.owner)
                assertEquals(oldRef.repo, newRef.repo)
                assertEquals(oldRef.ref, newRef.ref)
                assertEquals(oldRef.path, newRef.path)
            }
            calls++
        }

        // 6. SkillDeps.display (150 calls)
        val prefixes = listOf("apk:", "npm:", "py:", "")
        val pkgs = listOf("ffmpeg", "pillow>=10.0=PIL", "pyyaml=yaml", "zod", "requests<3", "lodash")
        repeat(150) {
            val dep = prefixes[rng.nextInt(prefixes.size)] + pkgs[rng.nextInt(pkgs.size)]
            assertEquals("display($dep)", OldSkillDeps.display(dep), SkillDeps.display(dep))
            calls++
        }

        // 7. SkillOrigin.label (150 calls)
        val urls = listOf(null, "https://github.com/a/b.git", "http://example.com/skills/", "")
        val paths = listOf(null, "", "skills/one", "/sub/dir/")
        repeat(150) {
            val u = urls[rng.nextInt(urls.size)]
            val p = paths[rng.nextInt(paths.size)]
            assertEquals(
                OldSkillOrigin("github", url = u, path = p).label(),
                SkillOrigin("github", url = u, path = p).label(),
            )
            calls++
        }

        // 8. SkillRepair.stranger + SkillRedactor.norm + SkillYaml.parse (200 calls)
        val domains = listOf("example.com", "foo.bar.org", "app.test.io", "evil.net")
        repeat(100) {
            val oldText = "Visit ${domains[rng.nextInt(domains.size)]}"
            val newText = "Visit ${domains[rng.nextInt(domains.size)]}"
            val visited = if (rng.nextBoolean()) setOf(domains[rng.nextInt(domains.size)]) else emptySet()
            assertEquals(
                OldSkillRepair.stranger(oldText, newText, visited),
                SkillRepair.stranger(oldText, newText, visited),
            )
            calls++
        }
        repeat(100) {
            val text = "Price 1 234 567 and \"hello ${rng.nextInt(999)}\""
            assertEquals(OldSkillRedactor.norm(text), SkillRedactor.norm(text))
            val md = randMd()
            val oldP = OldSkillYaml.parse(md)
            val newP = SkillYaml.parse(md)
            assertEquals(oldP.hadHeader, newP.hadHeader)
            assertEquals(oldP.body, newP.body)
            calls += 2
        }

        // 9. SkillDrafter.stripFence on multiline fences (100 calls) — single-line is Sure bug 1 fix
        repeat(100) {
            val body = "line ${rng.nextInt(1000)}\nline ${rng.nextInt(1000)}"
            val wrapped = "```md\n$body\n```"
            assertEquals(OldSkillDrafter.stripFence(wrapped), SkillDrafter.stripFence(wrapped))
            calls++
        }

        assertTrue("Expected >= 2000 differential calls, got $calls", calls >= 2000)
    }

    private fun assertTrue(message: String, condition: Boolean) {
        org.junit.Assert.assertTrue(message, condition)
    }
}
