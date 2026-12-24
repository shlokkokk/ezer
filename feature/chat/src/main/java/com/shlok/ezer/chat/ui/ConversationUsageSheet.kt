package com.shlok.ezer.chat.ui

import com.shlok.ezer.design.R as DesignR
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.chat.R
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
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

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
            Text(stringResource(R.string.chat_usage_title), Modifier.weight(1f), style = EzerType.Title, color = c.ink)
            IconButton(onClick = onDismiss, modifier = Modifier.testTag("close-conversation-usage")) {
                Icon(EzerIcons.Close, stringResource(DesignR.string.report_close), tint = c.ink2)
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
            else -> Text(stringResource(R.string.usage_allowance_unavailable), color = c.ink2)
        }
        UsageDetailLink { onDismiss(); onOpenUsage() }
    }
}

@Composable
private fun ConversationTokens(usage: ConversationUsage) {
    val c = EzerTheme.colors
    val total = "${TokenFormat.compactTokens(usage.input + usage.output)} ${TokenFormat.UNIT}"
    Text(stringResource(if (usage.partial) R.string.chat_conversation_tokens_partial else R.string.chat_conversation_tokens, total),
        Modifier.padding(top = 16.dp), style = EzerType.BodyStrong, color = c.ink)
    CountRow(stringResource(DesignR.string.metrics_input_tokens), TokenFormat.compactTokens(usage.input))
    CountRow(stringResource(DesignR.string.metrics_output_tokens), TokenFormat.compactTokens(usage.output))
    CountRow(stringResource(R.string.chat_cache_rate), usage.cacheRate?.let(TokenFormat::percent) ?: stringResource(DesignR.string.trace_unknown))
    if (usage.cacheRate != null) Text(stringResource(R.string.chat_cache_coverage, TokenFormat.compactTokens(usage.cached),
        TokenFormat.compactTokens(usage.cacheReportedInput)), style = EzerType.Hint, color = c.ink2)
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
    GroupLabel(stringResource(R.string.chat_current_model), Modifier.padding(top = 12.dp))
    Text(current.modelLabel, Modifier.padding(top = 2.dp), style = EzerType.BodyStrong, color = EzerTheme.colors.ink)
    current.providers.forEach { provider ->
        AllowanceLine(provider, store, revisions[provider.id] ?: 0L)
    }
}

@Composable
private fun AllowanceLine(provider: Provider, store: ProviderStore, revision: Long) {
    val route = AllowanceRoute.forProvider(provider)
    val query = rememberAllowanceQuery(provider, route.source, store, revision)
    val current = query.value
    val value = when {
        query.loading -> stringResource(R.string.usage_allowance_loading)
        current != null -> allowanceText(current)
        route.source != null -> stringResource(R.string.usage_allowance_unavailable)
        route.selfHosted -> stringResource(R.string.usage_allowance_self_hosted)
        else -> stringResource(R.string.usage_allowance_unsupported)
    }
    CountRow(provider.name, value)
}

@Composable
private fun UsageDetailLink(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.chat_usage_view_details)) { onClick() }
            .padding(vertical = 8.dp, horizontal = 2.dp)
            .testTag("conversation-usage-open-detail"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.chat_usage_view_details), Modifier.weight(1f), style = EzerType.Caption, color = EzerTheme.colors.ink2)
        RowChevron()
    }
}

@Composable
private fun RequestContextDetails(usage: ConversationUsage) {
    val c = EzerTheme.colors
    GroupLabel(stringResource(R.string.chat_request_context), Modifier.padding(top = 12.dp))
    val snapshot = usage.latest
    if (snapshot == null) {
        Text(stringResource(R.string.chat_no_context), style = EzerType.Caption, color = c.ink2)
        return
    }
    Text(stringResource(R.string.chat_request_size, snapshot.model, snapshot.step, TokenFormat.compactTokens(snapshot.total),
        TokenFormat.compactTokens(snapshot.window.toLong())), style = EzerType.Caption, color = c.ink2)
    val parts = listOf(R.string.chat_context_instructions to snapshot.instructions, R.string.chat_context_dialogue to snapshot.dialogue,
        R.string.chat_context_references to snapshot.references, R.string.chat_context_tools to snapshot.toolsAndMedia,
        R.string.chat_context_runtime to snapshot.runtime)
    val colors = c.series + listOf(c.seriesOther, c.ink)
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(8.dp).clip(CircleShape)) {
        parts.forEachIndexed { index, (_, amount) ->
            if (amount > 0) Spacer(Modifier.fillMaxHeight().weight(amount.toFloat()).background(colors[index]))
        }
    }
    parts.forEachIndexed { index, (label, amount) ->
        val share = if (snapshot.total == 0L) 0.0 else amount.toDouble() / snapshot.total
        CountRow(stringResource(label), "${TokenFormat.compactTokens(amount)} · ${TokenFormat.percent(share)}", colors[index])
    }
}

@Composable
private fun CountRow(label: String, value: String, color: Color? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (color != null) Spacer(Modifier.size(8.dp).background(color, CircleShape))
        Text(label, Modifier.weight(1f), style = EzerType.Caption, color = EzerTheme.colors.ink2)
        Text(value, style = EzerType.Label, color = EzerTheme.colors.ink)
    }
}
