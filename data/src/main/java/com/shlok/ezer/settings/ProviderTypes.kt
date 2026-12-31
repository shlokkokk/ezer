package com.shlok.ezer.settings

import com.shlok.ezer.core.engine.agent.context.ContextLimits
import com.shlok.ezer.core.engine.model.ChatGptSession
import com.shlok.ezer.core.engine.model.ClientHeaders
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.core.model.ModelEndpoint
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelProtocol
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.OpenAiServiceTier
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class ProviderConfig(
    val id: String,
    val kind: Kind,
    val baseUrl: String,
    val model: String,
    val capabilities: Capabilities,
    
    val name: String = "",
    
    val providerId: String = "",
) {
    
    enum class Kind {
        OpenAiCompat, Anthropic, Gemini, OpenAiResponses, ChatGpt, Xai;

        
        val protocol: ModelProtocol
            get() = when (this) {
                OpenAiCompat -> ModelProtocol.ChatCompletions
                Anthropic -> ModelProtocol.Messages
                Gemini -> ModelProtocol.GenerateContent
                OpenAiResponses, ChatGpt, Xai -> ModelProtocol.Responses
            }

        companion object {
            
            fun of(protocol: ModelProtocol): Kind = when (protocol) {
                ModelProtocol.ChatCompletions -> OpenAiCompat
                ModelProtocol.Messages -> Anthropic
                ModelProtocol.GenerateContent -> Gemini
                ModelProtocol.Responses -> OpenAiResponses
            }

            
            val withApiKey: List<Kind> = listOf(OpenAiCompat, Anthropic, Gemini, OpenAiResponses)
        }
    }
}

data class Provider(
    val id: String,
    val name: String,
    val kind: ProviderConfig.Kind,
    val baseUrl: String,
    val models: List<ListedModel>? = null,
    val sessionHeader: String? = null,
    val verifiedModels: Set<String> = emptySet(),
    val typedModels: Set<String> = emptySet(),
    
    val signIn: String? = null,
    val savedUntested: Boolean = false,
    
    val contextSettings: Map<String, ModelContextSettings> = emptyMap(),
    
    val visionOverrides: Map<String, Boolean> = emptyMap(),
    
    val serviceTiers: Map<String, OpenAiServiceTier> = emptyMap(),
    
    val ttsModels: Set<String> = emptySet(),
    
    val nickname: String? = null,
) {
    val key: String get() = ProviderConnection.keyOf(kind, baseUrl, name)

    companion object {
        
        const val MAX_NICKNAME = 32

        
        fun cleanNickname(raw: String?): String? {
            val text = raw?.filterNot { it.isISOControl() }?.trim()?.ifEmpty { null } ?: return null
            val n = text.codePointCount(0, text.length)
            return if (n <= MAX_NICKNAME) text else text.substring(0, text.offsetByCodePoints(0, MAX_NICKNAME)).trimEnd()
        }

        
        fun cleanBaseUrl(raw: String): String? {
            val trimmed = raw.trim().ifEmpty { return null }
            if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return null
            if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) return null
            val afterScheme = trimmed.substringAfter("://")
            if (afterScheme.isEmpty() || afterScheme.startsWith("/") || afterScheme.startsWith("\\")) return null
            if (trimmed.contains("{account_id}")) return null
            val url = trimmed.toHttpUrlOrNull() ?: return null
            if (url.host.isBlank()) return null
            if (url.query != null || url.fragment != null) return null
            return url.toString().trimEnd('/')
        }
    }

    fun supportsServiceTier(model: String, endpoint: ModelEndpoint? = models?.firstOrNull { it.id == model }?.endpoint): Boolean {
        if (kind != ProviderConfig.Kind.OpenAiResponses && kind != ProviderConfig.Kind.ChatGpt) return false
        if (endpoint != null && endpoint.protocol != ModelProtocol.Responses) return false
        val url = (endpoint?.adapterBaseUrl ?: baseUrl).toHttpUrlOrNull()
        return url?.isHttps == true && url.host == "api.openai.com"
    }

    internal fun requestedServiceTier(model: String, endpoint: ModelEndpoint?): OpenAiServiceTier? =
        serviceTiers[model]?.takeIf { supportsServiceTier(model, endpoint) }

    
    fun untested(model: String): Boolean =
        kind != ProviderConfig.Kind.ChatGpt && kind != ProviderConfig.Kind.Xai && models?.isEmpty() == true && model !in verifiedModels
}

enum class BaseUrlUpdate { Updated, Unchanged, Invalid, Unsupported, Duplicate, SaveFailed }

val MODEL_READ_TIMEOUT_SECONDS = 1..(Int.MAX_VALUE / 1_000)

internal const val DEFAULT_MODEL_READ_TIMEOUT_SECONDS = 120

const val MAX_FALLBACKS = 8

internal const val TEMP_COMPACTION_EVERY_ROUNDS = 16

data class ModelContextSettings(val windowTokens: Int? = null, val triggerTokens: Int? = null, val readTimeoutSeconds: Int? = null) {
    fun limits(modelWindow: Int): ContextLimits = ContextLimits.of(windowTokens ?: modelWindow, triggerTokens)

    fun validFor(modelWindow: Int): Boolean = (windowTokens == null || windowTokens > 0) &&
        (triggerTokens == null || (triggerTokens > 0 && triggerTokens == limits(modelWindow).trigger)) &&
        (readTimeoutSeconds == null || readTimeoutSeconds in MODEL_READ_TIMEOUT_SECONDS)
}

sealed interface ModelChoice {
    data class Model(val configId: String) : ModelChoice
    data class Group(val groupId: String) : ModelChoice
}

