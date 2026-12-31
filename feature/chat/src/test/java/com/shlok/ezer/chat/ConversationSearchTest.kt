package com.shlok.ezer.chat

import com.shlok.ezer.chat.ChatTarget
import com.shlok.ezer.chat.ui.ChatCopy
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.AttachedPage
import com.shlok.ezer.core.engine.agent.talk.AttachmentLines
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConversationSearchTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun summary(id: String, title: String, updatedAt: Long = 0L, pinnedAt: Long? = null) =
        ConversationSummary(id, title, updatedAt, pinnedAt)

    private fun hits(store: ConversationStore, query: String, candidates: List<ConversationSummary> = store.list()) =
        runBlocking { store.search.search(query, candidates) }

    private fun ids(store: ConversationStore, query: String) =
        hits(store, query).hits.map { it.id }

    @Test fun titleMatchesNeedsEveryTermInTitle() {
        val store = ConversationStore(tmp.newFolder())
        val all = listOf(summary("a", "Denver travel plan"), summary("b", "Denver"), summary("c", "travel"))
        assertEquals(listOf("a"), store.search.titleMatches("Denver plan", all).map { it.id })
        assertEquals(emptyList<String>(), store.search.titleMatches("Denver meeting", all).map { it.id })
    }

    @Test fun termsOfSplitsOnWhitespaceAndDropsBlanks() {
        assertEquals(listOf("Denver", "museum"), ConversationSearch.termsOf("  Denver\t museum  "))
        assertEquals(emptyList<String>(), ConversationSearch.termsOf("   "))
        assertEquals(8, ConversationSearch.termsOf((1..12).joinToString(" ")).size)
        assertEquals(listOf("Denver", "museum"), ConversationSearch.termsOf("Denver\u3000museum"))
        assertEquals(listOf("a", "b"), ConversationSearch.termsOf("a\u00A0b"))
        assertEquals(listOf("foo", "bar"), ConversationSearch.termsOf("foo foo bar"))
    }

    @Test fun fullWidthSpaceAndNbspSeparateTerms() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Denver museum", "very good", "succeeded"))
        assertEquals(listOf("a"), ids(store, "Denver\u3000museum"))
        assertEquals(listOf("a"), ids(store, "Denver\u00A0museum"))
    }

    
    @Test fun searchesOnlyWhatTheChatPageShows() {
        val store = ConversationStore(tmp.newFolder())
        val withFile = AttachmentLines.compose("look over this contract", listOf("/workspace/inbox/contract.pdf" to "2 KB"))
        val onPage = AttachedPage.compose(AttachedPage.Page("https://example.com/a", "Some page", "highlighted"), "what does this say")
        val quoting = QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Ezer, "drizzle"), "and Friday")
        store.append("a", Turn(withFile, "okay", "succeeded", result = "done"))
        store.append("b", Turn(onPage, "about the weather", "succeeded"))
        store.append("c", Turn("check the weather", "sunny", "succeeded", steers = listOf(quoting)))
        store.append("d", Turn(UserScreenMessage.compose("s1", "what does this button do"), "it is settings", "succeeded"))
        store.append("e", Turn(AttachmentLines.compose("", listOf("/workspace/inbox/IMG_0001.jpg" to "2 MB")), "got it", "succeeded"))
        store.setTitle("e", "photo")
        val shown = store.list().map { it.copy(title = ChatCopy.plainTitle(it.title)) }
        fun found(q: String) = hits(store, q, shown).hits.map { it.id }
        for (q in listOf("workspace", "inbox", "KB", "Attachment", "done", "browser", "Title", "End of page", "Quoting", "https", "screen", "IMG", "jpg")) {
            assertEquals(q, emptyList<String>(), found(q))
        }
        assertEquals(listOf("a"), found("contract.pdf"))
        assertEquals(listOf("b"), found("example.com"))
        assertEquals(listOf("b"), found("highlighted"))
        assertEquals(listOf("c"), found("drizzle"))
        assertEquals(listOf("c"), found("Friday"))
    }

    
    @Test fun aFirstMessageWithoutWordsDoesNotHideLaterSnippets() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn(AttachmentLines.compose("", listOf("/workspace/inbox/a.jpg" to "2 MB")), "got it", "succeeded"))
        store.append("a", Turn("what flower is in this photo", "a rose", "succeeded"))
        store.setTitle("a", "photo")
        val hit = hits(store, "photo").hits.single()
        assertTrue(hit.inTitle)
        assertEquals("what flower is in this photo", hit.snippet)

        store.append("b", Turn(AttachmentLines.compose("", listOf("/workspace/inbox/contract.pdf" to "20 KB")), "got it", "succeeded"))
        store.setTitle("b", "contract.pdf")
        assertEquals(null, hits(store, "contract").hits.single().snippet)
    }

    @Test fun findsBodyTextAcrossTurns() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("book tickets", "the captcha keeps failing", "failed"))
        store.append("b", Turn("check the weather", "sunny tomorrow", "succeeded"))

        val found = hits(store, "captcha")
        assertEquals(listOf("a"), found.hits.map { it.id })
        assertFalse(found.hits.single().inTitle)
        assertNotNull(found.hits.single().snippet)
    }

    @Test fun searchesSteersAndAssistantAnswers() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("tickets", "already bought", "succeeded", steers = listOf("make it a window seat")))
        assertEquals(listOf("a"), ids(store, "window"))
        assertEquals(listOf("a"), ids(store, "bought"))
    }

    @Test fun everyTermMustAppearButTheyMayBeInDifferentPlaces() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("look up Denver", "museum is crowded", "succeeded"))
        store.append("b", Turn("look up Denver", "nice weather", "succeeded"))
        assertEquals(listOf("a"), ids(store, "Denver museum"))
        assertEquals(emptyList<String>(), ids(store, "Denver Boston"))
    }

    @Test fun ignoresCase() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Book a FLIGHT", "Done", "succeeded"))
        assertEquals(listOf("a"), ids(store, "flight"))
        assertEquals(listOf("a"), ids(store, "FLIGHT"))
    }

    @Test fun ranksTitleHitsBeforeBodyHits() {
        val store = ConversationStore(tmp.newFolder())
        store.append("title", Turn("other", "other", "succeeded"))
        store.rename("title", "apple")
        store.append("body", Turn("other", "apple", "succeeded"))
        store.rename("body", "banana")
        val all = store.list()
        val found = hits(store, "apple", all)
        assertEquals("title", found.hits.first().id)
        assertTrue(found.hits.first().inTitle)
    }

    @Test fun newerWinsWhenScoresTie() {
        val store = ConversationStore(tmp.newFolder())
        store.append("old", Turn("ask", "both mention grapes", "succeeded"))
        store.append("new", Turn("ask", "both mention grapes", "succeeded"))
        val all = listOf(summary("old", "ask", updatedAt = 1L), summary("new", "ask", updatedAt = 2L))
        assertEquals(listOf("new", "old"), hits(store, "grapes", all).hits.map { it.id })
    }

    @Test fun pinnedBreaksTies() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("ask", "apple", "succeeded"))
        store.append("b", Turn("ask", "apple", "succeeded"))
        val plain = summary("a", "ask", updatedAt = 5L)
        val pinned = summary("b", "ask", updatedAt = 5L, pinnedAt = 7L)
        assertEquals(listOf("b", "a"), hits(store, "apple", listOf(plain, pinned)).hits.map { it.id })
    }

    @Test fun snippetKeepsContextAndMarksTruncation() {
        val store = ConversationStore(tmp.newFolder())
        val text = "start" + "x".repeat(200) + "needle" + "y".repeat(200)
        store.append("a", Turn("ask", text, "succeeded"))
        val snippet = hits(store, "needle").hits.single().snippet.orEmpty()
        assertTrue(snippet.contains("needle"))
        assertTrue(snippet.startsWith("…"))
        assertTrue(snippet.endsWith("…"))
    }

    @Test fun snippetDoesNotRepeatTheTitleWhenTitleIsTheFirstMessage() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("buy milk", "okay", "succeeded"))
        store.rename("a", "buy milk")
        assertNull(hits(store, "milk").hits.single().snippet)
    }

    
    @Test fun snippetShowsTheFirstMessageWhenTheTitleDiffersFromIt() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("plan my Kyoto trip route", "okay", "succeeded"))
        store.setTitle("a", "Kyoto trip")
        assertEquals("plan my Kyoto trip route", hits(store, "Kyoto").hits.single().snippet)

        store.append("b", Turn("buy milk\nand some eggs", "okay", "succeeded"))
        val shown = store.list().map { it.copy(title = ChatCopy.plainTitle(it.title)) }
        assertNull(hits(store, "milk", shown).hits.single().snippet)
    }

    @Test fun snippetDoesNotSplitEmoji() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("ask", "😀".repeat(60) + "needle", "succeeded"))
        val snippet = hits(store, "needle").hits.single().snippet.orEmpty()
        assertFalse(hasLoneSurrogate(snippet))
    }

    @Test fun draftWithoutFileMatchesTitleOnly() {
        val store = ConversationStore(tmp.newFolder())
        val draft = summary("draft", "an unsent draft", updatedAt = 0L)
        assertEquals(listOf("draft"), hits(store, "draft", listOf(draft)).hits.map { it.id })
        assertEquals(emptyList<String>(), hits(store, "body", listOf(draft)).hits.map { it.id })
    }

    @Test fun corruptFileDoesNotStopTitleSearch() {
        val dir = tmp.newFolder()
        File(dir, "a.json").writeText("{ not json")
        val store = ConversationStore(dir)
        val all = listOf(summary("a", "broken chat", updatedAt = 1L))
        assertEquals(listOf("a"), hits(store, "broken", all).hits.map { it.id })
        assertEquals(emptyList<String>(), hits(store, "body", all).hits.map { it.id })
    }

    @Test fun cacheReReadsOnlyWhenUpdatedAtChanges() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("old question", "old answer", "succeeded"))
        val stale = summary("a", "old question", updatedAt = 1L)
        assertEquals(emptyList<String>(), hits(store, "updated", listOf(stale)).hits.map { it.id })

        store.append("a", Turn("updated", "new answer", "succeeded"))
        assertEquals(emptyList<String>(), hits(store, "updated", listOf(stale)).hits.map { it.id })
        val fresh = summary("a", "old question", updatedAt = 2L)
        assertEquals(listOf("a"), hits(store, "updated", listOf(fresh)).hits.map { it.id })
    }

    @Test fun clearDropsCachedBodies() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("old question", "old answer", "succeeded"))
        val stale = summary("a", "old question", updatedAt = 1L)
        assertEquals(emptyList<String>(), hits(store, "updated", listOf(stale)).hits.map { it.id })

        store.append("a", Turn("updated", "new answer", "succeeded"))
        assertEquals(emptyList<String>(), hits(store, "updated", listOf(stale)).hits.map { it.id })
        store.search.clear()
        assertEquals(listOf("a"), hits(store, "updated", listOf(stale)).hits.map { it.id })
    }

    @Test fun emptyQueryMatchesNothing() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("ask", "reply", "succeeded"))
        assertTrue(hits(store, "   ").hits.isEmpty())
        assertTrue(store.search.titleMatches("   ", store.list()).isEmpty())
    }

    @Test fun bodyHitsCarryTheMessageTarget() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("tickets", "already bought", "succeeded", steers = listOf("make it a window seat")))
        assertEquals(ChatTarget.Message(0, null), hits(store, "tickets").hits.single().target)
        assertEquals(ChatTarget.Message(0, 0), hits(store, "window").hits.single().target)
        assertEquals(ChatTarget.Status(0), hits(store, "bought").hits.single().target)
    }

    @Test fun replyHitsCarryTheSteerReplyTarget() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("tickets", "finished", "succeeded", steers = listOf("make it a window seat"), finishedReplies = listOf("adjusting")))
        store.append("b", Turn("refund", "finished", "succeeded", steers = listOf("never mind"), interruptedReplies = listOf("an interrupted reply")))
        assertEquals(ChatTarget.Reply(0, 0, interrupted = false), hits(store, "adjusting").hits.single().target)
        assertEquals(ChatTarget.Reply(0, 0, interrupted = true), hits(store, "interrupted").hits.single().target)
    }

    @Test fun targetPointsAtTheTurnThatMatched() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("first", "alpha", "succeeded"))
        store.append("a", Turn("second", "beta", "succeeded"))
        store.append("a", Turn("third", "gamma", "succeeded"))
        assertEquals(ChatTarget.Message(2, null), hits(store, "third").hits.single().target)
        assertEquals(ChatTarget.Status(1), hits(store, "beta").hits.single().target)
    }

    @Test fun titleOnlyHitsHaveNoTarget() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("the text lacks that word", "answer", "succeeded"))
        store.rename("a", "apple")
        assertNull(hits(store, "apple").hits.single().target)
        assertNull(store.search.titleMatches("apple", store.list()).single().target)
    }

    private fun hasLoneSurrogate(s: String): Boolean = s.withIndex().any { (i, c) ->
        (c.isHighSurrogate() && (i + 1 >= s.length || !s[i + 1].isLowSurrogate())) ||
            (c.isLowSurrogate() && (i == 0 || !s[i - 1].isHighSurrogate()))
    }
}
