package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.SkillPlaces
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.safety.verify.AnswerSource
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.testing.TOOLS
import com.shlok.ezer.core.learn.knowledge.GuideCatalog as OldCatalog
import com.shlok.ezer.core.learn.knowledge.SkillPlaces as OldPlaces
import com.shlok.ezer.core.learn.skills.ActionDigest as OldDigest
import com.shlok.ezer.core.learn.skills.DraftInput as OldInput
import com.shlok.ezer.core.learn.skills.Eligibility as OldEligibility
import com.shlok.ezer.core.learn.skills.ImportCandidate as OldCandidate
import com.shlok.ezer.core.learn.skills.InMemoryPersonalSkills as OldOwn
import com.shlok.ezer.core.learn.skills.PersonalSkill as OldSkill
import com.shlok.ezer.core.learn.skills.SkillDeps as OldDeps
import com.shlok.ezer.core.learn.skills.SkillDiscovery as OldDiscovery
import com.shlok.ezer.core.learn.skills.SkillDrafter as OldDrafter
import com.shlok.ezer.core.learn.skills.SkillFollow as OldFollow
import com.shlok.ezer.core.learn.skills.SkillImport as OldImport
import com.shlok.ezer.core.learn.skills.SkillImporter as OldImporter
import com.shlok.ezer.core.learn.skills.SkillOrigin as OldOrigin
import com.shlok.ezer.core.learn.skills.SkillRedactor as OldRedactor
import com.shlok.ezer.core.learn.skills.SkillRepair as OldRepair
import com.shlok.ezer.core.learn.skills.SkillStatus as OldStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Skills found, brought in, learned and repaired by chance: the old way and the new way must come to the same. */
class SkillKeepingOldNewTest {
    private val words = listOf("Max", "photo", "to", "bank 42", "\"Coming home\"", "$12.50", "7", "1 234 567", "x", "send", "“Alex Chen”", "50 dollars", "2FA", "done.", "a, b", "２３", "shop.example.com")
    private fun Random.say(most: Int = 6) = List(nextInt(1, most)) { words.random(this) }.joinToString(" ")
    private val scripts = listOf(
        "import os, json\nimport requests\nfrom PIL import Image\nimport helper\n", "#!/bin/bash\nffmpeg -i a\npip install lxml==5.1 numpy\n", "const x = require('zod')\nimport y from '@a/b/c'\nconst fs = require('fs')",
        "#!/usr/bin/env python3\nimport yaml", "#!/bin/sh\nnpm i -g docx@8 # word", "plain",     )

