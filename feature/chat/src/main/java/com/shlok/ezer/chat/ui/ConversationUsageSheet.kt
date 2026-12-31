package com.shlok.ezer.chat.ui

import androidx.activity.compose.BackHandler
import com.shlok.ezer.ui.components.EzerSheet
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.currentModelAllowance
import com.shlok.ezer.core.model.usage.ConversationUsage
import com.shlok.ezer.settings.AllowanceRoute
import com.shlok.ezer.settings.ModelChoice
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.allowanceText
import com.shlok.ezer.settings.rememberAllowanceQuery
import com.shlok.ezer.i18n.TokenFormat
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.chat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationUsageSheet(
    id: String?, onDismiss: () -> Unit,
    
    onOpenUsage: () -> Unit = {},
    
    store: ProviderStore? = null,
    
    mainOverride: ModelChoice? = null,
) {
    val c = EzerTheme.colors
    BackHandler(onBack = onDismiss)
    EzerSheet(onDismissRequest = onDismiss) {
        ConversationUsageContent(id, onDismiss, onOpenUsage, store, mainOverride)
    }
}

@Composable
internal fun ConversationUsageContent(
    id: String?, onDismiss: () -> Unit, onOpenUsage: () -> Unit, store: ProviderStore?, mainOverride: ModelChoice? = null,
) {
    val c = EzerTheme.colors
    val context = LocalContext.current
    val providers = remember(context, store) { store ?: ProviderStore.get(context) }
    val updates = remember(id, context) {
        val usage = if (id == null) flowOf(ConversationUsage()) else ConversationStore.shared(context).observeUsage(id)
        usage.map { Result.success(it) }.catch { emit(Result.failure(it)) }
    }
    val result by updates.collectAsStateWithLifecycle(initialValue = null)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
        .padding(start = 20.dp, end = 20.dp, bottom = 20.dp).testTag("conversation-usage-sheet")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(S.chat.usageTitle, Modifier.weight(1f), style = EzerType.Title, color = c.ink)
            IconButton(onClick = onDismiss, modifier = Modifier.offset(x = 12.dp).testTag("close-conversation-usage")) {
                Icon(EzerIcons.Close, S.design.reportClose, tint = c.ink2)
            }
        }
        val usage = result?.getOrNull()
        when {
            usage != null -> {
                ConversationTokens(usage)
                CurrentModelSection(providers, mainOverride)
                RequestContextDetails(usage)
            }
            result == null -> CircularProgressIndicator(Modifier.padding(top = 12.dp).size(24.dp))
            else -> Text(S.chat.usageAllowanceUnavailable, color = c.ink2)
        }
        UsageDetailLink { onDismiss(); onOpenUsage() }
    }
}

@Composable
private fun ConversationTokens(usage: ConversationUsage) {
    val c = EzerTheme.colors
    if (usage.input + usage.output == 0L) return Text(S.chat.usageNothingYet, style = EzerType.Caption, color = c.ink2)
    val total = "${TokenFormat.compactTokens(usage.input + usage.output)} ${TokenFormat.UNIT}"
    Text(if (usage.partial) S.chat.conversationTokensPartial(tokens = total) else S.chat.conversationTokens(tokens = total),
        Modifier.padding(top = 16.dp), style = EzerType.BodyStrong, color = c.ink)
    CountRow(S.design.metricsInputTokens, TokenFormat.compactTokens(usage.input))
    CountRow(S.design.metricsOutputTokens, TokenFormat.compactTokens(usage.output))
    CountRow(S.chat.cacheRate, usage.cacheRate?.let(TokenFormat::percent) ?: S.design.traceUnknown)
    if (usage.cacheRate != null) Text(S.chat.cacheCoverage(cached = TokenFormat.compactTokens(usage.cached), total = TokenFormat.compactTokens(usage.cacheReportedInput)), style = EzerType.Hint, color = c.ink2)
}

