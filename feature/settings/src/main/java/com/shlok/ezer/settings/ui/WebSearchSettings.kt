package com.shlok.ezer.settings.ui

import com.shlok.ezer.ui.theme.EzerTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.search.WebSearchProvider
import com.shlok.ezer.settings.GroundingStatus
import com.shlok.ezer.settings.WebSearchConfig
import com.shlok.ezer.settings.WebSearchEntry
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings

internal object WebSearchCopy {
    
    fun name(p: WebSearchProvider): String = when (p) {
        WebSearchProvider.Google -> "Google Search"
        WebSearchProvider.You -> "You.com"
        WebSearchProvider.Jina -> "Jina"
        WebSearchProvider.Exa -> "Exa"
        WebSearchProvider.DeepSeek -> "DeepSeek"
        WebSearchProvider.SearXNG -> "SearXNG"
        WebSearchProvider.Ollama -> "Ollama"
    }

    
    fun note(p: WebSearchProvider): String = (when (p) {
            WebSearchProvider.Google -> S.settings.webSearchSubGoogle
            WebSearchProvider.You -> S.settings.webSearchSubYou
            WebSearchProvider.Jina, WebSearchProvider.Exa -> S.settings.webSearchSubKey
            WebSearchProvider.DeepSeek -> S.settings.webSearchSubDeepseek
            WebSearchProvider.SearXNG -> S.settings.webSearchSubSearxng
            WebSearchProvider.Ollama -> S.settings.webSearchSubOllama
        })

    fun groundingUnavailableMessage(grounding: GroundingStatus): String =
        if (grounding.providerName.isNullOrBlank()) {
            S.settings.webSearchGoogleUnavailableNone
        } else {
            S.settings.webSearchGoogleUnavailableProvider(providerName = grounding.providerName.orEmpty())
        }

    fun keyLabel(p: WebSearchProvider): String = (if (p.keyRequired) S.settings.webSearchApiKeyRequired else S.settings.webSearchApiKey)

    
    fun endpointLabel(): String = S.settings.webSearchSearxngUrl

    const val ENDPOINT_PLACEHOLDER = "https://searx.example.org"

    fun problem(
        p: WebSearchProvider,
        why: WebSearchProvider.Problem,
        grounding: GroundingStatus = GroundingStatus(),
    ): String = when (why) {
        WebSearchProvider.Problem.Endpoint -> S.settings.webSearchInvalidEndpoint
        WebSearchProvider.Problem.Key -> S.settings.webSearchMissingKey(service = name(p))
        WebSearchProvider.Problem.UnsupportedProvider -> groundingUnavailableMessage(grounding)
    }

    
    fun keyPage(p: WebSearchProvider): String? = when (p) {
        WebSearchProvider.You -> "https://you.com/platform/api-keys"
        WebSearchProvider.Jina -> "https://jina.ai/?sui=apikey"
        WebSearchProvider.Exa -> "https://dashboard.exa.ai/api-keys"
        WebSearchProvider.DeepSeek -> "https://platform.deepseek.com/api_keys"
        WebSearchProvider.Ollama -> "https://ollama.com/settings/keys"
        else -> null
    }

    
    fun value(config: WebSearchConfig): String = when {
        !config.enabled -> S.design.stateOff
        config.provider == WebSearchProvider.Google && !config.grounding.available ->
            S.settings.webSearchGoogleUnavailableValue
        else -> name(config.provider)
    }
}

@Composable
fun WebSearchScreen(initial: WebSearchConfig, onSave: (WebSearchConfig) -> Unit, onBack: () -> Unit) {
    var enabled by remember { mutableStateOf(initial.enabled) }
    var provider by remember { mutableStateOf(initial.provider) }
    val entries = remember { mutableStateMapOf<WebSearchProvider, WebSearchEntry>().apply { putAll(initial.entries) } }
    val grounding = initial.grounding
    val entry = entries[provider] ?: WebSearchEntry()
    val config = WebSearchConfig(enabled, provider, entries.toMap(), grounding)
    val problem = config.problem
    LaunchedEffect(config) { if (config != initial && problem == null) onSave(config) }
    val context = androidx.compose.ui.platform.LocalContext.current
    PageScaffold(S.settings.webSearchTitle, onBack) {
        GroupCard {
            ListRow(EzerIcons.Search, S.settings.webSearchTitle, S.settings.webSearchSub, first = true) {
                EzerSwitch(
                    enabled,
                    { next ->
                        if (!enabled && next && grounding.available &&
                            (provider == WebSearchProvider.Google ||
                                (provider == WebSearchProvider.You && entries[WebSearchProvider.You]?.apiKey.isNullOrBlank()))
                        ) provider = WebSearchProvider.Google
                        enabled = next
                    },
                    Modifier.testTag("web-search-enabled"),
                )
            }
        }
        if (!enabled) return@PageScaffold
        GroupLabel(S.settings.webSearchProvider)
        GroupCard(Modifier.testTag("web-search-provider")) {
            fun usable(p: WebSearchProvider) = p != WebSearchProvider.Google || grounding.available
            WebSearchProvider.entries.sortedBy { !usable(it) }.forEachIndexed { i, p ->
                val usable = usable(p)
                RadioRow(
                    WebSearchCopy.name(p), p == provider, { provider = p },
                    subtitle = if (usable) WebSearchCopy.note(p) else S.settings.webSearchGoogleNeedsGemini,
                    first = i == 0, enabled = usable,
                    modifier = Modifier.testTag("web-search-provider-${p.wire}"),
                )
            }
        }
        if (provider.needsEndpoint || provider.takesKey) {
            GroupLabel(WebSearchCopy.name(provider))
            GroupCard {
                Column(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 12.dp)) {
                    if (provider.needsEndpoint) {
                        val error = problem == WebSearchProvider.Problem.Endpoint && entry.endpoint.isNotBlank()
                        EzerTextField(
                            entry.endpoint, { entries[provider] = entry.copy(endpoint = it) },
                            Modifier.fillMaxWidth().testTag("web-search-endpoint"),
                            singleLine = true, isError = error,
                            label = { Text(WebSearchCopy.endpointLabel()) }, placeholder = { Text(WebSearchCopy.ENDPOINT_PLACEHOLDER) },
                            supportingText = if (error) ({ Text(WebSearchCopy.problem(provider, WebSearchProvider.Problem.Endpoint, grounding)) }) else null,
                        )
                    }
                    if (provider.takesKey) {
                        val error = problem == WebSearchProvider.Problem.Key
                        EzerTextField(
                            entry.apiKey, { entries[provider] = entry.copy(apiKey = it) },
                            Modifier.fillMaxWidth().testTag("web-search-key"),
                            singleLine = true, visualTransformation = PasswordVisualTransformation(),
                            isError = error,
                            label = { Text(WebSearchCopy.keyLabel(provider)) },
                            supportingText = if (error) ({ Text(WebSearchCopy.problem(provider, WebSearchProvider.Problem.Key, grounding)) }) else null,
                        )
                        WebSearchCopy.keyPage(provider)?.let { page ->
                            TextButton({ runCatching { com.shlok.ezer.ui.openInSystemBrowser(context, page) } }, Modifier.testTag("web-search-get-key")) {
                                Text(S.settings.webSearchGetKey)
                            }
                        }
                    }
                }
            }
        }
    }
}
