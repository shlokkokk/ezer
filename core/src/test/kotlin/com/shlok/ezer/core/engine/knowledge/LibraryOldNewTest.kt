package com.shlok.ezer.core.engine.knowledge

import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.skills.SkillOrigin
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.learn.knowledge.AppCandidates as OldCandidates
import com.shlok.ezer.core.learn.knowledge.AppKindLookup as OldLookup
import com.shlok.ezer.core.learn.knowledge.ChannelAdvisor as OldAdvisor
import com.shlok.ezer.core.learn.knowledge.ChannelFacts as OldFacts
import com.shlok.ezer.core.learn.knowledge.GuideCatalog as OldCatalog
import com.shlok.ezer.core.learn.knowledge.KnowledgeStore as OldStore
import com.shlok.ezer.core.learn.skills.InMemoryPersonalSkills as OldOwn
import com.shlok.ezer.core.learn.skills.PersonalSkill as OldSkill
import com.shlok.ezer.core.learn.skills.SkillOrigin as OldOrigin
import com.shlok.ezer.core.learn.skills.SkillStatus as OldStatus
import com.shlok.ezer.core.engine.skills.InMemoryPersonalSkills
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The same questions by chance to the old and the new library, over the guides that come with the app and skills of the user's own. */
class LibraryOldNewTest {
    private val oldGuides = OldCatalog.loadBundled()
    private val guides = GuideCatalog.loadBundled()
    private val oldEntries = OldStore.loadBundled()
    private val entries = KnowledgeStore.loadBundled()
    private val names = entries.flatMap { listOf(it.name, it.display) + it.aliases }.distinct()
    private val packages = entries.flatMap { it.packages }.distinct()
    private val hosts = entries.flatMap { it.domains }.distinct()
    private val fill = listOf("open", "go to", "please", "a", "the", "app", "website", "and send", "photo", "alarm", "music", "mail", "2", "browser", "メール", "in", "note", "notes", "text messages", ",", ".", "'s", "lite", "pro")

    private fun Random.task(glued: Boolean = nextInt(6) == 0) = List(nextInt(1, 8)) { if (nextInt(3) == 0) names.random(this) else fill.random(this) }
        .joinToString(if (glued) "" else " ").let { if (nextBoolean()) it.lowercase() else it }

    private fun Random.phone() = List(nextInt(8)) { packages.random(this) to if (nextInt(4) == 0) fill.random(this) else names.random(this) + if (nextInt(5) == 0) " Lite" else "" }.distinctBy { it.first }

    @Test fun theGuidesAreTheSame() {
        assertEquals(oldEntries.map { it.toString() }, entries.map { it.toString() })
        assertTrue(entries.size > 10)
        assertEquals(oldGuides.items.map { it.toString() }, guides.items.map { it.toString() })
        assertEquals(oldGuides.runnableScripts().toList(), guides.runnableScripts().toList().sorted())
        val (old, new) = oldGuides.scriptFiles() to guides.scriptFiles()
        assertEquals(old.keys.toList(), new.keys.toList())
        old.forEach { (path, bytes) -> assertArrayEquals(path, bytes, new[path]) }
        assertEquals(oldGuides.hasSiteCommands(), guides.hasSiteCommands())
        assertEquals(oldGuides.carefulApps(), guides.carefulApps())
        for (host in hosts + "nowhere.example") {
            assertEquals(host, oldGuides.sitePace(host), guides.sitePace(host))
            assertEquals(host, oldGuides.siteCommands(host).map { it.toString() }, guides.siteCommands(host).map { it.toString() })
        }
        for (name in packages + "none") assertEquals(name, oldGuides.appPace(name), guides.appPace(name))
    }

    @Test fun aTaskFindsTheSameAppsAndGuides() = runTest {
        val r = Random(21)
        val (oldStore, store) = OldStore(oldEntries) to KnowledgeStore(entries)
        repeat(4_000) {
            val glued = r.nextInt(6) == 0
            val (text, phone) = r.task(glued) to r.phone()
            val why = "$text $phone"
            val holders = phone.map { it.first }.shuffled(r).take(r.nextInt(5))
            val covered = phone.map { it.first }.filter { r.nextInt(5) == 0 }.toSet()
            val others = List(r.nextInt(2)) { names.random(r) }
            val old = OldCandidates.resolve(text, phone, OldLookup { holders }.takeIf { holders.size != 1 }, covered, others)
            val new = AppCandidates.resolve(text, phone, AppKindLookup { holders }.takeIf { holders.size != 1 }, covered, others)
            assertEquals(why, old.map { it.toString() }, new.map { it.toString() })
            assertEquals(why, OldCandidates.line(old), AppCandidates.line(new))

            // The old way took "open mapsco" for "open maps".
            if (glued) return@repeat
            val (oldFound, found) = oldStore.matchTask(text, 4, phone) to store.matchTask(text, 4, phone)
            assertEquals(why, oldFound.map { it.name to it.surface.name }, found.map { it.name to it.surface.name })
            val (sites, web, stopped) = Triple(hosts.shuffled(r).take(3).toSet(), r.nextBoolean(), hosts.shuffled(r).take(2).toSet())
            assertEquals(
                why,
                OldAdvisor.line(oldFound, oldGuides, OldFacts(phone.map { it.first }.toSet(), sites, web, stopped))?.replace(" — ", ": "),
                ChannelAdvisor.line(found, guides, ChannelFacts(phone.map { it.first }.toSet(), sites, web, stopped)),
            )
        }
        for (name in packages) assertEquals(name, oldStore.byPackage(name).toString(), store.byPackage(name).toString())
        for (host in hosts.flatMap { listOf(it, "www.$it", "m.$it", "x$it") }) assertEquals(host, oldStore.byDomain(host).toString(), store.byDomain(host).toString())
    }