sealed interface RoleChoice {
    
    data class Model(val configId: String) : RoleChoice
    
    data class Group(val groupId: String) : RoleChoice
    data object SameAsMain : RoleChoice
    data object Off : RoleChoice
}

data class RoleChoices(
    val main: String? = null,
    val mainGroup: String? = null,
    val vision: RoleChoice = RoleChoice.Off,
    val light: RoleChoice = RoleChoice.SameAsMain,
    
    val mainFallbacks: List<String> = emptyList(),
    
    val visionFallbacks: List<String> = emptyList(),
    
    val lightFallbacks: List<String> = emptyList(),
    
    val reasoningEfforts: Map<ModelRole, String> = emptyMap(),
) {
    
    fun fallbacks(role: ModelRole): List<String> = when (role) {
        ModelRole.Main -> mainFallbacks
        ModelRole.Vision -> visionFallbacks
        ModelRole.Light -> lightFallbacks
    }

    /** The backups that really stand behind [role]: a role that is the same as Main has those of Main. */
    fun activeFallbacks(role: ModelRole): List<String> =
        if (get(role) == RoleChoice.SameAsMain) mainFallbacks else fallbacks(role)

    fun withFallbacks(role: ModelRole, list: List<String>): RoleChoices = when (role) {
        ModelRole.Main -> copy(mainFallbacks = list)
        ModelRole.Vision -> copy(visionFallbacks = list)
        ModelRole.Light -> copy(lightFallbacks = list)
    }

    
    val hasMain: Boolean get() = main != null || mainGroup != null

    
    operator fun get(role: ModelRole): RoleChoice? = when (role) {
        ModelRole.Main -> mainGroup?.let(RoleChoice::Group) ?: main?.let(RoleChoice::Model)
        ModelRole.Vision -> vision
        ModelRole.Light -> light
    }

    
    fun resolveConfig(role: ModelRole): String? = when (val c = get(role)) {
        is RoleChoice.Model -> c.configId
        RoleChoice.SameAsMain -> resolveConfig(ModelRole.Main)
        is RoleChoice.Group, RoleChoice.Off, null -> null
    }

    
    fun sameModel(first: ModelRole, second: ModelRole): Boolean {
        resolveConfig(first)?.let { return it == resolveConfig(second) }
        val g = resolveGroup(first) ?: return false
        return g == resolveGroup(second)
    }

    
    fun resolveGroup(role: ModelRole): String? = when (val c = get(role)) {
        is RoleChoice.Group -> c.groupId
        RoleChoice.SameAsMain -> resolveGroup(ModelRole.Main)
        is RoleChoice.Model, RoleChoice.Off, null -> null
    }

    
    val referenced: Set<String> get() = ModelRole.entries.mapNotNull(::resolve).toSet() + mainFallbacks + visionFallbacks + lightFallbacks

    
    fun resolve(role: ModelRole): String? = resolveConfig(role)

    
    fun with(role: ModelRole, choice: RoleChoice): RoleChoices? = (when (role) {
        ModelRole.Main -> when (choice) {
            is RoleChoice.Model -> copy(main = choice.configId, mainGroup = null)
            is RoleChoice.Group -> copy(main = null, mainGroup = choice.groupId)
            RoleChoice.SameAsMain, RoleChoice.Off -> null
        }
        ModelRole.Vision -> copy(vision = choice)
        ModelRole.Light -> if (choice == RoleChoice.Off) null else copy(light = choice)
    })?.let { next ->
        if (get(role) == choice) next else next.copy(reasoningEfforts = reasoningEfforts - role)
    }

    fun reasoningEffort(role: ModelRole): String? = when (get(role)) {
        is RoleChoice.Model, is RoleChoice.Group -> reasoningEfforts[role]
        RoleChoice.SameAsMain -> reasoningEfforts[ModelRole.Main]
        else -> null
    }

    
    fun keepOnly(validConfigs: Set<String>, validGroups: Set<String> = emptySet()): RoleChoices {
        fun RoleChoice.gone() = when (this) {
            is RoleChoice.Model -> configId !in validConfigs
            is RoleChoice.Group -> groupId !in validGroups
            else -> false
        }
        val mainModel = main?.takeIf { it in validConfigs }
        val mainGroupId = mainGroup?.takeIf { it in validGroups }
        return RoleChoices(
            main = mainModel,
            mainGroup = if (mainModel == null) mainGroupId else null,
            vision = if (vision.gone()) RoleChoice.Off else vision,
            light = if (light.gone()) RoleChoice.SameAsMain else light,
            mainFallbacks = mainFallbacks.filter { it in validConfigs },
            visionFallbacks = visionFallbacks.filter { it in validConfigs },
            lightFallbacks = lightFallbacks.filter { it in validConfigs },
            reasoningEfforts = reasoningEfforts.filterKeys { role ->
                when (val c = get(role)) {
                    is RoleChoice.Model -> c.configId in validConfigs
                    is RoleChoice.Group -> c.groupId in validGroups
                    else -> false
                }
            },
        )
    }
}

data class ClientSetup(
    val headers: Map<String, String> = emptyMap(),
    val maxOutputTokens: Int? = null,
    val reasoningEffort: String? = null,
    val thinkingTypes: List<String>? = null,
    val readTimeoutSeconds: Int? = null,
    val serviceTier: OpenAiServiceTier? = null,
)

sealed interface ProbeResult {
    
    data object ToolCalled : ProbeResult
    
    data object NoToolCall : ProbeResult
    
    data class Failed(val error: ModelError) : ProbeResult
}