@Composable
private fun CurrentModelSection(store: ProviderStore, mainOverride: ModelChoice?) {
    val roles by store.roles.collectAsStateWithLifecycle()
    val configs by store.configs.collectAsStateWithLifecycle()
    val groups by store.groups.collectAsStateWithLifecycle()
    val providers by store.providers.collectAsStateWithLifecycle()
    val revisions by store.providerKeyRevisions.collectAsStateWithLifecycle()
    val current = remember(roles, configs, groups, providers, mainOverride) { currentModelAllowance(store, mainOverride) }
        ?: return
    PartLabel(S.chat.currentModel)
    Text(current.modelLabel, Modifier.padding(top = 2.dp), style = EzerType.BodyStrong, color = EzerTheme.colors.ink)
    current.providers.forEach { provider ->
        AllowanceLine(provider, store, revisions[provider.id] ?: 0L)
    }
}

@Composable
private fun AllowanceLine(provider: Provider, store: ProviderStore, revision: Long) {
    val route = AllowanceRoute.forProvider(provider)
    // Most services have no way to ask what is left; saying so in every chat tells nobody anything.
    if (route.source == null && !route.selfHosted) return
    val query = rememberAllowanceQuery(provider, route.source, store, revision)
    val current = query.value
    val value = when {
        query.loading -> S.chat.usageAllowanceLoading
        current != null -> allowanceText(current)
        route.source != null -> S.chat.usageAllowanceUnavailable
        route.selfHosted -> S.chat.usageAllowanceSelfHosted
        else -> S.chat.usageAllowanceUnavailable
    }
    CountRow(provider.name, value)
}

@Composable
private fun UsageDetailLink(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClickLabel = S.chat.usageViewDetails) { onClick() }
            .padding(vertical = 12.dp)
            .testTag("conversation-usage-open-detail"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(S.chat.usageViewDetails, Modifier.weight(1f), style = EzerType.Body, color = EzerTheme.colors.ink)
        RowChevron()
    }
}

@Composable
private fun RequestContextDetails(usage: ConversationUsage) {
    val c = EzerTheme.colors
    val snapshot = usage.latest ?: return
    PartLabel(S.chat.requestContext)
    Text(S.chat.requestSize(model = snapshot.model, step = snapshot.step, tokens = TokenFormat.compactTokens(snapshot.total), most = TokenFormat.compactTokens(snapshot.window.toLong())), style = EzerType.Caption, color = c.ink2)
    val parts = listOf(S.chat.contextInstructions to snapshot.instructions, S.chat.contextDialogue to snapshot.dialogue,
        S.chat.contextReferences to snapshot.references, S.chat.contextTools to snapshot.toolsAndMedia,
        S.chat.contextRuntime to snapshot.runtime)
    val colors = c.series + listOf(c.seriesOther, c.ink)
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(8.dp).clip(CircleShape)) {
        parts.forEachIndexed { index, (_, amount) ->
            if (amount > 0) Spacer(Modifier.fillMaxHeight().weight(amount.toFloat()).background(colors[index]))
        }
    }
    parts.forEachIndexed { index, (label, amount) ->
        val share = if (snapshot.total == 0L) 0.0 else amount.toDouble() / snapshot.total
        CountRow(label, "${TokenFormat.compactTokens(amount)} · ${TokenFormat.percent(share)}", colors[index])
    }
}

@Composable
private fun PartLabel(text: String) =
    Text(text, Modifier.padding(top = 20.dp, bottom = 4.dp).semantics { heading() }, style = EzerType.Label, color = EzerTheme.colors.ink2)

@Composable
private fun CountRow(label: String, value: String, color: Color? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (color != null) Spacer(Modifier.size(8.dp).background(color, CircleShape))
        Text(label, Modifier.weight(1f), style = EzerType.Caption, color = EzerTheme.colors.ink2)
        // Numbers and signs read from left to right in every language.
        Text(value, style = EzerType.Label.copy(textDirection = TextDirection.Ltr), color = EzerTheme.colors.ink, maxLines = 1)
    }
}