    private fun Random.skillText(name: String) = when (nextInt(8)) {
        0 -> "no header at all"
        1 -> "---\nname: \n---\nbody"
        else -> buildString {
            append("---\nname: $name\n")
            if (this@skillText.nextInt(4) > 0) append("display: ${names.random(this@skillText)}\n")
            append("description: ${task()}\n")
            if (this@skillText.nextBoolean()) append("apps: [${names.random(this@skillText)}, ${packages.random(this@skillText)}]\n")
            if (this@skillText.nextBoolean()) append("domains: ${hosts.random(this@skillText)}\n")
            if (this@skillText.nextBoolean()) append("aliases: [${fill.random(this@skillText)}, memo]\n")
            append("---\n## Steps\n${task()}\n" + "long ".repeat(if (this@skillText.nextInt(6) == 0) 3_000 else 1))
        }
    }

    @Test fun theUsersOwnSkillsAreReadAsBefore() {
        val r = Random(22)
        repeat(150) {
            val (oldOwn, own) = OldOwn() to InMemoryPersonalSkills()
            val (old, new) = OldCatalog.withPersonal(oldGuides, oldOwn) to GuideCatalog.withPersonal(guides, own)
            repeat(r.nextInt(1, 7)) { n ->
                val name = if (r.nextInt(5) == 0) guides.items.random(r).name.takeIf { ':' !in it }!! else "own-$n"
                val text = r.skillText(name)
                val status = SkillStatus.entries.random(r)
                val from = when (r.nextInt(4)) { 0 -> PersonalSkill.SOURCE_IMPORTED; 1 -> "demonstrated"; else -> "learned" }
                val plain = r.nextBoolean()
                val origin = SkillOrigin("github", url = "https://github.com/o/r", importedAt = 5, manualOnly = r.nextInt(4) == 0, format = if (plain) SkillOrigin.FORMAT_EZER else SkillOrigin.FORMAT_STANDARD)
                    .takeIf { from == PersonalSkill.SOURCE_IMPORTED && r.nextInt(5) > 0 }
                val oldOrigin = origin?.let { OldOrigin(it.kind, url = it.url, importedAt = 5, manualOnly = it.manualOnly, format = it.format) }
                own.put(PersonalSkill(name, text, status, "teach:x", null, n.toLong(), emptyList(), source = from, origin = origin))
                oldOwn.put(OldSkill(name, text, OldStatus.valueOf(status.name), "teach:x", null, n.toLong(), emptyList(), source = from, origin = oldOrigin))
            }
            assertEquals(old.items.map { it.toString() }, new.items.map { it.toString() })
            for (info in new.items.filter { it.kind == PERSONAL_KIND } + new.items.shuffled(r).take(3)) {
                val was = old.items.first { it.kind == info.kind && it.name == info.name }
                assertEquals(old.fullText(was), new.fullText(info))
                assertEquals(old.scriptSource(was), new.scriptSource(info))
                assertEquals(old.skillPlaces(info.name).toString(), new.skillPlaces(info.name).toString())
            }
            repeat(20) {
                val asked = listOf("", "", "personal:", "app:", "skill:", "x:").random(r) + (own.list().map { it.name } + guides.items.random(r).name + "none").random(r)
                val file = listOf(null, null, "SKILL.md", "./SKILL.md", "other.md", " ").random(r)
                val among = listOf(null, SKILL_KINDS, KNOWLEDGE_KINDS).random(r)
                val note = toolsNote(r.nextBoolean())
                assertEquals("$asked $file", old.view(asked, file, note, among).toString(), new.view(asked, file, note, among).toString())
                val query = r.task()
                val least = r.nextInt(3)
                assertEquals(query, old.find(query, minScore = least, among = among).map { it.name }, new.find(query, minScore = least, among = among).map { it.name })
            }
        }
    }
}
