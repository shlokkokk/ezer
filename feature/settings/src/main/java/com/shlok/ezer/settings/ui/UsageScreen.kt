package com.shlok.ezer.settings.ui

import com.shlok.ezer.ui.components.RollingText
import com.shlok.ezer.ui.components.LoadingNote
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.platform.LocalDensity
import com.shlok.ezer.core.model.usage.ModelUsage
import com.shlok.ezer.core.model.usage.ProviderUsage
import com.shlok.ezer.core.model.usage.UsageBucket
import com.shlok.ezer.core.engine.model.UsageLedger
import com.shlok.ezer.core.engine.model.UsageQuery
import com.shlok.ezer.core.model.usage.UsageRange
import com.shlok.ezer.core.model.usage.UsageReport
import com.shlok.ezer.core.model.usage.UsageStep
import com.shlok.ezer.core.model.usage.UsageTotals
import com.shlok.ezer.i18n.TokenFormat
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.IconTile
import com.shlok.ezer.ui.components.EzerCard
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.components.cardSurface
import com.shlok.ezer.ui.theme.EzerColors
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.components.Link
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.EzerRadius
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import com.shlok.ezer.i18n.dayText
import com.shlok.ezer.settings.ui.models.pick
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings

enum class UsagePreset(private val shown: () -> String) {
    Day(S.settings::usage24h), Week(S.settings::usage7d), Month(S.settings::usage30d), Quarter(S.settings::usage90d), Custom(S.settings::usageCustom);

    val label: String get() = shown()

    
    fun range(from: LocalDate?, to: LocalDate?): UsageRange = when (this) {
        Day -> UsageRange.Last24Hours
        Week -> UsageRange.LastDays(7)
        Month -> UsageRange.LastDays(30)
        Quarter -> UsageRange.LastDays(90)
        Custom -> if (from != null && to != null) UsageRange.Custom(from, to) else UsageRange.LastDays(7)
    }
}

data class ModelRank(val provider: ProviderUsage, val model: ModelUsage, val share: Double)

object UsageCopy {
    val TITLE: String get() = S.settings.usageTitle
    val NONE: String get() = S.settings.usageNone
    val EMPTY_TITLE: String get() = S.settings.usageEmptyTitle
    val EMPTY_BODY: String get() = S.settings.usageEmptyBody
    val NOTE: String get() = S.settings.usageNote
    val TOTAL: String get() = S.settings.usageTotal
    val TREND: String get() = S.settings.usageTrend
    val BY_PROVIDER: String get() = S.settings.usageByProvider
    val BY_PROVIDER_HINT: String get() = S.settings.usageByProviderHint
    val BY_MODEL: String get() = S.settings.usageByModel
    val ALL: String get() = S.design.usageAll
    val ALL_PROVIDERS: String get() = S.settings.usageAllProviders
    val OTHERS: String get() = S.settings.usageOthers
    val DELETED: String get() = S.settings.usageDeleted
    val CHANGE_DATES: String get() = S.settings.usageChangeDates
    val UNIT: String get() = TokenFormat.UNIT

    
    const val COLORED = 3

    fun tokens(n: Long): String = TokenFormat.tokens(n)

    fun compactTokens(n: Long): String = TokenFormat.compactTokens(n)

    fun percent(share: Double): String = TokenFormat.percent(share)

    
    fun settingsValue(weekTokens: Long): String = if (weekTokens <= 0) NONE else S.settings.usageLast7d(tokens = tokens(weekTokens))

    fun missing(n: Long) = S.settings.usageMissing(count = n.toInt())

    fun providerName(p: ProviderUsage) = if (p.deleted) p.name + DELETED else p.name

