package com.shlok.ezer.chat.ui

import com.shlok.ezer.chat.ChatTarget
import com.shlok.ezer.chat.Project

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.shlok.ezer.chat.ConversationHit
import com.shlok.ezer.chat.ConversationSummary
import com.shlok.ezer.chat.originLabel
import com.shlok.ezer.i18n.conversationTime
import com.shlok.ezer.settings.Prerequisites
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.chat

data class DrawerConversation(
    val id: String?,
    val title: String,
    val subtitle: String,
    val running: Boolean,
    val current: Boolean,
    val enabled: Boolean,
    
    val time: String = "",
    
    val pinned: Boolean = false,
    
    val site: String? = null,
    
    val branch: Boolean = false,
    
    val archived: Boolean = false,
    
    val saved: Boolean = true,
    
    val archivedAt: Long? = null,
    
    val target: ChatTarget? = null,
    
    val projectId: String? = null,
    
    val projectName: String? = null,

    /** When it was last used, or 0 for a chat that is not saved yet. */
    val updatedAt: Long = 0L,

    /** Its task stands still until the user does something. */
    val waiting: Boolean = false,
)

data class ArchiveBatch(val archived: Int, val skipped: Int)

data class ArchiveUndo(val id: String, val title: String, val deleted: Boolean = false)

enum class ArchivePeriod { ThisWeek, ThisMonth, Earlier }

data class ArchiveGroup(val period: ArchivePeriod, val rows: List<DrawerConversation>)

data class DrawerProjectGroup(val project: Project, val rows: List<DrawerConversation>)

data class DrawerSections(
    val running: List<DrawerConversation>,
    val recent: List<DrawerConversation>,
    val pinned: List<DrawerConversation> = emptyList(),
    val projects: List<DrawerProjectGroup> = emptyList(),
)

fun drawerSelectableIds(
    sections: DrawerSections,
    archived: List<DrawerConversation>,
    archivedView: Boolean,
    search: DrawerSearch? = null,
): Set<String> {
    val rows = when {
        archivedView -> archived
        search != null -> search.hits
        else -> sections.running + sections.pinned + sections.recent + sections.projects.flatMap { it.rows }
    }
    return rows.mapNotNull { it.id }.toSet()
}

internal fun DrawerSearch.selectedArchiveState(selected: Set<String>, filter: SearchArchiveFilter): Boolean? {
    val states = hits.filter { it.id in selected }.map { it.archived }.toSet()
    return if (states.isEmpty()) filter == SearchArchiveFilter.Archived else states.singleOrNull()
}

internal const val DRAWER_END_KEY = "end"

internal fun drawerNormalFirstKey(
    sections: DrawerSections,
    showProjectsSection: Boolean,
    firstDay: ChatDay? = null,
    hasArchiveEntry: Boolean = false,
): String = when {
    sections.running.isNotEmpty() -> "h-running"
    sections.pinned.isNotEmpty() -> "h-pinned"
    showProjectsSection -> "h-projects"
    firstDay != null -> "h-${firstDay.name}"
    hasArchiveEntry -> "archive-entry"
    else -> DRAWER_END_KEY
}

internal fun shouldResetDrawerScrollToTop(
    previousFirstKey: String?,
    currentFirstKey: String,
    firstVisibleKey: Any?,
    firstVisibleScrollOffset: Int,
): Boolean {
    if (previousFirstKey == null || previousFirstKey == currentFirstKey) return false
    if (previousFirstKey == DRAWER_END_KEY) return true
    return firstVisibleKey == previousFirstKey && firstVisibleScrollOffset == 0
}

internal fun drawerSearchCandidates(
    all: List<ConversationSummary>,
    deleted: Set<String>,
    filter: SearchArchiveFilter,
): List<ConversationSummary> =
    all.asSequence()
        .filter { it.id !in deleted }
        .filter {
            when (filter) {
                SearchArchiveFilter.All -> true
                SearchArchiveFilter.Active -> it.archivedAt == null
                SearchArchiveFilter.Archived -> it.archivedAt != null
            }
        }
        .map { it.copy(title = ChatCopy.plainTitle(it.title)) }
        .toList()