    private fun Random.header(name: String): String {
        val lines = listOf(
            "name: $name", "name: ${name.uppercase()} Tool!", "description: ${say().replace("\"", "")}", "description: >\n  two\n  lines", "summary: short", "title: A title", "when_to_use: when asked", "license: MIT",
            "tags: [a, b]", "keywords: c d", "allowed-tools: Bash(git *), Read", "disable-model-invocation: true", "metadata:\n  license: BSD\n  requires:\n    mcp: [one]", "mcp: two", "requires:\n  mcp: three", "updates: old", "note: bad: yaml: here", "- odd",
        )
        return "---\n" + lines.filter { nextInt(4) == 0 }.ifEmpty { listOf(lines[0], lines[2]) }.joinToString("\n") + "\n---\n"
    }

    private fun Random.text(name: String): String {
        val body = listOf("# Head\n\nFirst words\nmore\n\nRun `ffmpeg` and bash things.\n```bash\npip install pypdf\nnpm install docx\n```\n", "", "Only one line", "```\ncode\n```\nafter", "<!-- c -->\n![p](q)\nText").random(this)
        return ((if (nextInt(5) == 0) "" else header(name)) + body).let { if (nextInt(6) == 0) it.replace("\n", "\r\n") else it }
    }

    private fun Random.tree(): Map<String, ByteArray> {
        val roots = listOf("", "skills/a", "skills/a/nested", "skills/b", "skills/deep/er/one", ".claude/skills/c", "plugins/p/skills/d", "node_modules/x", "docs", "commands", "agents", "test/dist/z", "a b")
        val files = listOf("SKILL.md", "SKILL.md", "skill.md", "README.md", "notes.md", "rule.mdc", "scripts/run.py", "scripts/go.sh", "helper.py", "requirements.txt", "index.js", "agents/openai.yaml", "../up.md", "LICENSE.md", "package.json", "tool")
        val out = LinkedHashMap<String, ByteArray>()
        repeat(nextInt(1, 14)) {
            val root = roots.random(this); val file = files.random(this)
            val text = when {
                file.endsWith(".yaml") -> listOf("interface:\n  display_name: Nice\npolicy:\n  allow_implicit_invocation: false\n", "dependencies:\n  tools:\n    - type: mcp\n      value: srv\n", "nothing").random(this)
                file == "requirements.txt" -> "pillow>=10\nrequests # web\n-r other.txt\n\nnumpy==1.2\n"
                file == "package.json" -> """{"name":"q","dependencies":{"zod":"1","@a/b":"2"},"devDependencies":{"vite":"3"}}"""
                ".md" in file -> text(root.substringAfterLast('/').ifEmpty { "top" })
                else -> scripts.random(this)
            }
            out[if (root.isEmpty()) file else "$root/$file"] = text.toByteArray()
        }
        if (nextInt(4) == 0) out[".claude-plugin/marketplace.json"] = listOf("""{"plugins":[{"source":"./plugins/p"},{"source":{"path":"skills"},"skills":["./a","deep"]},{"source":"https://github.com/x/y"}]}""", "broken", """{"plugins":[{"source":"./","skills":"./skills/b"}]}""", """{"plugins":[{"name":"n"}]}""").random(this).toByteArray()
        if (nextInt(6) == 0) out[".claude-plugin/plugin.json"] = listOf("{}", """{"skills":["skills/a"]}""").random(this).toByteArray()
        // With both spellings in one folder the old way brought the first of them in twice.
        return out.filterKeys { !it.endsWith("skill.md") || it.dropLast(8) + "SKILL.md" !in out }
    }

    private fun shown(c: ImportCandidate) = listOf(c.name, c.originalName, c.path, c.markdown, c.files.keys, c.meta.toString(), c.fixes.toSet(), // The old way did not warn of a server that only the Codex file names.
        c.warnings.toSet() - (if (c.meta.mcp.isEmpty()) setOf("needs_mcp") else emptySet()), c.standard, c.blocked, c.display, c.manualOnly, c.mcp, c.totalBytes, c.treeHash)
    private fun shown(c: OldCandidate) = listOf(c.name, c.originalName, c.path, c.markdown, c.files.keys, c.meta.toString(), c.fixes.toSet(), c.warnings.toSet(), c.standard, c.blocked, c.display, c.manualOnly, c.mcp, c.totalBytes, c.treeHash)

    @Test fun theSameSkillsAreFoundAndBroughtIn() {
        val r = Random(31)
        var found = 0
        repeat(3_000) { round ->
            val tree = r.tree()
            val focus = listOf("", "", "skills", "skills/a", "skills/a/SKILL.md", "docs/notes.md", "/skills/", "none").random(r)
            val (old, new) = OldDiscovery.discover(tree, focus) to SkillDiscovery.discover(tree, focus)
            assertEquals("$round $focus ${tree.keys}", old.map { it.path }, new.map { it.path })
            for ((a, b) in old.zip(new)) shown(a).zip(shown(b)).forEach { (was, now) -> assertEquals("$round $focus ${a.path}", was, now) }
            found += new.size
            val (oldOwn, own) = OldOwn() to InMemoryPersonalSkills()
            repeat(2) {
                old.zip(new).forEach { (a, b) ->
                    val url = "https://github.com/o/r${r.nextInt(2)}"
                    val taken = setOf("a", "top").filter { r.nextInt(4) == 0 }.toSet()
                    val (oldFrom, from) = OldOrigin("github", url = url, importedAt = 1) to SkillOrigin("github", url = url, importedAt = 1)
                    val (oldPlace, place) = OldImporter.place(a, oldFrom, oldOwn, setOf("b", "docs"), taken) to SkillImporter.place(b, from, own, setOf("b", "docs"), taken)
                    assertEquals(oldPlace.toString(), place.toString())
                    val plain = r.nextInt(3) == 0
                    val (oldSkill, oldFiles) = OldImporter.build(a, oldFrom, oldPlace.name, OldStatus.trial, 9, plain)
                    val (skill, files) = SkillImporter.build(b, from, place.name, SkillStatus.trial, 9, plain)
                    // Written in another order, "adapters" say the same.
                    fun same(text: String) = text.replace(Regex("adapters=\\[[^]]*]"), "")
                    assertEquals(same(oldSkill.toString()), same(skill.toString()))
                    assertEquals(oldFiles.keys, files.keys)
                    oldOwn.put(oldSkill); own.put(skill)
                    assertEquals(OldImport.shareable(a.markdown), SkillImport.shareable(b.markdown))
                    val (wasStandard, standard) = OldImport.standardMarkdown(a.markdown) to SkillImport.standardMarkdown(b.markdown)
                    assertEquals(SkillYaml.parse(wasStandard), SkillYaml.parse(standard))
                }
            }
        }
        assertTrue("$found", found > 1_000)
    }

    @Test fun theSameThingsAreNeededToRunTheScripts() {
        val r = Random(32)
        repeat(3_000) {
            val tree = r.tree()
            val text = r.text("n")
            assertEquals(OldDeps.manifest(text, tree).map { it.toString().replace(Regex("needs=\\[[^]]*]"), "") }, SkillDeps.manifest(text, tree).map { it.toString().replace(Regex("needs=\\[[^]]*]"), "") })
            assertEquals("${tree.keys}", OldDeps.needs(text, tree, setOf("/bin/bash")).map(OldDeps::display).sorted(), SkillDeps.needs(text, tree, setOf("/bin/bash")).map(SkillDeps::display).sorted())
        }
    }

    @Test fun aPackageKeepsItsVersionAndItsModule() {
        val files = mapOf("requirements.txt" to "pillow>=10\nyt-dlp; python_version > '3.8'\n".toByteArray(), "a.py" to "import PIL\nimport lxml".toByteArray())
        assertEquals(listOf("py:pillow>=10=PIL", "py:yt-dlp", "py:lxml=lxml"), SkillDeps.needs("", files, emptySet()))
        assertEquals(listOf("pillow", "yt-dlp", "lxml"), SkillDeps.needs("", files, emptySet()).map(SkillDeps::display))
    }

    private fun Random.run(): List<RunEvent> {
        val tools = listOf("phone_tap", "phone_type_text", "phone_launch_app", "phone_observe", "web_navigate", "web_observe", "phone_back", "phone_press_key", "run_command", "web_tabs", "phone_share_text", "skill_save", "finish")
        val events = ArrayList<RunEvent>()
        var time = 0L
        events += RunEvent.SkillUsed(time, "early", "read")
        repeat(nextInt(3, 16)) { step ->
            val tool = tools.random(this)
            val args = listOf("""{"ref":"@e1","snapshotId":"s"}""", """{"text":"${say().replace("\"", "'")}","ref":"@e2"}""", """{"package":"com.a"}""", """{"url":"https://shop.example.com/x?q=1"}""", """{"key":"enter"}""", """{"keys":["a"]}""", """{"action":"new"}""", "{}", null, "broken").random(this)
            events += RunEvent.ModelReply(++time, step, "", tool, args, null, null, null)
            if (nextInt(4) == 0) events += RunEvent.Observed(++time, step, "seen", kind = ObsKind.entries.random(this).wire, place = listOf(null, Place.app("com.b"), Place.site("news.example.org"), Place.page("https://p.example.net/a")).random(this))
            val place = listOf(""""currentApp":"com.a",""", """"currentSite":"shop.example.com",""", """"currentApp":"com.b","currentSite":"m.shop.example.com",""", "", "").random(this)
            val more = listOf("", ""","actionApp":"com.a"""", ""","actionSite":"shop.example.com"""", ""","effect":{"kind":"place_changed"}""", ""","opened":{"package":"com.a"}""", ""","opened":{"package":"com.a","picker":true}""", ""","error":"stale_ref"""").random(this)
            val ok = nextInt(5) > 0
            val names = """"elements":[{"ref":"@e1","role":"button","name":"Send \"now\""},{"ref":"@e2","role":"field","name":" "}]"""
            events += RunEvent.ToolResult(++time, step, tool, """{"ok":$ok,$place$names$more}""".let { if (nextInt(9) == 0) it.dropLast(20) else it }, listOf(true, false, null).random(this), null)
            if (nextInt(8) == 0) events += RunEvent.SkillUsed(++time, listOf("early", "late").random(this), "read")
            if (nextInt(25) == 0) events += RunEvent.Takeover(++time, "r", listOf("skipped", "user_finished", "resumed", null).random(this), null, null)
        }
        return events + RunEvent.TaskEnded(++time, if (nextInt(5) > 0) "succeeded" else "failed", "x")
    }

    private val tools = TOOLS
    private val oldGuides = OldCatalog.loadBundled()
    private val guides = GuideCatalog.loadBundled()

    @Test fun aTaskIsReadTheSame() {
        val r = Random(33)
        repeat(4_000) {
            val events = r.run()
            val lines = OldDigest.of(events, tools)
            assertEquals("$events", OldDigest.render(lines), ActionDigest.render(ActionDigest.of(events, tools)))
            assertEquals("$events", lines.map { it.toString() }, ActionDigest.of(events, tools).map { it.toString() })
            val done = r.nextInt(4) > 0
            assertEquals(OldEligibility.check(events, null, tools, done), Eligibility.check(events, null, tools, done))
            assertEquals(OldEligibility.interrupted(events), Eligibility.interrupted(events))
            val used = events.filterIsInstance<RunEvent.SkillUsed>()
            val (apps, sites) = setOf("com.a").filter { r.nextBoolean() }.toSet() to setOf("shop.example.com").filter { r.nextBoolean() }.toSet()
            val bothKnown = r.nextBoolean()
            fun known(name: String) = name == "early" || bothKnown
            assertEquals("$events $apps $sites", OldFollow.followed(events, used, tools) { n -> OldPlaces(apps, sites).takeIf { known(n) } }, SkillFollow.followed(events, used, tools) { n -> SkillPlaces(apps, sites).takeIf { known(n) } })
        }
    }

    private fun Random.written(name: String): String {
        val sections = listOf("## Entry point\nOpen it with `phone_launch_app`.", "## Steps\n1. Tap ${say()}\n2. Type ${say()}", "## Common pitfalls\n${say()}", "## What counts as done (verification evidence)\n${say()}", "## When to stop and hand over to the user\nAt ${say()}")
        val body = sections.filter { nextInt(14) > 0 }.let { if (nextInt(4) == 0) it.shuffled(this) else it } + listOf("", "Use `phone_unknown_tool`.", "`run_bundled_script` scripts/x.py", "password is Abc12345", "Go to https://other.example.io", "").random(this)
        val header = "---\nname: $name\ndisplay: ${say(3).replace("\"", "")}\ndescription: ${say(3).replace("\"", "")}\n" + listOf("", "", "updates: mine\n", "updates: gone\n", "updates: waiting\n").random(this) + "source: learned\n---\n"
        return (header + body.joinToString("\n")).let { if (nextInt(5) == 0) "```md\n$it\n```" else it }
    }

    private fun reply(text: String) = ModelReply(listOf(Part.Text(text)), StopReason.EndTurn, null)

    @Test fun theSameIsLearnedAndRepaired() = runTest {
        val r = Random(34)
        val results = HashMap<String, Int>()
        repeat(2_500) {
            val (oldOwn, own) = OldOwn() to InMemoryPersonalSkills()
            val mine = r.written("mine").removePrefix("```md\n").removeSuffix("\n```")
            val status = SkillStatus.entries.random(r)
            oldOwn.put(OldSkill("mine", mine, OldStatus.valueOf(status.name), "r0", null, 1, listOf("verified")))
            own.put(PersonalSkill("mine", mine, status, "r0", null, 1, listOf("verified")))
            oldOwn.putPending("p1", OldSkill("waiting", mine, OldStatus.pending, "r0", null, 1, emptyList()))
            own.putPending("p1", PersonalSkill("waiting", mine, SkillStatus.pending, "r0", null, 1, emptyList()))
            val events = r.run(); val goal = r.say(); val answer = r.say()
            val sources = List(r.nextInt(3)) { AnswerSource(it, "web", "https://s.example.org/$it", listOf(null, "Title").random(r), it) }
            val names = setOf("phone_launch_app", "phone_tap", "finish", "run_bundled_script")
            val said = if (r.nextInt(12) == 0) SkillRepair.UNCHANGED + "." else r.written(listOf("new-one", "mine", "waiting", "Bad Name", guides.items.first().name).random(r))
            val (oldModel, model) = FakeModel(reply(said)) to FakeModel(reply(said))
            val repair = r.nextInt(3) == 0
            val oldInput = OldInput("r1", goal, answer, sources, events, names, tools)
            val input = DraftInput("r1", goal, answer, sources, events, names, tools)
            val old = OldDrafter(oldModel).let { if (repair) it.repair(oldInput, oldOwn.get("mine")!!, OldCatalog.withPersonal(oldGuides, oldOwn)) else it.draft(oldInput, oldOwn, OldCatalog.withPersonal(oldGuides, oldOwn)) }
            val new = SkillDrafter(model).let { if (repair) it.repair(input, own.get("mine")!!, GuideCatalog.withPersonal(guides, own)) else it.draft(input, own, GuideCatalog.withPersonal(guides, own)) }
            assertEquals("$repair $said", old.toString(), new.toString())
            assertEquals(oldModel.system, model.system)
            assertEquals(oldModel.requests.map { it.toString() }, model.requests.map { it.toString() })
            results.merge(new.toString().take(24), 1, Int::plus)
            val visited = setOf("shop.example.com")
            assertEquals(OldRepair.keep(mine, said), SkillRepair.keep(mine, said))
            assertEquals(OldRepair.stranger(mine, said, visited), SkillRepair.stranger(mine, said, visited))
            assertEquals(OldRepair.stumbled(events, "early", tools), SkillRepair.stumbled(events, "early", tools))
            assertEquals(OldRedactor.literals(goal, listOf(answer)), SkillRedactor.literals(goal, listOf(answer)))
            assertEquals(OldRedactor.scrubNumbers(said, setOf("42")), SkillRedactor.scrubNumbers(said, setOf("42")))
        }
        assertTrue("$results", results.size > 6)
    }
}