    fun stepLabel(step: UsageStep) = when (step) {
        UsageStep.Hour -> S.settings.usageHourly
        UsageStep.Day -> S.settings.usageDaily
        UsageStep.Week -> S.settings.usageWeekly
    }

    
    fun date(d: LocalDate, today: LocalDate): String = dayText(d, today)

    
    fun rangeText(range: UsageRange, today: LocalDate): String = when (range) {
        UsageRange.Last24Hours -> S.settings.usagePast24h
        is UsageRange.LastDays -> S.settings.usageUntilToday(start = date(UsageQuery.days(range, today).first, today))
        is UsageRange.Custom -> UsageQuery.days(range, today).let { (from, to) ->
            if (from == to) date(from, today) else "${date(from, today)} – ${date(to, today)}"
        }
    }

    
    fun axis(b: UsageBucket, step: UsageStep, today: LocalDate, last: Boolean = false): String = when {
        step == UsageStep.Hour && last -> S.settings.usageNow
        step == UsageStep.Hour -> "%d:%02d".format(b.start.hour, b.start.minute)
        b.start.toLocalDate() == today -> S.settings.usageToday
        else -> "${b.start.monthValue}/${b.start.dayOfMonth}"
    }

    
    fun period(b: UsageBucket, step: UsageStep, today: LocalDate): String = when (step) {
        UsageStep.Hour -> "%d:%02d".format(b.start.hour, b.start.minute)
        UsageStep.Day -> date(b.start.toLocalDate(), today)
        UsageStep.Week -> {
            val first = b.start.toLocalDate()
            val last = b.lastDay ?: first
            if (first == last) date(first, today) else "${date(first, today)} – ${date(last, today)}"
        }
    }

    
    fun colorSlot(p: ProviderUsage): Int? = p.order.takeIf { it < COLORED }

    
    fun niceMax(max: Long): Long {
        if (max <= 0) return 1
        var scale = 1L
        while (scale * 10 < max) scale *= 10
        return listOf(1L, 2L, 4L, 6L, 8L, 10L).map { it * scale }.first { it >= max }
    }

    
    fun modelRanking(report: UsageReport, providerId: String?): List<ModelRank> {
        val from = providerId?.let { id -> listOfNotNull(report.provider(id)) } ?: report.providers
        val rows = from.flatMap { p -> p.models.map { p to it } }
            .sortedWith(compareByDescending<Pair<ProviderUsage, ModelUsage>> { it.second.totals.tokens }.thenByDescending { it.second.totals.calls })
        val total = rows.sumOf { it.second.totals.tokens }
        return rows.map { (p, m) -> ModelRank(p, m, if (total <= 0) 0.0 else m.totals.tokens.toDouble() / total) }
    }
}

