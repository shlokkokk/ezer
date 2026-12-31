package com.shlok.ezer.core.engine.knowledge

import com.shlok.ezer.core.learn.knowledge.AppKnowledgeDraft as OldDraft
import com.shlok.ezer.core.learn.knowledge.AppKnowledgeStage as OldStage
import com.shlok.ezer.core.learn.knowledge.AppKnowledgeTrial as OldTrial
import com.shlok.ezer.core.learn.knowledge.ChannelAdvisor as OldAdvisor
import com.shlok.ezer.core.learn.knowledge.ChannelFacts as OldFacts
import com.shlok.ezer.core.learn.knowledge.FrontMatter as OldFrontMatter
import com.shlok.ezer.core.learn.knowledge.KnowledgeEntry as OldEntry
import com.shlok.ezer.core.learn.knowledge.SiteMatch as OldSiteMatch
import com.shlok.ezer.core.learn.knowledge.Surface as OldSurface
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class KnowledgeOldNewTest {

    @Test
    fun `2000 fixed seed random calls match old knowledge behavior`() {
        val rng = Random(20261227)
        val hosts = listOf(
            "www.example.com", "sub.example.com", "mail.google.com", "shop.test.org",
            "other.io", "EXAMPLE.COM", "", "www.www.example.com",
        )
        val domainsList = listOf(
            listOf("example.com"),
            listOf("sub.example.com", "example.com"),
            listOf("google.com", "mail.google.com"),
            listOf("test.org"),
            listOf(""),
        )

        var calls = 0
        repeat(700) {
            val h = hosts[rng.nextInt(hosts.size)]
            val d = domainsList[rng.nextInt(domainsList.size)]
            assertEquals("SiteMatch.score mismatch for $h $d", OldSiteMatch.score(h, d), SiteMatch.score(h, d))
            calls++
        }

        repeat(500) {
            val key = "k${rng.nextInt(10)}"
            val v1 = "v${rng.nextInt(100)}"
            val v2 = "w${rng.nextInt(100)}"
            val md = "---\n$key: \"$v1\"\nlist: [$v1, $v2]\n---\nBody $v1"
            assertEquals("FrontMatter.parse mismatch", OldFrontMatter.parse(md), FrontMatter.parse(md))
            calls++
        }

        repeat(400) {
            val good = rng.nextBoolean()
            val lesson = rng.nextBoolean()
            val stageIdx = rng.nextInt(4)
            val outcomes = List(rng.nextInt(4)) { rng.nextBoolean() }
            val oldD = OldDraft("id", "app", "pkg", "- fact.", "r", OldStage.entries[stageIdx], 1L, outcomes, lesson)
            val newD = AppKnowledgeDraft("id", "app", "pkg", "- fact.", "r", AppKnowledgeStage.entries[stageIdx], 1L, outcomes, lesson)
            val oldNext = OldTrial.next(oldD, good)
            val newNext = AppKnowledgeTrial.next(newD, good)
            assertEquals("AppKnowledgeTrial.next stage mismatch", oldNext.stage.name, newNext.stage.name)
            assertEquals("AppKnowledgeTrial.next outcomes mismatch", oldNext.trialOutcomes, newNext.trialOutcomes)
            calls++
        }

        repeat(400) {
            val installed = rng.nextBoolean()
            val webAvail = rng.nextBoolean()
            val loggedIn = rng.nextBoolean()
            val oldEntry = OldEntry(
                "notes", "Notes", OldSurface.Android, listOf("com.example.notes"),
                listOf("notes.example.com"), emptyList(), "com.example.notes", "desc", "body",
            )
            val newEntry = KnowledgeEntry(
                "notes", "Notes", Surface.Android, listOf("com.example.notes"),
                listOf("notes.example.com"), emptyList(), "com.example.notes", "desc", "body",
            )
            val oldFacts = OldFacts(
                installed = if (installed) setOf("com.example.notes") else emptySet(),
                loggedInSites = if (loggedIn) setOf("notes.example.com") else emptySet(),
                webAvailable = webAvail,
            )
            val newFacts = ChannelFacts(
                installed = oldFacts.installed,
                loggedInSites = oldFacts.loggedInSites,
                webAvailable = oldFacts.webAvailable,
            )
            // Bug 4 fix intentionally replaces U+2014 em dash with ": ".
            val expected = OldAdvisor.line(listOf(oldEntry), null, oldFacts)?.replace(" \u2014 ", ": ")
            val actual = ChannelAdvisor.line(listOf(newEntry), null, newFacts)
            assertEquals("ChannelAdvisor.line mismatch", expected, actual)
            calls++
        }

        assert(calls >= 2000)
    }
}