internal data class SearchOutcome(
    val query: String,
    val hits: List<ConversationHit>,
    val searching: Boolean,
    val truncated: Boolean = false,
)

fun deskWorkLine(id: String?, byShown: Map<String, List<String>>, goal: (String) -> String?): String? {
    val kids = id?.let(byShown::get)?.filter { it != id }.orEmpty()
    return when (kids.size) {
        0 -> null
        1 -> goal(kids[0])?.let(ChatCopy::plainTitle)?.ifBlank { null }
        else -> S.chat.deskPillMany(count = kids.size)
    }
}

data class CurrentConversation(val id: String?, val running: Boolean, val title: String, val subtitle: String)

fun drawerSections(
    all: List<ConversationSummary>,
    current: CurrentConversation,
    others: List<String>,
    otherTitle: (String) -> String?,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    projects: List<Project> = emptyList(),
    otherSubtitle: (String) -> String? = { null },
    waiting: Set<String> = emptySet(),
): DrawerSections {
    val byId = all.associateBy { it.id }
    val projectNames = projects.associate { it.id to it.name }
    fun timeOf(id: String?) = byId[id]?.takeIf { it.updatedAt != 0L }?.let { conversationTime(it.updatedAt, now, zone) }.orEmpty()
    fun pinned(id: String?) = byId[id]?.pinnedAt != null
    fun archived(id: String?) = byId[id]?.archivedAt != null
    fun saved(id: String?) = byId[id]?.updatedAt?.let { it != 0L } ?: false
    fun projectOf(id: String?) = byId[id]?.projectId?.takeIf { it in projectNames }
    val ran = buildList {
        if (current.running) {
            val pid = projectOf(current.id)
            add(DrawerConversation(current.id, current.title.ifBlank { S.design.chatNew }, current.subtitle, true, true, true, time = timeOf(current.id), pinned = pinned(current.id), site = byId[current.id]?.page?.host, branch = byId[current.id]?.branchOf != null, archived = archived(current.id), saved = saved(current.id), projectId = pid, projectName = pid?.let(projectNames::get)))
        }
        others.filter { it != current.id }.distinct().forEach { id ->
            val title = (byId[id]?.title ?: otherTitle(id))?.let(ChatCopy::plainTitle)?.ifBlank { null } ?: S.chat.drawerRunningTask
            val pid = projectOf(id)
            add(DrawerConversation(id, title, otherSubtitle(id) ?: S.design.drawerRunning, running = true, current = false, enabled = true, time = timeOf(id), pinned = pinned(id), site = byId[id]?.page?.host, branch = byId[id]?.branchOf != null, archived = archived(id), saved = saved(id), projectId = pid, projectName = pid?.let(projectNames::get)))
        }
    }
    val running = ran.map { if (it.id in waiting) it.copy(subtitle = S.chat.deskPhaseNeedsYou, waiting = true) else it }
    val runningIds = running.mapNotNull { it.id }.toSet()
    fun entry(s: ConversationSummary): DrawerConversation =
        drawerEntry(s, current.id, running = s.id in runningIds, time = timeOf(s.id), subtitle = originLabel(s.origin).orEmpty(),
            projectName = s.projectId?.let(projectNames::get))
    val rest = all.filter { it.id !in runningIds && (it.archivedAt == null || it.id == current.id) }
    val grouped = rest.filter { it.projectId != null && it.projectId in projectNames }.groupBy { it.projectId!! }
    val projectGroups = projects.map { project ->
        val rows = grouped[project.id].orEmpty()
            .sortedWith(compareByDescending<ConversationSummary> { it.pinnedAt != null }.thenByDescending { it.pinnedAt ?: 0L }.thenByDescending { it.updatedAt })
            .map(::entry)
        DrawerProjectGroup(project, rows)
    }
    val standalone = rest.filter { it.projectId == null || it.projectId !in projectNames }
    val pinnedRows = standalone.filter { it.pinnedAt != null }.sortedByDescending { it.pinnedAt }.map(::entry)
    val recent = standalone.asSequence().filter { it.pinnedAt == null }.take(MAX_RECENT).map(::entry).toList()
    return DrawerSections(running, recent, pinnedRows, projectGroups)
}