@Composable
fun UsageScreen(ledger: UsageLedger, store: ProviderStore, onBack: () -> Unit) {
    var preset by rememberSaveable { mutableStateOf(UsagePreset.Week) }
    var customFrom by rememberSaveable { mutableStateOf<Long?>(null) }
    var customTo by rememberSaveable { mutableStateOf<Long?>(null) }
    var picking by remember { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val version by ledger.version.collectAsStateWithLifecycle()
    val live by store.providers.collectAsStateWithLifecycle()
    val range = preset.range(customFrom?.let(LocalDate::ofEpochDay), customTo?.let(LocalDate::ofEpochDay))
    val zone = ZoneId.systemDefault()
    val report by produceState<UsageReport?>(null, version, range, live) {
        value = withContext(Dispatchers.Default) {
            UsageQuery.report(ledger.snapshot(), range, Instant.now(), zone, live.associate { it.id to it.name })
        }
    }
    LaunchedEffect(report) {
        val r = report ?: return@LaunchedEffect
        if (selected?.let(r::provider) == null) selected = null
    }

    UsageContent(
        report = report, preset = preset, today = LocalDate.now(zone), selected = selected,
        onPreset = { p -> if (p == UsagePreset.Custom) picking = true else preset = p },
        onPickCustom = { picking = true },
        onSelect = { selected = it },
        onBack = onBack,
        limit = { TaskLimitCard() },
        weeks = { TaskWeeksSection() },
    )

    if (picking) {
        UsageRangePicker(
            today = LocalDate.now(zone),
            from = customFrom?.let(LocalDate::ofEpochDay), to = customTo?.let(LocalDate::ofEpochDay),
            onPicked = { from, to ->
                customFrom = from.toEpochDay(); customTo = to.toEpochDay()
                preset = UsagePreset.Custom
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
fun UsageContent(
    report: UsageReport?,
    preset: UsagePreset,
    today: LocalDate,
    selected: String?,
    onPreset: (UsagePreset) -> Unit,
    onPickCustom: () -> Unit,
    onSelect: (String?) -> Unit,
    onBack: () -> Unit,
    limit: @Composable () -> Unit = {},
    weeks: @Composable () -> Unit = {},
) {
    val c = EzerTheme.colors
    PageScaffold(UsageCopy.TITLE, onBack) {
        limit()
        SegmentedControl(
            UsagePreset.entries.map { it.label }, preset.ordinal, { onPreset(UsagePreset.entries[it]) },
            tags = UsagePreset.entries.map { "usage-range-${it.name}" },
        )
        if (report == null) return@PageScaffold LoadingNote()
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), horizontalArrangement = Arrangement.Center) {
            Text(UsageCopy.rangeText(report.range, today), style = EzerType.Hint, color = c.ink3)
            if (preset == UsagePreset.Custom) {
                Text(" · ", style = EzerType.Hint, color = c.ink3)
                Link(UsageCopy.CHANGE_DATES, onPickCustom, Modifier.testTag("usage-change-dates"))
            }
        }
        if (report.providers.isEmpty()) {
            EmptyCard()
            weeks()
            return@PageScaffold
        }
        val pick = selected?.takeIf { report.provider(it) != null }
        TotalsCard(report.totals)

        ChartCard(UsageCopy.TREND, UsageCopy.stepLabel(report.step)) {
            TrendChart(report, pick, today)
        }

        ChartCard(UsageCopy.BY_PROVIDER, UsageCopy.BY_PROVIDER_HINT) {
            val max = report.providers.maxOf { it.totals.tokens }.coerceAtLeast(1)
            Column(Modifier.padding(top = 6.dp)) {
                report.providers.forEach { p ->
                    RankRow(
                        UsageCopy.providerName(p), mono = false, muted = p.deleted, color = seriesColor(c, p),
                        fraction = p.totals.tokens.toFloat() / max, tokens = p.totals.tokens, share = p.share,
                        dim = pick != null && pick != p.id, bold = pick == p.id,
                        onClick = { onSelect(if (pick == p.id) null else p.id) }, tag = "usage-rank-provider-${p.id}",
                    )
                }
            }
        }

        ChartCard(UsageCopy.BY_MODEL, pick?.let(report::provider)?.let(UsageCopy::providerName) ?: UsageCopy.ALL_PROVIDERS) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 10.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                UsageChip(UsageCopy.ALL, pick == null, { onSelect(null) }, tag = "usage-chip-all")
                report.providers.sortedBy { it.order }.forEach { p ->
                    UsageChip(p.name, pick == p.id, { onSelect(p.id) }, deleted = p.deleted, tag = "usage-chip-${p.id}")
                }
            }
            val models = UsageCopy.modelRanking(report, pick)
            val max = models.maxOfOrNull { it.model.totals.tokens }?.coerceAtLeast(1) ?: 1
            models.forEach { m ->
                RankRow(
                    m.model.model, mono = true, muted = false, color = seriesColor(c, m.provider),
                    fraction = m.model.totals.tokens.toFloat() / max, tokens = m.model.totals.tokens, share = m.share,
                    tag = "usage-rank-model-${m.provider.id}-${m.model.model}",
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        if (report.totals.callsWithoutUsage > 0) {
            FooterNote(UsageCopy.missing(report.totals.callsWithoutUsage), Modifier.testTag("usage-missing"))
        }
        FooterNote(UsageCopy.NOTE)
        weeks()
    }
}

private fun seriesColor(c: EzerColors, p: ProviderUsage): Color = UsageCopy.colorSlot(p)?.let { c.series.getOrNull(it) } ?: c.seriesOther

@Composable
private fun TotalsCard(t: UsageTotals) {
    val c = EzerTheme.colors
    EzerCard {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 16.dp)) {
            Text(UsageCopy.TOTAL, style = EzerType.Caption, color = c.ink3)
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.Bottom) {
                RollingText(UsageCopy.tokens(t.tokens), t.tokens, TotalStyle, c.ink, Modifier.testTag("usage-total"))
                Text(
                    UsageCopy.UNIT, Modifier.padding(start = 4.dp, bottom = 6.dp),
                    style = EzerType.Value, fontWeight = FontWeight.Medium, color = c.ink2,
                )
            }
            val stats = listOf(
                S.settings.usageInput to t.input, S.settings.usageOutput to t.output, S.design.usageCached to t.cached, S.settings.usageCalls to t.calls,
            )
            Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                stats.chunked(if (largeText()) 2 else 4).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { (label, value) -> Stat(label, UsageCopy.tokens(value), Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

/** Text so large that four columns, or a name next to its bar, no longer fit. */
@Composable
private fun largeText(): Boolean = LocalDensity.current.fontScale > 1.3f

/** Room for text that grows with it. */
@Composable
private fun room(size: TextUnit): Dp = with(LocalDensity.current) { size.toDp() }

private val TotalStyle = EzerType.Display

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = EzerType.Hint, color = EzerTheme.colors.ink3, maxLines = 1)
        Text(
            value, Modifier.padding(top = 2.dp), style = EzerType.Value, fontWeight = FontWeight.SemiBold,
            color = EzerTheme.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ChartCard(title: String, hint: String, content: @Composable () -> Unit) {
    val c = EzerTheme.colors
    EzerCard(Modifier.padding(top = 12.dp)) {
        Column(Modifier.padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 16.dp, bottom = 14.dp)) {
            if (largeText()) {
                Text(title, style = CardTitle, color = c.ink)
                Text(hint, style = EzerType.Hint, color = c.ink3)
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = CardTitle, color = c.ink)
                Text(hint, style = EzerType.Hint, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            content()
        }
    }
}

private val CardTitle = EzerType.Value.copy(fontWeight = FontWeight.SemiBold)

@Composable
private fun EmptyCard() {
    val c = EzerTheme.colors
    EzerCard(Modifier.testTag("usage-empty")) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconTile(EzerIcons.Chart)
            Text(UsageCopy.EMPTY_TITLE, Modifier.padding(top = 12.dp), style = EzerType.BodyStrong, color = c.ink)
            Text(UsageCopy.EMPTY_BODY, Modifier.padding(top = 6.dp), style = EzerType.Caption, color = c.ink3, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun RankRow(
    name: String, mono: Boolean, muted: Boolean, color: Color, fraction: Float, tokens: Long, share: Double,
    dim: Boolean = false, bold: Boolean = false, onClick: (() -> Unit)? = null, tag: String,
) {
    val c = EzerTheme.colors
    val style = (if (mono) RankMono else RankText).let { if (bold) it.copy(fontWeight = FontWeight.SemiBold) else it }
    val ink = if (muted) c.ink3 else c.ink
    val own = largeText()
    Column(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clip(RowShape).clickable(role = Role.Button, onClick = onClick) else Modifier)
            .alpha(if (dim) 0.4f else 1f)
            .padding(vertical = 8.dp)
            .testTag(tag),
    ) {
        if (own) Text(name, style = style, color = ink)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!own) Text(name, Modifier.width(118.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = style, color = ink)
            Box(Modifier.weight(1f).height(14.dp)) {
                Canvas(Modifier.fillMaxWidth().fillMaxHeight()) {
                    val w = (size.width * fraction.coerceIn(0f, 1f)).coerceAtLeast(2.dp.toPx())
                    val r = 4.dp.toPx().coerceAtMost(w / 2)
                    val path = Path().apply {
                        addRoundRect(RoundRect(0f, 0f, w, size.height, topRightCornerRadius = CornerRadius(r), bottomRightCornerRadius = CornerRadius(r)))
                    }
                    drawPath(path, color)
                }
            }
            Column(Modifier.width(room(74.sp)), horizontalAlignment = Alignment.End) {
                Text(UsageCopy.tokens(tokens), style = RankValue, color = c.ink, maxLines = 1)
                Text(UsageCopy.percent(share), style = RankShare, color = c.ink3, maxLines = 1)
            }
        }
    }
}

private val RowShape = EzerShapes.Tile
private val RankText = EzerType.Caption
private val RankMono = EzerType.Hint.copy(fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace)
private val RankValue = EzerType.Caption
private val RankShare = EzerType.Micro

@Composable
private fun UsageChip(text: String, selected: Boolean, onClick: () -> Unit, deleted: Boolean = false, tag: String) {
    val c = EzerTheme.colors
    val fg = when {
        selected -> c.onAccent
        deleted -> c.ink3
        else -> c.ink
    }
    Box(
        Modifier.height(34.dp)
            .then(if (selected) Modifier.background(c.accent, EzerShapes.Pill) else Modifier.cardSurface(c, EzerShapes.Pill))
            .clip(EzerShapes.Pill)
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (deleted) text + UsageCopy.DELETED else text, maxLines = 1, color = fg, style = ChipText)
    }
}

private val ChipText = EzerType.Body.copy(fontWeight = FontWeight.Medium)

private data class StackPart(val slot: Int?, val tokens: Long)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrendChart(report: UsageReport, selected: String?, today: LocalDate) {
    val c = EzerTheme.colors
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val series = report.series
    if (series.isEmpty()) return
    val byId = report.providers.associateBy { it.id }
    val colored = report.providers.filter { UsageCopy.colorSlot(it) != null }.sortedBy { it.order }
    val hasOthers = report.providers.any { UsageCopy.colorSlot(it) == null && it.totals.tokens > 0 }
    val selectedSlot = selected?.let(byId::get)?.let { UsageCopy.colorSlot(it) ?: -1 }
    val slots: List<Int?> = colored.map(UsageCopy::colorSlot) + if (hasOthers) listOf(null) else emptyList()
    val stacks = series.map { b ->
        val bySlot = b.byProvider.entries.groupBy { byId[it.key]?.let(UsageCopy::colorSlot) }
        slots.map { s -> StackPart(s, bySlot[s].orEmpty().sumOf { it.value }) }.filter { it.tokens > 0 }
    }
    val nice = UsageCopy.niceMax(series.maxOf { it.tokens })
    var tapped by remember(series) { mutableStateOf<Int?>(null) }
    val gutter = room(38.sp)

    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        colored.forEach { p -> LegendItem(c.series[UsageCopy.colorSlot(p)!!], UsageCopy.providerName(p)) }
        if (hasOthers) LegendItem(c.seriesOther, UsageCopy.OTHERS)
    }
    Box(Modifier.fillMaxWidth().padding(top = 12.dp).height(132.dp)) {
        Canvas(
            Modifier.fillMaxSize().testTag("usage-chart")
                .semantics { contentDescription = "${UsageCopy.TREND}, ${UsageCopy.stepLabel(report.step)}" }
                .pointerInput(series, rtl) {
                    detectTapGestures { o ->
                        val plot = size.width - gutter.toPx()
                        val logicalX = if (rtl) size.width - o.x else o.x
                        if (logicalX > plot) return@detectTapGestures
                        val i = (logicalX / (plot / series.size)).toInt().coerceIn(0, series.lastIndex)
                        tapped = if (tapped == i) null else i
                    }
                },
        ) {
            val plot = size.width - gutter.toPx()
            val plotStart = if (rtl) gutter.toPx() else 0f
            val h = size.height
            val gap = 2.dp.toPx()
            val n = series.size
            val colW = ((plot - gap * (n - 1)) / n).coerceAtLeast(1f)
            val step = if (n > 1) (plot - colW) / (n - 1) else 0f
            val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
            listOf(0f, 0.5f).forEach { y -> drawLine(c.grid, Offset(plotStart, h * y), Offset(plotStart + plot, h * y), 1.dp.toPx(), pathEffect = dash) }
            drawLine(c.grid, Offset(plotStart, h), Offset(plotStart + plot, h), 1.dp.toPx())
            stacks.forEachIndexed { i, segs ->
                val x = plotStart + if (rtl) plot - colW - i * step else i * step
                var bottom = h
                segs.forEachIndexed { k, s ->
                    val top = k == segs.lastIndex
                    val segH = h * s.tokens / nice
                    val drawn = if (top) segH else (segH - gap).coerceAtLeast(0.5f)
                    val base = if (s.slot != null) c.series.getOrNull(s.slot) ?: c.seriesOther else c.seriesOther
                    val color = if (selectedSlot != null && selectedSlot != (s.slot ?: -1)) base.copy(alpha = base.alpha * 0.25f) else base
                    if (top) {
                        val r = 4.dp.toPx().coerceAtMost(colW / 2).coerceAtMost(drawn)
                        drawPath(
                            Path().apply {
                                addRoundRect(RoundRect(x, bottom - drawn, x + colW, bottom, topLeftCornerRadius = CornerRadius(r), topRightCornerRadius = CornerRadius(r)))
                            },
                            color,
                        )
                    } else {
                        drawRect(color, Offset(x, bottom - drawn), Size(colW, drawn))
                    }
                    bottom -= segH
                }
            }
        }
        GridLabel(UsageCopy.tokens(nice), Modifier.align(Alignment.TopEnd).offset(y = (-7).dp))
        GridLabel(UsageCopy.tokens(nice / 2), Modifier.align(Alignment.CenterEnd).offset(y = (-7).dp))
        tapped?.let { i -> TrendTip(series[i], report, i, gutter, today) }
    }
    Box(Modifier.fillMaxWidth().padding(top = 6.dp, end = gutter)) {
        val style = EzerType.Hint
        Text(UsageCopy.axis(series.first(), report.step, today), Modifier.align(Alignment.CenterStart), style = style, color = c.ink3)
        if (series.size > 2) {
            Text(UsageCopy.axis(series[series.size / 2], report.step, today), Modifier.align(Alignment.Center), style = style, color = c.ink3)
        }
        if (series.size > 1) {
            Text(UsageCopy.axis(series.last(), report.step, today, last = true), Modifier.align(Alignment.CenterEnd), style = style, color = c.ink3)
        }
    }
}

@Composable
private fun LegendItem(color: Color, name: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(9.dp).background(color, LegendShape))
        Text(name, style = EzerType.Hint, color = EzerTheme.colors.ink2, maxLines = 1)
    }
}

private val LegendShape = EzerShapes.Micro

@Composable
private fun GridLabel(text: String, modifier: Modifier) {
    Text(text, modifier.width(room(34.sp)), style = GridText, color = EzerTheme.colors.ink3, textAlign = TextAlign.End, maxLines = 1)
}

private val GridText = EzerType.Micro

@Composable
private fun TrendTip(b: UsageBucket, report: UsageReport, index: Int, gutter: Dp, today: LocalDate) {
    val c = EzerTheme.colors
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val rows = b.byProvider.entries.sortedByDescending { it.value }
    Column(
        Modifier.layout { m, cons ->
            val p = m.measure(cons.copy(minWidth = 0, minHeight = 0))
            layout(cons.maxWidth, p.height) {
                val plot = cons.maxWidth - gutter.roundToPx()
                val logicalCenter = plot / report.series.size.toFloat() * (index + 0.5f)
                val center = if (rtl) cons.maxWidth - logicalCenter else logicalCenter
                p.place((center - p.width / 2f).toInt().coerceIn(0, (cons.maxWidth - p.width).coerceAtLeast(0)), 0)
            }
        }.background(c.ink, TipShape).padding(horizontal = 9.dp, vertical = 6.dp).testTag("usage-chart-tip"),
    ) {
        Text(
            "${UsageCopy.period(b, report.step, today)} · ${UsageCopy.tokens(b.tokens)}",
            style = TipText, fontWeight = FontWeight.SemiBold, color = c.bg, maxLines = 1,
        )
        rows.forEach { (id, v) ->
            val name = report.provider(id)?.let(UsageCopy::providerName) ?: id
            Text("$name  ${UsageCopy.tokens(v)}", style = TipText, color = c.bg, maxLines = 1)
        }
    }
}

private val TipShape = EzerShapes.Tile
private val TipText = EzerType.Micro

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UsageRangePicker(today: LocalDate, from: LocalDate?, to: LocalDate?, onPicked: (LocalDate, LocalDate) -> Unit, onDismiss: () -> Unit) {
    fun millis(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    fun date(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
    val earliest = today.minusDays(UsageLedger.KEEP_DAYS.toLong())
    val state = rememberDateRangePickerState(
        initialSelectedStartDateMillis = (from ?: today.minusDays(6)).let(::millis),
        initialSelectedEndDateMillis = (to ?: today).let(::millis),
        yearRange = earliest.year..today.year,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = date(utcTimeMillis).let { it >= earliest && it <= today }
            override fun isSelectableYear(year: Int) = year in earliest.year..today.year
        },
    )
    val start = state.selectedStartDateMillis
    val end = state.selectedEndDateMillis
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton({ if (start != null && end != null) onPicked(date(start), date(end)) }, enabled = start != null && end != null) {
                Text(S.settings.view)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(S.design.cancel) } },
    ) {
        DateRangePicker(state, Modifier.weight(1f).padding(top = 20.dp), showModeToggle = false)
    }
}
