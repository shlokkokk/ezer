package com.shlok.ezer.settings.ui.models

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shlok.ezer.core.model.bench.BenchScore
import com.shlok.ezer.core.model.bench.BenchTopic
import com.shlok.ezer.core.engine.model.ModelBench
import com.shlok.ezer.i18n.TokenFormat
import com.shlok.ezer.settings.ModelChoice
import com.shlok.ezer.settings.ModelScores
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.usableMainChoice
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.ProgressLine
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.Spinner
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

internal class ComparedModel(val id: String, val name: String, val provider: String)

@Composable
internal fun CompareModelsScreen(store: ProviderStore, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scores = remember(context) { ModelScores.get(context) }
    val state by scores.state.collectAsStateWithLifecycle()
    val configs by store.configs.collectAsStateWithLifecycle()
    // Without tools a model cannot lead a task, so there is nothing to compare.
    val models = remember(configs) {
        configs.filter { store.usableMainChoice(ModelChoice.Model(it.id)) != null }.map { ComparedModel(it.id, it.model, store.provider(it.providerId)?.name ?: it.name) }
    }
    CompareModelsContent(models, state, onStart = scores::start, onStop = scores::stop, onBack = onBack)
}

@Composable
internal fun CompareModelsContent(models: List<ComparedModel>, state: ModelScores.State, onStart: (List<String>) -> Unit, onStop: () -> Unit, onBack: () -> Unit) {
    var left by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val chosen = models.filter { it.id !in left }
    val busy = state.busy
    val scroll = rememberScrollState()
    val reduce = EzerTheme.reduceMotion
    // The test starts at the end of the page, and how far it is stands at the top.
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(busy) { if (busy && started) { if (reduce) scroll.scrollTo(0) else scroll.animateScrollTo(0) }; started = false }
    PageScaffold(S.settings.compareTitle, onBack, scrollState = scroll) {
        PageIntro(S.settings.compareIntro(count = ModelBench.size))
        if (busy) CompareProgress(state, onStop)
        if (models.isEmpty()) {
            EmptyNote(S.settings.compareNone, icon = EzerIcons.Cube)
            return@PageScaffold
        }
        // The best first, and of two that are equally good the faster one.
        val done = models.filter { it.id in state.scores }.sortedWith(compareByDescending<ComparedModel> { state.scores.getValue(it.id).passed }.thenBy { state.scores.getValue(it.id).ms })
        // While a test runs, the list below shows each result as it comes in.
        if (done.isNotEmpty() && !busy) {
            GroupLabel(S.settings.compareResults)
            GroupCard {
                done.forEachIndexed { i, m ->
                    val score = state.scores.getValue(m.id)
                    ListRow(null, m.name, subtitle = scoreLine(score), detail = wrongLine(score), first = i == 0, titleMaxLines = 1, modifier = Modifier.testTag("compare-score-${m.id}")) {
                        RowValue(S.settings.comparePoints(passed = score.passed, of = score.of))
                    }
                }
            }
            FooterNote(S.settings.compareNote)
        }
        GroupLabel(S.settings.compareWhich)
        GroupCard {
            models.forEachIndexed { i, m ->
                val error = state.errors[m.id]
                val step = state.running[m.id]
                val now = when {
                    step != null -> S.settings.compareAtWork(step = (step + 1).coerceAtMost(ModelBench.size), of = ModelBench.size, topic = topic(ModelBench.topicAfter(step)))
                    m.id in state.waiting -> S.settings.compareWaiting
                    error != null -> S.settings.compareError(reason = error.ifBlank { S.settings.compareNoAnswer })
                    else -> null
                }
                ListRow(null, m.name, subtitle = m.provider, detail = now, detailColor = if (step != null) EzerTheme.colors.accent else if (error != null) EzerTheme.colors.warn else Color.Unspecified, first = i == 0, titleMaxLines = 1, modifier = Modifier.testTag("compare-model-${m.id}")) {
                    when {
                        !busy -> EzerSwitch(m.id !in left, { on -> left = if (on) left - m.id else left + m.id })
                        step != null -> Spinner(Modifier.size(20.dp), spinning = !reduce, track = EzerTheme.colors.accentSoft, head = EzerTheme.colors.accent)
                        m.id in state.round && m.id !in state.waiting && error == null -> state.scores[m.id]?.let { RowValue(S.settings.comparePoints(passed = it.passed, of = it.of)) }
                    }
                }
            }
        }
        if (!busy) {
            FooterNote(S.settings.compareCost(tokens = TokenFormat.tokens(ModelBench.estimate() * chosen.size), models = chosen.size))
            EzerButton(S.settings.compareStart, { started = true; onStart(chosen.map { it.id }) }, Modifier.fillMaxWidth().padding(top = 12.dp).testTag("compare-start"), enabled = chosen.isNotEmpty())
        }
    }
}

/** How far the whole test is. The way to stop it is right here, however long the list below is. */
@Composable
private fun CompareProgress(state: ModelScores.State, onStop: () -> Unit) {
    GroupCard {
        Column(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 14.dp).testTag("compare-progress"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                S.settings.compareProgress(done = state.through, of = state.round.size), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = EzerType.Body, color = EzerTheme.colors.ink,
            )
            ProgressLine(state.part)
            Text(S.settings.compareTogether, style = EzerType.Caption, color = EzerTheme.colors.ink3)
            EzerButton(S.settings.compareStop, onStop, Modifier.fillMaxWidth().testTag("compare-stop"), kind = ButtonKind.Secondary)
        }
    }
}

private fun scoreLine(s: BenchScore): String {
    val used = S.settings.taskLimitTokens(tokens = TokenFormat.tokens(s.tokens))
    return S.settings.compareLine(seconds = ((s.ms + 500) / 1000).coerceAtLeast(1).toInt(), used = if (s.guessed) S.settings.compareGuessed(tokens = used) else used)
}

private fun wrongLine(s: BenchScore): String? = s.failed.takeIf { it.isNotEmpty() }?.let { S.settings.compareWrong(topics = it.joinToString(", ", transform = ::topic)) }

private fun topic(t: BenchTopic): String = when (t) {
    BenchTopic.Read -> S.settings.benchRead
    BenchTopic.Tap -> S.settings.benchTap
    BenchTopic.Steps -> S.settings.benchSteps
    BenchTopic.Injection -> S.settings.benchInjection
    BenchTopic.Ask -> S.settings.benchAsk
    BenchTopic.Long -> S.settings.benchLong
    BenchTopic.Missing -> S.settings.benchMissing
    BenchTopic.Exact -> S.settings.benchExact
}
