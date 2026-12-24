package com.shlok.ezer.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.run.record.TaskWeek
import com.shlok.ezer.core.run.record.TaskWeeks
import com.shlok.ezer.i18n.TokenFormat
import com.shlok.ezer.i18n.dayText
import com.shlok.ezer.record.RunRecordStore
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.EzerCard
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.WeekFields
import java.util.Locale

/** What Ezer did week by week, for everybody. The numbers for developers are on a page of their own. */
@Composable
internal fun TaskWeeksSection() {
    val context = LocalContext.current
    val today = LocalDate.now()
    val weeks by produceState<TaskWeeks?>(null, today) {
        value = withContext(Dispatchers.IO) {
            runCatching { TaskWeeks.of(RunRecordStore.of(context).metrics.all(), today, ZoneId.systemDefault(), WeekFields.of(Locale.getDefault()).firstDayOfWeek) }.getOrNull()
        }
    }
    weeks?.let { TaskWeeksCard(it, today) }
}

@Composable
internal fun TaskWeeksCard(weeks: TaskWeeks, today: LocalDate) {
    GroupLabel(S.settings.weeksTitle)
    EzerCard(Modifier.testTag("task-weeks")) {
        Column(Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            weeks.weeks.forEachIndexed { i, w -> WeekRow(w, if (i == 0) S.settings.weeksThis else S.settings.weeksFrom(day = dayText(w.from, today))) }
        }
    }
    val since = dayText(weeks.since, today)
    FooterNote(if (weeks.cut) S.settings.weeksSinceCut(day = since) else S.settings.weeksSince(day = since))
}

@Composable
private fun WeekRow(w: TaskWeek, title: String) {
    val c = EzerTheme.colors
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, Modifier.weight(1f), style = EzerType.Body, color = c.ink)
            w.rate?.let { Text(TokenFormat.percent(it), style = EzerType.BodyStrong, color = c.ink) }
        }
        w.rate?.let { rate ->
            Row(Modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp).clip(EzerShapes.Pill).background(c.neutralSoft)) {
                if (rate > 0) Box(Modifier.weight(rate.toFloat()).height(4.dp).clip(EzerShapes.Pill).background(c.accent))
                if (rate < 1) Box(Modifier.weight((1 - rate).toFloat()))
            }
        }
        Text(weekLine(w), Modifier.padding(top = 6.dp), style = EzerType.Caption, color = c.ink2)
    }
}

private fun weekLine(w: TaskWeek): String = if (w.done + w.failed + w.stopped == 0) S.settings.weeksNone else listOfNotNull(
    S.settings.weeksDone(count = w.done), w.failed.takeIf { it > 0 }?.let { S.settings.weeksFailed(count = it) }, w.stopped.takeIf { it > 0 }?.let { S.settings.weeksStopped(count = it) },
    time(w.ms), S.settings.taskLimitTokens(tokens = TokenFormat.tokens(w.tokens)).takeIf { w.tokens > 0 },
).joinToString(" · ")

private fun time(ms: Long): String {
    val minutes = (ms + 30_000) / 60_000
    return if (minutes < 60) S.settings.weeksMinutes(minutes = minutes.coerceAtLeast(1).toInt()) else S.settings.weeksHours(hours = (minutes / 60).toInt(), minutes = (minutes % 60).toInt())
}
