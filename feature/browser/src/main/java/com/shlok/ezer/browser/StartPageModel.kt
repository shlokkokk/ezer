package com.shlok.ezer.browser

import com.shlok.ezer.i18n.ClockFormat
import com.shlok.ezer.feature.browser.R
import com.shlok.ezer.platform.R as PlatformR
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.i18n.trPlural
import com.shlok.ezer.i18n.uiLocale
import com.shlok.ezer.core.cap.web.WebUrlPolicy
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class RecentItem(val url: String, val title: String, val subtitle: String, val host: String?, val search: Boolean, val openedAtMs: Long)

data class Suggestion(val title: String, val subtitle: String, val url: String, val search: Boolean, val host: String?)

object StartPageModel {
    val RECENT_SOURCE: String get() = tr(R.string.browser_recent_source)
    
    const val MAX_RECENT_SUGGESTIONS = 5

    
    fun recentRows(
        pages: List<RecentPage>,
        nameOf: (String) -> String,
        engines: List<SearchEngineSpec> = SearchEngine.entries,
    ): List<RecentItem> {
        val seen = HashSet<String>()
        return pages.sortedByDescending { it.openedAtMs }.filter { seen.add(it.url.trim().substringBefore('#')) }.map { p ->
            val match = SearchEngineSpec.match(p.url, engines)
            if (match != null) {
                RecentItem(p.url, tr(R.string.browser_search_colon, match.second), match.first.displayName, null, true, p.openedAtMs)
            } else {
                val host = WebUrlPolicy.host(p.url)
                val site = host?.let(nameOf) ?: p.url
                RecentItem(p.url, p.title.ifBlank { site }, site, host, false, p.openedAtMs)
            }
        }
    }

    
    fun suggestions(input: String, recent: List<RecentItem>, engine: SearchEngineSpec = SearchEngine.Bing): List<Suggestion> {
        val q = input.trim()
        if (q.isEmpty()) return emptyList()
        val target = AddressInput.resolve(q, engine) ?: return emptyList()
        val first = if (engine.queryOf(target) != null) Suggestion(tr(R.string.browser_search_q, q), engine.displayName, target, true, null)
        else Suggestion(q, tr(R.string.browser_open_url), target, false, WebUrlPolicy.host(target))
        val hits = recent.filter { it.title.contains(q, ignoreCase = true) || it.url.contains(q, ignoreCase = true) }
            .filter { it.url != target }
            .take(MAX_RECENT_SUGGESTIONS)
            .map { Suggestion(it.title, RECENT_SOURCE, it.url, false, it.host) }
        return listOf(first) + hits
    }

    
    fun relativeTime(atMs: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val diff = nowMs - atMs
        if (diff in 0 until 60_000) return tr(R.string.browser_just_now)
        if (diff in 60_000 until 3_600_000) return trPlural(R.plurals.browser_minutes_ago, (diff / 60_000).toInt())
        val then = Instant.ofEpochMilli(atMs).atZone(zone)
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        val days = ChronoUnit.DAYS.between(then.toLocalDate(), now.toLocalDate())
        return when {
            days == 0L -> tr(R.string.browser_today_at, ClockFormat.clock(atMs, zone))
            days == 1L -> tr(PlatformR.string.drawer_yesterday)
            then.year == now.year -> tr(PlatformR.string.date_month_day, then.monthValue, then.month.getDisplayName(java.time.format.TextStyle.SHORT, uiLocale()), then.dayOfMonth)
            else -> tr(PlatformR.string.date_year_month_day, then.year, then.monthValue, then.month.getDisplayName(java.time.format.TextStyle.SHORT, uiLocale()), then.dayOfMonth)
        }
    }
}
