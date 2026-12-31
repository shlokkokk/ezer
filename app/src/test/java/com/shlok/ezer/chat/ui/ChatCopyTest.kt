package com.shlok.ezer.chat.ui

import com.shlok.ezer.chat.BranchOrigin
import com.shlok.ezer.chat.ConversationSummary
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.core.model.usage.TaskCost
import com.shlok.ezer.i18n.ScreenCopy
import com.shlok.ezer.settings.ui.SandboxCopy
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.ui.components.Page
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatCopyTest {
    @get:Rule val texts = EnglishStrings()

    
    @Test fun recommendationSeedsAreAlarmsAndSchedule() {
        assertEquals(listOf(ChatCopy.ExampleKind.Alarm, ChatCopy.ExampleKind.Schedule), ChatCopy.examples.map { it.kind })
        assertEquals(ChatCopy.examples.map { it.title to it.prompt }, ChatCopy.recommendationSeeds())
    }

    
    @Test fun promosStartWithGithubStar() {
        val promos = ChatCopy.promos
        assertEquals(4, promos.size)
        assertEquals(ChatCopy.ExampleKind.Web, promos.first().kind)
        assertTrue(promos.first().prompt.contains("https://github.com/shlokkokk/Ezer"))
        promos.forEach { assertTrue(it.title.isNotBlank() && it.prompt.isNotBlank()) }
    }

    @Test fun taskCostShowsTwoDecimalPlaces() {
        assertEquals("Est. $1.20", ChatTokensCopy.cost(TaskCost("1.2", "1.2")))
        assertEquals("Est. $0.00", ChatTokensCopy.cost(TaskCost("0.001", "0.004")))
        assertEquals("Est. $0.01–$0.02", ChatTokensCopy.cost(TaskCost("0.005", "0.015")))
    }

    
    @Test fun branchTitleKeepsTheSuffixWhenTruncating() {
        val suffix = " · branch"
        val long = "abcdefghijklmnopqrstuvwxy"
        val title = ChatCopy.branchTitle(long, suffix)
        assertTrue(title.endsWith(suffix))
        assertEquals(24, title.length)
        assertEquals("short title$suffix", ChatCopy.branchTitle("short title", suffix))
        val emoji = ChatCopy.branchTitle("😀".repeat(21), suffix)
        assertTrue(emoji.endsWith(suffix))
        assertFalse(emoji.dropLast(suffix.length).lastOrNull()?.isHighSurrogate() ?: false)
    }

    @Test fun titleIsTheFirstLineOfTheFirstMessage() {
        val first = Exchange("check train times\nAttachment:/workspace/inbox/a.pdf(1 KB)", emptyList(), ExchangeStatus.Working, live = true)
        assertEquals("check train times", ChatCopy.title(listOf(first, first.copy(goal = "check again"))))
        assertEquals("", ChatCopy.title(emptyList()))
        assertEquals("Photo", ChatCopy.title(listOf(first.copy(goal = "Attachment:/workspace/inbox/a.jpg(1 KB)"))))
        assertEquals("a.pdf", ChatCopy.plainTitle("Attachment:/workspace/inbox/a.pdf(1 KB)"))
        assertEquals(ScreenCopy.TAG, ChatCopy.plainTitle("[[screen:s1]]"))
        val paged = com.shlok.ezer.core.engine.agent.talk.AttachedPage.compose(com.shlok.ezer.core.engine.agent.talk.AttachedPage.Page("https://a.example/", "page no."), "pick one\nsecond line")
        assertEquals("pick one", ChatCopy.plainTitle(paged))
        val asked = "check up " + com.shlok.ezer.core.engine.miniapp.PageValues.mark("milk") + " price"
        assertEquals("check up milk price", ChatCopy.plainTitle(asked))
        assertEquals("check up milk price", ScreenCopy.plain(asked))
    }

    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(y: Int, mo: Int, d: Int, h: Int = 12, mi: Int = 0) =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    @Test fun drawerListsRunningThenRecent() {
        val now = at(2026, 10, 27, 15)
        val all = listOf(
            ConversationSummary("a", "Sichuan food nearby", at(2026, 10, 27, 14)),
            ConversationSummary("b", "high-speed train ticket for tomorrow", at(2026, 10, 26)),
            ConversationSummary("c", "PDF key points", at(2026, 10, 26)),
        )
        val current = CurrentConversation("a", running = true, title = "Sichuan food nearby", subtitle = "using the takeout app")
        val s = drawerSections(
            all, current, others = listOf("c", "d"), otherTitle = { if (it == "d") "the second task" else null },
            now = now, zone = zone,
        )
        assertEquals(listOf("a", "c", "d"), s.running.map { it.id })
        assertEquals(listOf("Sichuan food nearby", "PDF key points", "the second task"), s.running.map { it.title })
        assertEquals("using the takeout app", s.running.first().subtitle)
        assertTrue(s.running.first().current)
        assertEquals(listOf("b"), s.recent.map { it.id })
        assertEquals("", s.recent.single().subtitle)
    }

    
    @Test fun drawerListsPinnedAboveRecent() {
        val all = listOf(
            ConversationSummary("a", "one", 40L),
            ConversationSummary("b", "two", 30L, pinnedAt = 100L),
            ConversationSummary("c", "three", 20L),
            ConversationSummary("d", "four", 10L, pinnedAt = 200L),
            ConversationSummary("e", "five", 5L, pinnedAt = 300L),
        )
        val s = drawerSections(all, CurrentConversation("a", false, "one", ""), others = listOf("e"), { null }, now = 0L, zone = zone)
        assertEquals(listOf("e"), s.running.map { it.id })
        assertTrue(s.running.single().pinned)
        assertEquals(listOf("d", "b"), s.pinned.map { it.id })
        assertTrue(s.pinned.all { it.pinned })
        assertEquals(listOf("a", "c"), s.recent.map { it.id })
        assertTrue(s.recent.none { it.pinned })
        val unpinned = drawerSections(all.map { if (it.id == "b") it.copy(pinnedAt = null) else it }, CurrentConversation("a", false, "one", ""), emptyList(), { null }, 0L, zone)
        assertEquals(listOf("e", "d"), unpinned.pinned.map { it.id })
        assertEquals(listOf("a", "b", "c"), unpinned.recent.map { it.id })
    }

    
    @Test fun drawerMarksConversationsStartedFromAPage() {
        val page = com.shlok.ezer.chat.PageOrigin("https://shop.example.com/s?k=1", "shop.example.com", "search")
        val all = listOf(ConversationSummary("a", "one", 0L, page = page), ConversationSummary("b", "two", 0L), ConversationSummary("c", "three", 0L, page = page))
        val s = drawerSections(all, CurrentConversation("x", false, "", ""), others = listOf("c"), { null }, now = 0L, zone = zone)
        assertEquals(listOf("shop.example.com", null), s.recent.map { it.site })
        assertEquals("shop.example.com", s.running.single().site)
    }

    
    @Test fun drawerMarksBranchedConversations() {
        val origin = BranchOrigin("parent", 1, afterTurn = true, at = 5L)
        val all = listOf(ConversationSummary("a", "one", 0L, branchOf = origin), ConversationSummary("b", "two", 0L))
        val s = drawerSections(all, CurrentConversation("x", false, "", ""), emptyList(), { null }, now = 0L, zone = zone)
        assertEquals(listOf(true, false), s.recent.map { it.branch })
    }

    
    @Test fun drawerListsUnsavedCurrentConversationAsRunning() {
        val fresh = drawerSections(emptyList(), CurrentConversation(null, true, "", "handling"), emptyList(), { null }, 0L, zone)
        assertEquals("New chat", fresh.running.single().title)
        assertTrue(fresh.running.single().enabled)
    }

    
    @Test fun drawerHidesArchivedExceptCurrentAndRunning() {
        val all = listOf(
            ConversationSummary("a", "one", 30L),
            ConversationSummary("b", "two", 20L, archivedAt = 5L),
            ConversationSummary("c", "three", 10L, archivedAt = 6L),
            ConversationSummary("d", "four", 5L, archivedAt = 7L),
        )
        val s = drawerSections(all, CurrentConversation("a", false, "one", ""), others = listOf("d"), { null }, now = 0L, zone = zone)
        assertEquals(listOf("d"), s.running.map { it.id })
        assertTrue(s.running.single().archived)
        assertEquals(listOf("a"), s.recent.map { it.id })
        assertTrue(s.recent.none { it.archived })
        val cur = drawerSections(all, CurrentConversation("b", false, "two", ""), emptyList(), { null }, now = 0L, zone = zone)
        assertEquals(listOf("a", "b"), cur.recent.map { it.id })
        assertTrue(cur.recent.last().archived)
        assertTrue(cur.recent.last().current)
        val plain = drawerSections(all.map { it.copy(archivedAt = null) }, CurrentConversation("a", false, "one", ""), emptyList(), { null }, 0L, zone)
        assertEquals(listOf("a", "b", "c", "d"), plain.recent.map { it.id })
    }

    
    @Test fun drawerSelectableIdsFollowTheView() {
        val sections = DrawerSections(
            running = listOf(DrawerConversation("a", "one", "", running = true, current = true, enabled = true)),
            recent = listOf(
                DrawerConversation("b", "two", "", running = false, current = false, enabled = true),
                DrawerConversation(null, "new chat", "", running = false, current = false, enabled = true),
            ),
        )
        val archived = listOf(DrawerConversation("c", "three", "", running = false, current = false, enabled = true, archived = true))
        assertEquals(setOf("a", "b"), drawerSelectableIds(sections, archived, archivedView = false))
        assertEquals(setOf("c"), drawerSelectableIds(sections, archived, archivedView = true))
    }

    @Test fun searchSelectionUsesOnlyHitsAndOffersTheMatchingArchiveAction() {
        val current = CurrentConversation("recent-1", false, "current chat", "")
        val recent = (1..51).map { ConversationSummary("recent-$it", "history $it", 100L - it) }
        val archived = ConversationSummary("archived", "old archive", 1L, archivedAt = 2L)
        val sections = drawerSections(recent + archived, current, emptyList(), { null }, now = 100L)
        val archivedRow = drawerEntry(archived, current.id, running = false, time = "")
        val oldest = drawerEntry(recent.last(), current.id, running = false, time = "")
        val results = DrawerSearch(listOf(archivedRow, oldest), searching = false)

        val normalIds = drawerSelectableIds(sections, listOf(archivedRow), archivedView = false)
        assertTrue(current.id in normalIds)
        assertFalse(archived.id in normalIds)
        assertFalse(recent.last().id in normalIds)
        assertEquals(setOf(archived.id), drawerSelectableIds(sections, listOf(archivedRow), archivedView = true))
        val searchIds = drawerSelectableIds(sections, listOf(archivedRow), archivedView = false, search = results)
        assertEquals(setOf(archived.id, recent.last().id), searchIds)
        assertEquals(true, results.selectedArchiveState(setOf(archived.id), SearchArchiveFilter.All))
        assertEquals(false, results.selectedArchiveState(setOf(recent.last().id), SearchArchiveFilter.All))
        assertNull(results.selectedArchiveState(searchIds, SearchArchiveFilter.All))
        assertTrue(drawerSelectableIds(sections, listOf(archivedRow), false, results.copy(hits = emptyList())).isEmpty())
    }

    
    @Test fun drawerSearchCandidatesFilterByArchiveState() {
        val all = listOf(
            ConversationSummary("a", "Attachment:/workspace/inbox/a.pdf(1 KB)", 3L),
            ConversationSummary("b", "two", 2L, archivedAt = 1L),
            ConversationSummary("c", "three", 1L),
        )
        val deleted = setOf("c")
        assertEquals(listOf("a", "b"), drawerSearchCandidates(all, deleted, SearchArchiveFilter.All).map { it.id })
        assertEquals(listOf("a"), drawerSearchCandidates(all, deleted, SearchArchiveFilter.Active).map { it.id })
        assertEquals(listOf("b"), drawerSearchCandidates(all, deleted, SearchArchiveFilter.Archived).map { it.id })
        assertEquals("a.pdf", drawerSearchCandidates(all, deleted, SearchArchiveFilter.All).first().title)
    }

    private fun archivedRow(id: String, archivedAt: Long) =
        DrawerConversation(id, id, "", running = false, current = false, enabled = true, archived = true, archivedAt = archivedAt)

    
    @Test fun archiveViewGroupsByWeekMonthAndOlder() {
        val now = at(2026, 11, 12, 15)
        val rows = listOf(
            archivedRow("a", at(2026, 11, 12, 9)),
            archivedRow("b", at(2026, 11, 9, 20)),
            archivedRow("c", at(2026, 11, 2)),
            archivedRow("d", at(2026, 9, 30)),
        )
        val groups = archiveGroups(rows, now, zone)
        assertEquals(listOf(ArchivePeriod.ThisWeek, ArchivePeriod.ThisMonth, ArchivePeriod.Earlier), groups.map { it.period })
        assertEquals(listOf("a", "b"), groups[0].rows.map { it.id })
        assertEquals(listOf("c"), groups[1].rows.map { it.id })
        assertEquals(listOf("d"), groups[2].rows.map { it.id })
        val unknown = archiveGroups(
            listOf(DrawerConversation("e", "five", "", running = false, current = false, enabled = true, archived = true)),
            now, zone,
        )
        assertEquals(listOf(ArchivePeriod.Earlier), unknown.map { it.period })
    }

    
    @Test fun archivedAgoSaysTodayOrDays() {
        val now = at(2026, 11, 12, 15)
        assertEquals("Archived today", archivedAgo(at(2026, 11, 12, 9), now, zone))
        assertEquals("Archived 3 days ago", archivedAgo(at(2026, 11, 9, 15), now, zone))
        assertEquals("Archived 40 days ago", archivedAgo(at(2026, 10, 3, 15), now, zone))
        assertEquals("This week", archivePeriodLabel(ArchivePeriod.ThisWeek))
        assertEquals("This month", archivePeriodLabel(ArchivePeriod.ThisMonth))
        assertEquals("Earlier", archivePeriodLabel(ArchivePeriod.Earlier))
    }

    @Test fun greetingFollowsTheTimeOfDay() {
        assertEquals("Good morning", ChatCopy.greeting(7))
        assertEquals("Good afternoon", ChatCopy.greeting(12))
        assertEquals("Good afternoon", ChatCopy.greeting(15))
        assertEquals("Good evening", ChatCopy.greeting(20))
        assertEquals("Up late", ChatCopy.greeting(2))
        assertEquals("Up late", ChatCopy.greeting(23))
        // one wording: every turn shows it
        assertEquals("Up late", ChatCopy.greeting(23, turn = -7))
    }

    @Test fun greetingVariantsRotateByTurn() {
        assertEquals("A", ChatCopy.greetingVariant("A|B", 0))
        assertEquals("B", ChatCopy.greetingVariant("A|B", 1))
        assertEquals("A", ChatCopy.greetingVariant("A|B", 2))
        assertEquals("B", ChatCopy.greetingVariant("A|B", -1))
        assertEquals("A", ChatCopy.greetingVariant("A", 3))
        assertEquals("B", ChatCopy.greetingVariant("|B|", 0))
        assertEquals("", ChatCopy.greetingVariant("", 0))
    }

    @Test fun clockLabel() {
        assertEquals("0:00", ChatCopy.clock(0))
        assertEquals("0:24", ChatCopy.clock(24_900))
        assertEquals("12:05", ChatCopy.clock(725_000))
        assertEquals("1:02:03", ChatCopy.clock(3_723_000))
        assertEquals("0:00", ChatCopy.clock(-5))
    }

    @Test fun subtitleSaysWhatIsGoingOn() {
        val working = Exchange("x", emptyList(), ExchangeStatus.Working, live = true)
        assertEquals("Working" to ChatCopy.Tone.Accent, ChatCopy.subtitle(working, null))
        assertEquals("Working in Settings" to ChatCopy.Tone.Accent, ChatCopy.subtitle(working, "Settings"))
        assertEquals("Waiting for you" to ChatCopy.Tone.Warn, ChatCopy.subtitle(working.copy(status = ExchangeStatus.NeedsInput("?", null)), null))
        assertEquals("Waiting for you" to ChatCopy.Tone.Warn, ChatCopy.subtitle(working.copy(status = ExchangeStatus.Paused("why")), null))
        assertEquals("Waiting for you to unlock" to ChatCopy.Tone.Warn, ChatCopy.subtitle(working.copy(status = ExchangeStatus.WaitingUnlock), null))
        assertNull(ChatCopy.subtitle(working.copy(status = ExchangeStatus.Done("good", null)), "Settings"))
        assertNull(ChatCopy.subtitle(null, null))
    }

    @Test fun placeholderFollowsTheComposer() {
        assertEquals("Describe a task", ChatCopy.placeholder(ComposerMode.Idle, hasHistory = false))
        assertEquals("Say something more…", ChatCopy.placeholder(ComposerMode.Idle, hasHistory = true))
        assertEquals("Answer Ezer’s question", ChatCopy.placeholder(ComposerMode.Answer, hasHistory = true))
        assertEquals("Add or change details…", ChatCopy.placeholder(ComposerMode.Busy, hasHistory = true))
    }

    @Test fun drawerSectionsGroupsProjectChatsAndIncludesThemInSelectableIds() {
        val p1 = com.shlok.ezer.chat.Project(id = "p1", name = "research")
        val p2 = com.shlok.ezer.chat.Project(id = "p2", name = "empty project")
        val all = listOf(
            ConversationSummary("c-p1-recent", "regular member", 10L, projectId = p1.id),
            ConversationSummary("c-p1-pinned", "pinned member", 5L, pinnedAt = 99L, projectId = p1.id),
            ConversationSummary("c-solo", "standalone chat", 20L),
            ConversationSummary("c-orphan", "chat of a deleted project", 15L, projectId = "missing"),
        )
        val s = drawerSections(
            all,
            CurrentConversation(null, false, "", ""),
            emptyList(),
            { null },
            now = 0L,
            zone = zone,
            projects = listOf(p1, p2),
        )
        assertEquals(2, s.projects.size)
        assertEquals(listOf("c-p1-pinned", "c-p1-recent"), s.projects[0].rows.map { it.id })
        assertEquals(listOf("research", "research"), s.projects[0].rows.map { it.projectName })
        assertEquals(emptyList<String>(), s.projects[1].rows.map { it.id })
        assertEquals(listOf("c-solo", "c-orphan"), s.recent.map { it.id })
        assertEquals(setOf("c-p1-pinned", "c-p1-recent", "c-solo", "c-orphan"), drawerSelectableIds(s, emptyList(), archivedView = false))
    }

    @Test fun sandboxCopyMarksProjectWorkspacesDistinctly() {
        val projectWs = com.shlok.ezer.cap.sandbox.WorkspaceUsage(
            dirName = "p-proj1", conversationId = null, title = "Ezer development", bytes = 1024L, busy = false, projectId = "proj1",
        )
        val chatWs = com.shlok.ezer.cap.sandbox.WorkspaceUsage(
            dirName = "c-chat1", conversationId = "chat1", title = "casual chat", bytes = 512L, busy = false, projectId = null,
        )
        assertEquals("Project · Ezer development", SandboxCopy.workspaceTitle(projectWs, ChatCopy::plainTitle))
        assertEquals("casual chat", SandboxCopy.workspaceTitle(chatWs, ChatCopy::plainTitle))
    }
}
