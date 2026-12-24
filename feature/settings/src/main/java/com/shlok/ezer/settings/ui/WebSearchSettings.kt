package com.shlok.ezer.settings.ui

import com.shlok.ezer.design.R as DesignR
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.settings.R
import com.shlok.ezer.core.search.WebSearchProvider
import com.shlok.ezer.i18n.tr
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

    
    fun note(p: WebSearchProvider): String = tr(
        when (p) {
            WebSearchProvider.Google -> R.string.web_search_sub_google
            WebSearchProvider.You -> R.string.web_search_sub_you
            WebSearchProvider.Jina, WebSearchProvider.Exa -> R.string.web_search_sub_key
            WebSearchProvider.DeepSeek -> R.string.web_search_sub_deepseek
            WebSearchProvider.SearXNG -> R.string.web_search_sub_searxng
            WebSearchProvider.Ollama -> R.string.web_search_sub_ollama
        },
    )

    fun groundingUnavailableMessage(grounding: GroundingStatus): String =
        if (grounding.providerName.isNullOrBlank()) {
            tr(R.string.web_search_google_unavailable_none)
        } else {
            tr(R.string.web_search_google_unavailable_provider, grounding.providerName)
        }

    fun keyLabel(p: WebSearchProvider): String = tr(if (p.keyRequired) R.string.web_search_api_key_required else R.string.web_search_api_key)

    
    fun endpointLabel(): String = tr(R.string.web_search_searxng_url)

    const val ENDPOINT_PLACEHOLDER = "https://searx.example.org"

    fun problem(
        p: WebSearchProvider,
        why: WebSearchProvider.Problem,
        grounding: GroundingStatus = GroundingStatus(),
    ): String = when (why) {
        WebSearchProvider.Problem.Endpoint -> tr(R.string.web_search_invalid_endpoint)
        WebSearchProvider.Problem.Key -> tr(R.string.web_search_missing_key, name(p))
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
        !config.enabled -> tr(DesignR.string.state_off)
        config.provider == WebSearchProvider.Google && !config.grounding.available ->
            tr(R.string.web_search_google_unavailable_value)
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
    PageScaffold(stringResource(R.string.web_search_title), onBack) {
        GroupCard {
            ListRow(EzerIcons.Search, stringResource(R.string.web_search_title), stringResource(R.string.web_search_sub), first = true) {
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
        GroupLabel(stringResource(R.string.web_search_provider))
        GroupCard(Modifier.testTag("web-search-provider")) {
            fun usable(p: WebSearchProvider) = p != WebSearchProvider.Google || grounding.available
            WebSearchProvider.entries.sortedBy { !usable(it) }.forEachIndexed { i, p ->
                val usable = usable(p)
                RadioRow(
                    WebSearchCopy.name(p), p == provider, { provider = p },
                    subtitle = if (usable) WebSearchCopy.note(p) else stringResource(R.string.web_search_google_needs_gemini),
                    first = i == 0, enabled = usable,
                    modifier = Modifier.testTag("web-search-provider-${p.wire}"),
                )
            }
        }
        if (provider.needsEndpoint || provider.takesKey) {
            GroupLabel(WebSearchCopy.name(provider))
            GroupCard {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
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
                                Text(stringResource(R.string.web_search_get_key))
                            }
                        }
                    }
                }
            }
        }
    }
}