internal fun drawerEntry(
    s: ConversationSummary,
    currentId: String?,
    running: Boolean,
    time: String,
    subtitle: String = "",
    target: ChatTarget? = null,
    projectName: String? = null,
): DrawerConversation {
    val isCurrent = s.id == currentId
    return DrawerConversation(
        s.id, ChatCopy.plainTitle(s.title), subtitle, running, isCurrent, true, time,
        pinned = s.pinnedAt != null, site = s.page?.host, branch = s.branchOf != null,
        archived = s.archivedAt != null, saved = s.updatedAt != 0L, archivedAt = s.archivedAt, target = target,
        projectId = s.projectId, projectName = projectName, updatedAt = s.updatedAt,
    )
}

enum class ChatDay { Today, Yesterday, Week, Month, Earlier }

fun chatDay(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): ChatDay {
    if (at == 0L) return ChatDay.Today
    val days = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay() - Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toEpochDay()
    return when {
        days <= 0L -> ChatDay.Today
        days == 1L -> ChatDay.Yesterday
        days < 7L -> ChatDay.Week
        days < 30L -> ChatDay.Month
        else -> ChatDay.Earlier
    }
}

/** The chats by day, newest first. A day without chats is left out. */
fun chatDays(rows: List<DrawerConversation>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<Pair<ChatDay, List<DrawerConversation>>> =
    rows.groupBy { chatDay(it.updatedAt, now, zone) }.toSortedMap().toList()

fun chatDayLabel(day: ChatDay): String = when (day) {
    ChatDay.Today -> S.chat.drawerDayToday
    ChatDay.Yesterday -> S.platform.drawerYesterday
    ChatDay.Week -> S.chat.drawerDayWeek
    ChatDay.Month -> S.chat.drawerDayMonth
    ChatDay.Earlier -> S.chat.drawerDayEarlier
}

fun archivePeriod(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): ArchivePeriod {
    val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    return when {
        !day.isBefore(weekStart) -> ArchivePeriod.ThisWeek
        day.year == today.year && day.month == today.month -> ArchivePeriod.ThisMonth
        else -> ArchivePeriod.Earlier
    }
}

fun archiveGroups(
    rows: List<DrawerConversation>,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): List<ArchiveGroup> =
    ArchivePeriod.values().mapNotNull { period ->
        val group = rows.filter {
            (it.archivedAt?.let { at -> archivePeriod(at, now, zone) } ?: ArchivePeriod.Earlier) == period
        }
        if (group.isEmpty()) null else ArchiveGroup(period, group)
    }

fun archivePeriodLabel(period: ArchivePeriod): String = (when (period) {
        ArchivePeriod.ThisWeek -> S.chat.drawerArchiveThisWeek
        ArchivePeriod.ThisMonth -> S.chat.drawerArchiveThisMonth
        ArchivePeriod.Earlier -> S.chat.drawerArchiveEarlier
    })

fun archivedAgo(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val days = (today.toEpochDay() - day.toEpochDay()).coerceAtLeast(0L).toInt()
    return if (days == 0) S.chat.drawerArchivedToday
    else S.chat.drawerArchivedDaysAgo(days = days)
}

fun readiness(check: Prerequisites.Check): Pair<String, Boolean> = when {
    !check.canStartTask -> S.chat.cannotStart to false
    !check.phoneReady -> S.chat.drawerPhoneNotReady to false
    else -> S.chat.allReady to true
}

private const val MAX_RECENT = 50
