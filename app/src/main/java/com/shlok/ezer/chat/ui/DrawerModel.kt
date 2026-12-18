package com.shlok.ezer.chat.ui

import com.shlok.ezer.R
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.chat.Project
import com.shlok.ezer.i18n.trPlural

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.shlok.ezer.chat.ConversationHit
import com.shlok.ezer.chat.ConversationSummary
import com.shlok.ezer.settings.Prerequisites
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle as DateTextStyle
import java.time.temporal.TemporalAdjusters
import com.shlok.ezer.i18n.uiLocale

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
)

data class ArchiveBatch(val archived: Int, val skipped: Int)

data class ArchiveUndo(val id: String, val title: String)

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
    hasArchiveEntry: Boolean = false,
): String = when {
    sections.running.isNotEmpty() -> "h-running"
    showProjectsSection -> "h-projects"
    sections.pinned.isNotEmpty() -> "h-pinned"
    sections.recent.isNotEmpty() -> "h-recent"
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
        else -> tr(R.string.desk_pill_many, kids.size)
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
): DrawerSections {
    val byId = all.associateBy { it.id }
    val projectNames = projects.associate { it.id to it.name }
    fun timeOf(id: String?) = byId[id]?.takeIf { it.updatedAt != 0L }?.let { conversationTime(it.updatedAt, now, zone) }.orEmpty()
    fun pinned(id: String?) = byId[id]?.pinnedAt != null
    fun archived(id: String?) = byId[id]?.archivedAt != null
    fun saved(id: String?) = byId[id]?.updatedAt?.let { it != 0L } ?: false
    fun projectOf(id: String?) = byId[id]?.projectId?.takeIf { it in projectNames }
    val running = buildList {
        if (current.running) {
            val pid = projectOf(current.id)
            add(DrawerConversation(current.id, current.title.ifBlank { tr(R.string.chat_new) }, current.subtitle, true, true, true, time = timeOf(current.id), pinned = pinned(current.id), site = byId[current.id]?.page?.host, branch = byId[current.id]?.branchOf != null, archived = archived(current.id), saved = saved(current.id), projectId = pid, projectName = pid?.let(projectNames::get)))
        }
        others.filter { it != current.id }.distinct().forEach { id ->
            val title = (byId[id]?.title ?: otherTitle(id))?.let(ChatCopy::plainTitle)?.ifBlank { null } ?: tr(R.string.drawer_running_task)
            val pid = projectOf(id)
            add(DrawerConversation(id, title, otherSubtitle(id) ?: tr(R.string.drawer_running), running = true, current = false, enabled = true, time = timeOf(id), pinned = pinned(id), site = byId[id]?.page?.host, branch = byId[id]?.branchOf != null, archived = archived(id), saved = saved(id), projectId = pid, projectName = pid?.let(projectNames::get)))
        }
    }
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

internal fun originLabel(origin: ConversationSummary.Origin?): String? = when (origin) {
    is ConversationSummary.Origin.Via -> tr(R.string.chat_source_via, origin.name)
    ConversationSummary.Origin.Computer -> tr(R.string.chat_source_mcp)
    null -> null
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
        projectId = s.projectId, projectName = projectName,
    )
}

fun conversationTime(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val t = Instant.ofEpochMilli(at).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val day: LocalDate = t.toLocalDate()
    val days = today.toEpochDay() - day.toEpochDay()
    return when {
        days <= 0L -> "%d:%02d".format(t.hour, t.minute)
        days == 1L -> tr(R.string.drawer_yesterday)
        days < 7L -> t.dayOfWeek.getDisplayName(DateTextStyle.SHORT, uiLocale())
        day.year == today.year -> tr(R.string.date_month_day, day.monthValue, day.month.getDisplayName(DateTextStyle.SHORT, uiLocale()), day.dayOfMonth)
        else -> tr(R.string.date_year_month_day, day.year, day.monthValue, day.month.getDisplayName(DateTextStyle.SHORT, uiLocale()), day.dayOfMonth)
    }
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

fun archivePeriodLabel(period: ArchivePeriod): String = tr(
    when (period) {
        ArchivePeriod.ThisWeek -> R.string.drawer_archive_this_week
        ArchivePeriod.ThisMonth -> R.string.drawer_archive_this_month
        ArchivePeriod.Earlier -> R.string.drawer_archive_earlier
    }
)

fun archivedAgo(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val days = (today.toEpochDay() - day.toEpochDay()).coerceAtLeast(0L).toInt()
    return if (days == 0) tr(R.string.drawer_archived_today)
    else trPlural(R.plurals.drawer_archived_days_ago, days, days)
}

fun readiness(check: Prerequisites.Check): Pair<String, Boolean> = when {
    !check.canStartTask -> tr(R.string.chat_cannot_start) to false
    !check.phoneReady -> tr(R.string.drawer_phone_not_ready) to false
    else -> tr(R.string.all_ready) to true
}

private const val MAX_RECENT = 50
