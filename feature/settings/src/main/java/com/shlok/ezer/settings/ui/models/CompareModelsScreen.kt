package com.shlok.ezer.settings.ui.models

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shlok.ezer.core.model.bench.BenchScore
import com.shlok.ezer.core.model.bench.BenchTopic
import com.shlok.ezer.core.model.bench.ModelBench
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
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.theme.EzerTheme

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
    val busy = state.running != null || state.waiting.isNotEmpty()
    PageScaffold(S.settings.compareTitle, onBack) {
        PageIntro(S.settings.compareIntro(count = ModelBench.size))
        if (models.isEmpty()) {
            EmptyNote(S.settings.compareNone)
            return@PageScaffold
        }
        // The best first, and of two that are equally good the faster one.
        val done = models.filter { it.id in state.scores }.sortedWith(compareByDescending<ComparedModel> { state.scores.getValue(it.id).passed }.thenBy { state.scores.getValue(it.id).ms })
        if (done.isNotEmpty()) {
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
                val now = when {
                    m.id == state.running -> S.settings.compareAtWork(step = state.step, of = ModelBench.size)
                    m.id in state.waiting -> S.settings.compareWaiting
                    error != null -> S.settings.compareError(reason = error.ifBlank { S.settings.compareNoAnswer })
                    else -> null
                }
                ListRow(null, m.name, subtitle = m.provider, detail = now, detailColor = if (error != null && !busy) EzerTheme.colors.warn else Color.Unspecified, first = i == 0, titleMaxLines = 1) {
                    EzerSwitch(m.id !in left, { on -> left = if (on) left - m.id else left + m.id }, enabled = !busy)
                }
            }
        }
        val action = Modifier.fillMaxWidth().padding(top = 12.dp)
        if (busy) {
            EzerButton(S.settings.compareStop, onStop, action.testTag("compare-stop"), kind = ButtonKind.Secondary)
        } else {
            FooterNote(S.settings.compareCost(tokens = TokenFormat.tokens(ModelBench.estimate() * chosen.size), models = chosen.size))
            EzerButton(S.settings.compareStart, { onStart(chosen.map { it.id }) }, action.testTag("compare-start"), enabled = chosen.isNotEmpty())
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
