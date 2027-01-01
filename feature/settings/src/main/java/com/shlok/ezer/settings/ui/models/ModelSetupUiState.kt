package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.core.engine.model.signInWithChatGpt
import com.shlok.ezer.core.engine.model.KeyText
import com.shlok.ezer.core.model.ModelGroup
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.engine.net.LocalHosts
import com.shlok.ezer.settings.ModelOption
import com.shlok.ezer.settings.ModelOptions
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderConnection
import com.shlok.ezer.settings.ProviderPreset
import com.shlok.ezer.settings.ProviderPresets
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.RoleChoice
import com.shlok.ezer.settings.RoleChoices
import com.shlok.ezer.settings.SignInTarget
import com.shlok.ezer.settings.configFor
import com.shlok.ezer.settings.markVerified
import com.shlok.ezer.settings.openRouterAccount
import com.shlok.ezer.settings.rememberModels
import com.shlok.ezer.voice.SpeechChoice
import com.shlok.ezer.voice.SystemCapability
import com.shlok.ezer.voice.model.VoiceCatalogSnapshot
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings

sealed interface ListState {
    data object Idle : ListState
    data object Running : ListState
    data class Failed(val message: String) : ListState
}

data class ChatGptAccount(val email: String, val signedIn: Boolean)

enum class AccountProvider(val target: SignInTarget) {
    Xai(SignInTarget.Xai), OpenRouter(SignInTarget.OpenRouter);

    companion object {
        fun of(target: SignInTarget): AccountProvider? = entries.firstOrNull { it.target == target }
    }
}

data class SubscriptionAccount(val label: String, val signedIn: Boolean)

data class AccountSignInUi(
    val provider: AccountProvider? = null,
    val running: Boolean = false,
    val userCode: String = "",
    val openUrl: String = "",
    val expiresAtMs: Long = 0,
    val failure: String? = null,
)

interface SignInBrowser {
    fun open(url: String)
    fun returnToApp()
    
    fun page(failure: String?): String
}

internal fun baseUrlProblem(raw: String): String? {
    val trimmed = raw.trim()
    return when {
        trimmed.isEmpty() -> S.settings.modelNeedUrl
        !trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true) ->
            S.settings.modelUrlScheme
        trimmed.contains("{account_id}") -> S.settings.modelUrlAccountId
        Provider.cleanBaseUrl(trimmed) == null -> S.settings.providerUrlInvalid
        else -> null
    }
}

data class AddForm(
    val preset: String,
    val kind: ProviderConfig.Kind,
    val baseUrl: String,
    val apiKey: String,
    
    val keyNotice: KeyText.Notice = KeyText.Notice.None,
    val test: ListState = ListState.Idle,
    val model: String = "",
    val noList: Boolean = false,
    val name: String = "",
    val manual: Boolean = false,
    val nickname: String = "",
    
    val customUrl: Boolean = false,
    
    val progress: TestProgress? = null,
) {
    
    val showModel: Boolean get() = noList || manual

    
    val typedModel: String get() = if (showModel) model.trim() else ""

    val isCloudflare: Boolean get() = preset == "Cloudflare Workers AI"

    val accountId: String
        get() = if (baseUrl.contains("/accounts/") && !baseUrl.contains("{account_id}")) {
            baseUrl.substringAfter("/accounts/").substringBefore("/").trim()
        } else ""

    val isCustom: Boolean get() = preset == ProviderPresets.custom.label

    
    val isSelfHosted: Boolean get() = presetFor(preset).selfHosted

    
    val urlEditable: Boolean get() = (customUrl || isCustom || isSelfHosted || presetFor(preset).urlEditable) && !isCloudflare

    val urlProblem: String?
        get() = baseUrlProblem(baseUrl)

    
    val unencryptedWarning: String?
        get() = if (urlProblem == null && LocalHosts.unencryptedRemote(baseUrl)) S.settings.modelUrlUnencrypted else null

    
    val keyRequired: Boolean get() = !isSelfHosted && !(isCustom && kind == ProviderConfig.Kind.OpenAiCompat)

    
    val keyRejected: Boolean get() = keyNotice == KeyText.Notice.IllegalCharacters

    val canTest: Boolean get() =
        urlProblem == null && !keyRejected && (!keyRequired || apiKey.isNotBlank()) && test != ListState.Running && (!noList || model.isNotBlank())

    
    val canSaveUntested: Boolean get() =
        urlProblem == null && !keyRejected && (!keyRequired || apiKey.isNotBlank()) && test != ListState.Running

    
    val suggestedPreset: ProviderPreset? get() = if (isCustom && urlProblem == null) ProviderPresets.forHost(baseUrl) else null

    
    val presetKindMismatch: Boolean
        get() = suggestedPreset?.let { s -> ProviderPresets.forBaseUrl(baseUrl.trim()) == s && kind != s.kind } == true

    
    val exampleKind: ProviderConfig.Kind get() = suggestedPreset?.kind ?: kind

    val defaultName: String
        get() = when {
            isCloudflare && accountId.isNotBlank() -> {
                val shortId = if (accountId.length >= 8) "${accountId.take(4)}…${accountId.takeLast(4)}" else accountId
                "$preset ($shortId)"
            }
            else -> ProviderConnection.nameForUrl(baseUrl)
        }

    
    val providerName: String
        get() = when {
            isCustom -> name.trim().ifEmpty { defaultName }
            isCloudflare -> name.trim().ifEmpty { defaultName }
            else -> preset
        }

    
    val sessionHeader: String? get() = presetFor(preset).sessionHeader ?: ProviderPresets.forBaseUrl(baseUrl.trim())?.sessionHeader

    
    val familyTokens: List<String> get() = presetFor(preset).familyTokens.ifEmpty { ModelOptions.familyOf(baseUrl) }

    companion object {
        fun of(p: ProviderPreset) = AddForm(p.label, p.kind, p.baseUrl, "")
        fun presetFor(label: String): ProviderPreset = ProviderPresets.all.firstOrNull { it.label == label } ?: ProviderPresets.custom
    }
}

data class TestProgress(val listed: Int? = null, val fromCatalog: Boolean = false, val trying: String? = null)

data class SavedProvider(val id: String, val fromCatalog: Boolean)

data class ModelSetupUi(
    val form: AddForm,
    val formOpen: Boolean = false,
    val providers: List<Provider> = emptyList(),
    val configs: List<ProviderConfig> = emptyList(),
    val roles: RoleChoices = RoleChoices(),
    val groups: List<ModelGroup> = emptyList(),
    val keyed: Set<String> = emptySet(),
    val providerKeyMap: Map<String, List<String>> = emptyMap(),
    
    val rejectedProviderKeys: Map<String, Set<String>> = emptyMap(),
    val listing: Map<String, ListState> = emptyMap(),
    
    val chatGptAccount: ChatGptAccount? = null,
    
    val chatGptSignIn: ListState = ListState.Idle,
    
    val chatGptWelcome: Boolean = false,
    
    val chatGptRevokeUnconfirmed: Boolean = false,
    
    val xaiAccount: SubscriptionAccount? = null,
    
    val openRouterAccount: SubscriptionAccount? = null,
    
    val accountSignIn: AccountSignInUi = AccountSignInUi(),
    
    val signedInProvider: String? = null,
    
    val probeNote: String? = null,
    
    val pickToProbe: String? = null,
    
    val saved: SavedProvider? = null,
    
    val manualPick: Map<String, ListState> = emptyMap(),

    /** The model each entry of [manualPick] is about. */
    val tried: Map<String, String> = emptyMap(),
    
    val retest: Map<Pair<String, String>, ListState> = emptyMap(),
    
    val speech: SpeechChoice = SpeechChoice.Auto,
    val systemSpeech: SystemCapability = SystemCapability(available = false, onDevice = false),
    
    val sttCatalog: VoiceCatalogSnapshot? = null,
    
    val speechTesting: String? = null,
) {
    
    val showForm: Boolean get() = formOpen || providers.isEmpty()

    
    val canNext: Boolean get() = roles.hasMain

    
    fun configFor(role: ModelRole): ProviderConfig? =
        (roles.resolveConfig(role) ?: groups.firstOrNull { it.id == roles.resolveGroup(role) }?.enabledMembers?.firstOrNull()?.configId)
            ?.let { id -> configs.firstOrNull { it.id == id } }

    
    fun configOf(id: String): ProviderConfig? = configs.firstOrNull { it.id == id }

    
    fun usable(group: ModelGroup, role: ModelRole): Boolean =
        group.usableFor(role) { id -> configOf(id)?.capabilities }

    fun providerOf(cfg: ProviderConfig): Provider? = providers.firstOrNull { it.id == cfg.providerId }

    
    fun options(p: Provider): List<ModelOption> = ModelOptions.ofProvider(p, configs)

    
    fun sortedOptions(p: Provider): List<ModelOption> = ModelOptions.ofProvider(p, configs, includeTts = true)
        .sortedBy { if (rolesOf(p.id, it.id).isNotEmpty()) 0 else 1 }

    
    fun rolesOf(providerId: String, model: String): List<ModelRole> =
        ModelRole.entries.filter { role -> configFor(role)?.let { it.providerId == providerId && it.model == model } == true }

    
    fun rolesOf(p: Provider): List<ModelRole> = ModelRole.entries.filter { configFor(it)?.providerId == p.id }

    
    fun usedChatModels(p: Provider): List<String> =
        roles.referenced.mapNotNull { id -> configs.firstOrNull { it.id == id && it.providerId == p.id }?.model }
            .distinct().filter { it.isNotBlank() }

    
    fun unverified(p: Provider): List<String> = usedChatModels(p).filter(p::untested)

    
    fun untested(p: Provider): Boolean = p.savedUntested

    
    fun signedOut(p: Provider): Boolean = when {
        p.kind == ProviderConfig.Kind.ChatGpt -> chatGptAccount?.signedIn != true
        p.kind == ProviderConfig.Kind.Xai -> xaiAccount?.signedIn != true
        p.signIn != null -> p.id !in keyed
        else -> false
    }

    
    fun picked(role: ModelRole, providerId: String, model: String): Boolean {
        val id = (roles[role] as? RoleChoice.Model)?.configId ?: return false
        return configs.firstOrNull { it.id == id }?.let { it.providerId == providerId && it.model == model } == true
    }
}
