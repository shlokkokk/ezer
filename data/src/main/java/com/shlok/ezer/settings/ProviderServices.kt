package com.shlok.ezer.settings

import com.shlok.ezer.core.engine.model.KeyText
import com.shlok.ezer.core.engine.model.KeyPool
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.engine.model.GeminiTtsModel
import com.shlok.ezer.core.engine.model.OpenAiSpeechModel
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsModel
import com.shlok.ezer.core.engine.model.GeminiImageModel
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageModel
import com.shlok.ezer.core.engine.model.ImageModelWithBackups
import com.shlok.ezer.core.engine.model.ModelSwitches
import com.shlok.ezer.core.engine.model.VideoModelWithBackups
import com.shlok.ezer.core.engine.model.OpenAiImagesModel
import com.shlok.ezer.core.model.VideoEndpoint
import com.shlok.ezer.core.model.VideoModel
import com.shlok.ezer.core.model.ListFailure
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.engine.model.ModelCatalog
import com.shlok.ezer.core.model.ModelEndpoint
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelListResult
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.engine.model.ModelSession
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.engine.search.GoogleGroundingSearch
import com.shlok.ezer.core.search.WebSearch
import com.shlok.ezer.core.engine.model.ProactiveBudget
import com.shlok.ezer.core.engine.proactive.ProactiveCall
import com.shlok.ezer.core.engine.proactive.TargetedModel
import com.shlok.ezer.core.engine.proactive.TriageTarget
import com.shlok.ezer.core.engine.model.Tariffs
import com.shlok.ezer.core.model.usage.UsagePurpose
import com.shlok.ezer.core.model.usage.UsageSource
import com.shlok.ezer.core.engine.model.metered
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit
import com.shlok.ezer.settings.ProviderStore.GroundingTarget
import com.shlok.ezer.settings.ProviderStore.Companion.http
import com.shlok.ezer.settings.ProviderStore.Companion.modelHttp
import com.shlok.ezer.settings.ProviderStore.Companion.PROBE_ID
import com.shlok.ezer.settings.ProviderStore.Companion.PROBE_SYSTEM
import com.shlok.ezer.settings.ProviderStore.Companion.PROBE_TEXT
import com.shlok.ezer.settings.ProviderStore.Companion.PROBE_TOOL
import com.shlok.ezer.settings.ProviderStore.Companion.PROBE_MAX_TOKENS
import com.shlok.ezer.settings.ProviderStore.Companion.adapterFor
import com.shlok.ezer.settings.ProviderStore.Companion.get

fun ProviderStore.proactiveModel(session: ModelSession = ModelSession.fresh(), call: ProactiveCall = ProactiveCall.Triage): ChatModel? =
    proactiveTargeted(call, session)?.model

fun ProviderStore.proactiveTarget(): TriageTarget? = proactiveConfig()?.let { (_, cfg) -> targetOf(cfg) }

fun ProviderStore.proactiveTargeted(call: ProactiveCall, session: ModelSession = ModelSession.fresh()): TargetedModel? =
    proactiveConfig()?.let { (role, cfg) ->
        TargetedModel(targetOf(cfg), meteredWith(cfg, role, session, UsagePurpose.Proactive, { checkProactiveBudget() }, call, { _, started -> checkProactiveRetry(started) }))
    }

internal fun ProviderStore.proactiveConfig(): Pair<ModelRole, ProviderConfig>? =
    configFor(ModelRole.Light)?.let { ModelRole.Light to it } ?: configFor(ModelRole.Main)?.let { ModelRole.Main to it }

internal fun ProviderStore.targetOf(cfg: ProviderConfig) = TriageTarget(cfg.providerId, provider(cfg.providerId)?.name ?: cfg.name, cfg.model)

internal fun ProviderStore.meteredWith(
    cfg: ProviderConfig, role: ModelRole, session: ModelSession, purpose: UsagePurpose, beforeCall: (UsageSource) -> Unit,
    call: ProactiveCall = ProactiveCall.Triage,
    beforeRetry: (UsageSource, Int) -> Unit = { _, _ -> },
    effortOverride: String? = null,
    useRoleEffort: Boolean = true,
): ChatModel {
    val p = provider(cfg.providerId)
    val listed = listedOf(cfg)
    val source = UsageSource(cfg.providerId, p?.name ?: cfg.name, cfg.model, purpose,
        tariff = Tariffs.forEndpoint(adapterFor(cfg, listed?.endpoint).second))
    val settings = p?.contextSettings?.get(cfg.model)
    val configured = if (settings == null) cfg.copy(capabilities = cfg.capabilities.copy(
        compactionEveryRounds = TEMP_COMPACTION_EVERY_ROUNDS,
    )) else cfg.copy(capabilities = cfg.capabilities.copy(
        contextTokens = settings.windowTokens ?: cfg.capabilities.contextTokens,
        compactionTriggerTokens = settings.triggerTokens,
        compactionEveryRounds = TEMP_COMPACTION_EVERY_ROUNDS,
    ))
    val roleEffort = if (useRoleEffort) effortOverride ?: _roles.value.reasoningEffort(role) else effortOverride
    val (effort, cap) = if (purpose == UsagePurpose.Proactive) {
        ProactiveModelSetup.of(adapterFor(cfg, listed?.endpoint).first, ReasoningOptions.of(cfg, listed), roleEffort, call)
    } else roleEffort to null
    return modelFactory(configured, apiKey(cfg.id), listed?.endpoint, ClientSetup(
        headers(p?.sessionHeader, session), maxOutputTokens = cap, reasoningEffort = effort,
        thinkingTypes = listed?.thinkingTypes, readTimeoutSeconds = settings?.readTimeoutSeconds,
        serviceTier = p?.requestedServiceTier(cfg.model, listed?.endpoint),
    )).metered(source, usage, beforeRetry = beforeRetry, beforeCall = beforeCall)
}

internal fun ProviderStore.checkProactiveBudget() = ProactiveBudget.check(proactiveUsage(), proactiveLimit(), proactiveCalls())

internal fun ProviderStore.checkProactiveRetry(started: Int) =
    ProactiveBudget.check(proactiveUsage(), proactiveLimit(), proactiveCalls() + started)

/** Returns a stored Gemini Developer API key (`Kind.Gemini` only). */
fun ProviderStore.geminiDeveloperApiKey(): String? = synchronized(this) { geminiDeveloperKey()?.second }

fun ProviderStore.geminiDeveloperKeyRotation(): ProviderKeyRotation? =
    synchronized(this) { geminiDeveloperKey()?.first }?.let(::keyRotation)

/** The keys of the first saved account that has one at the same host as [endpoint]. A key never goes to another host. */
fun ProviderStore.keysAtHostOf(endpoint: String): ProviderKeyRotation? {
    val at = endpoint.toHttpUrlOrNull() ?: return null
    val account = _providers.value.firstOrNull { p ->
        val url = p.baseUrl.trim().toHttpUrlOrNull()
        url != null && url.host == at.host && url.port == at.port && url.scheme == at.scheme && providerKeys(p.id).isNotEmpty()
    } ?: return null
    return keyRotation(account.id)
}

private fun ProviderStore.geminiDeveloperKey(): Pair<String, String>? {
    fun stored(providerId: String): String? =
        providerKeys(providerId).firstOrNull()?.takeIf { key -> key.all { ch -> ch.code in 33..126 } }
    val mainCfg = configFor(ModelRole.Main)
    if (mainCfg?.kind == ProviderConfig.Kind.Gemini) stored(mainCfg.providerId)?.let { return mainCfg.providerId to it }
    return _providers.value.asSequence()
        .filter { it.kind == ProviderConfig.Kind.Gemini }
        .firstNotNullOfOrNull { p -> stored(p.id)?.let { p.id to it } }
}

internal fun ProviderStore.resolveGrounding(): GroundingTarget? {
    val cfg = configFor(ModelRole.Main) ?: return null
    val p = provider(cfg.providerId)
    val providerName = p?.name?.ifBlank { null } ?: ProviderConnection.displayName(cfg)
    val endpoint = listedOf(cfg)?.endpoint
    val (kind, baseUrl) = adapterFor(cfg, endpoint)
    return when (kind) {
        ProviderConfig.Kind.Gemini -> {
            val key = apiKey(cfg.id)?.trim().orEmpty()
            val cleanModel = cfg.model.trim().removePrefix("models/").trim()
            val cleanBase = baseUrl.trim()
            val validUrl = cleanBase.isNotEmpty() &&
                cleanModel.isNotEmpty() &&
                (cleanBase.trimEnd('/') + "/v1beta/models/$cleanModel:generateContent").toHttpUrlOrNull() != null
            if (key.isBlank() || !KeyText.isHeaderLegal(key) || !validUrl) {
                GroundingTarget.Unsupported(providerName)
            } else {
                GroundingTarget.Gemini(providerName, cleanBase, key, cfg.model, p?.sessionHeader, cfg.providerId)
            }
        }
        else -> GroundingTarget.Unsupported(providerName)
    }
}

/** Whether Google Search grounding is available for the active main model. */
fun ProviderStore.groundingStatus(): GroundingStatus = when (val target = resolveGrounding()) {
    null -> GroundingStatus(available = false, providerName = null)
    is GroundingTarget.Unsupported -> GroundingStatus(available = false, providerName = target.providerName)
    is GroundingTarget.Gemini -> GroundingStatus(available = true, providerName = target.providerName)
}

/** Builds a Google Search grounding client for the main model, or null when unsupported/unconfigured. */
fun ProviderStore.googleGroundingSearch(session: ModelSession = ModelSession.fresh()): WebSearch? =
    when (val target = resolveGrounding()) {
        null, is GroundingTarget.Unsupported -> null
        is GroundingTarget.Gemini -> {
            val pool = keyRotation(target.providerId)
            GoogleGroundingSearch.forGemini(
                baseUrl = target.baseUrl,
                apiKey = target.apiKey,
                model = target.model,
                client = http,
                headers = headers(target.sessionHeader, session),
                keySupplier = pool?.nextKey,
                keyLedger = pool?.keyLedger,
            )
        }
    }

fun ProviderStore.ttsModel(choice: VoiceChoice, capabilities: TtsCapabilities): TtsModel? {
    val p = provider(choice.providerId) ?: return null
    val model = choice.model.trim()
    if (p.baseUrl.trim().toHttpUrlOrNull() == null) return null
    val client = modelHttp.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
    val header = headers(p.sessionHeader, ModelSession.fresh())
    val pool = keyRotation(p.id)
    val key = pool?.nextKey?.invoke() ?: providerKeys(p.id).firstOrNull()
    return when (choice.protocol) {
        TtsProtocol.OpenAiSpeech -> OpenAiSpeechModel(p.baseUrl, key, model, capabilities, client, header,
            keySupplier = pool?.nextKey, keyLedger = pool?.keyLedger)
        TtsProtocol.GeminiTts -> GeminiTtsModel(p.baseUrl, key.orEmpty(), model, capabilities, client, header,
            keySupplier = pool?.nextKey, keyLedger = pool?.keyLedger)
        TtsProtocol.AndroidSystem -> null
    }
}

fun Provider.canGenerateImages(): Boolean = Vendors.of(this)?.let { it.imageFor(this) != null }
    ?: (kind == ProviderConfig.Kind.OpenAiCompat || kind == ProviderConfig.Kind.Gemini || kind == ProviderConfig.Kind.OpenAiResponses)

fun Provider.imageProtocol(): ImageProtocol = Vendors.of(this)?.imageFor(this)?.protocol
    ?: if (kind == ProviderConfig.Kind.Gemini) ImageProtocol.GeminiImage else ImageProtocol.OpenAiImages

fun ProviderStore.imageModel(choice: ImageChoice, capabilities: ImageCapabilities, settings: ImageModelSettings? = null): ImageModel? {
    if (choice.model.isBlank()) return null
    val client = modelHttp.newBuilder().readTimeout(180, TimeUnit.SECONDS).build()
    settings?.service(choice.providerId)?.let { service ->
        val key = settings.serviceKey(service.id)
        val header = headers(null, ModelSession.fresh())
        return when (service.protocol) {
            ImageProtocol.OpenAiImages -> OpenAiImagesModel(service.baseUrl, key, choice.model, capabilities, client, header)
            ImageProtocol.GeminiImage -> GeminiImageModel(service.baseUrl, key.orEmpty(), choice.model, capabilities, client, header)
            else -> com.shlok.ezer.core.engine.model.VendorImageModel(service.protocol.dialect!!, service.baseUrl, key, choice.model, capabilities, client, header)
        }
    }
    val p = provider(choice.providerId)?.takeIf { it.canGenerateImages() } ?: return null
    val header = headers(p.sessionHeader, ModelSession.fresh())
    val pool = keyRotation(p.id)
    val key = pool?.nextKey?.invoke() ?: providerKeys(p.id).firstOrNull()
    return when (p.imageProtocol()) {
        ImageProtocol.OpenAiImages -> OpenAiImagesModel(p.baseUrl, key, choice.model, capabilities, client, header,
            keySupplier = pool?.nextKey, keyLedger = pool?.keyLedger)
        ImageProtocol.GeminiImage -> GeminiImageModel(p.baseUrl, key.orEmpty(), choice.model, capabilities, client, header,
            keySupplier = pool?.nextKey, keyLedger = pool?.keyLedger)
        else -> com.shlok.ezer.core.engine.model.VendorImageModel(p.imageProtocol().dialect!!, p.baseUrl, key, choice.model, capabilities, client, header,
            keySupplier = pool?.nextKey, keyLedger = pool?.keyLedger)
    }
}

/** The chosen image model with its backups. A backup whose account is gone is left out. Null when none can run. */
fun ProviderStore.imageModelWithBackups(settings: ImageModelSettings, switches: ModelSwitches? = null): ImageModel? {
    val state = settings.state.value
    fun build(choice: ImageChoice) = settings.capabilities(choice)?.let { imageModel(choice, it, settings) }
    val all = (listOfNotNull(state.choice) + state.backups).mapNotNull(::build)
    return if (all.isEmpty()) null else if (all.size == 1) all.single() else ImageModelWithBackups(all, switches)
}

fun ProviderStore.videoModelWithBackups(settings: VideoSettings, switches: ModelSwitches? = null): VideoModel? {
    val state = settings.state.value
    val all = (listOfNotNull(state.choice) + state.backups).mapNotNull { videoModel(it, settings) }
    return if (all.isEmpty()) null else if (all.size == 1) all.single() else VideoModelWithBackups(all, switches)
}

fun ProviderStore.videoModel(choice: VideoChoice?, settings: VideoSettings? = null): VideoModel? {
    val ready = VideoProviders.resolve(choice, providers.value, settings?.state?.value?.services.orEmpty())
        as? VideoSelection.Ready ?: return null
    val target = ready.target
    val p = target.provider
    val pool = p?.let { keyRotation(it.id) }
    val raw = if (p == null) settings?.serviceKey(target.id) else pool?.nextKey?.invoke() ?: providerKeys(p.id).firstOrNull()
    val key = raw?.trim()?.takeIf { it.isNotEmpty() && KeyText.isHeaderLegal(it) } ?: return null
    val client = modelHttp.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()
    val header = headers(p?.sessionHeader, ModelSession.fresh())
    return target.backend.create(VideoEndpoint(target.baseUrl.trim(), key, ready.model, client, header, pool?.nextKey, pool?.keyLedger))
}

suspend fun ProviderStore.probe(
    kind: ProviderConfig.Kind, baseUrl: String, apiKey: String?, sessionHeader: String?,
    model: String, endpoint: ModelEndpoint?, caps: Capabilities,
    providerId: String = "",
): ProbeResult {
    val probeKey = apiKey?.let { KeyPool.shared.parseKeys(it).firstOrNull() ?: it }
    val cfg = ProviderConfig(PROBE_ID, kind, baseUrl, model, caps.copy(toolCalls = true), providerId = providerId)
    val m = modelFactory(cfg, probeKey, endpoint, ClientSetup(headers(sessionHeader, ModelSession.fresh()), PROBE_MAX_TOKENS))
    return try {
        val reply = m.complete(PROBE_SYSTEM, listOf(Message(Role.User, listOf(Part.Text(PROBE_TEXT)), Author.Ezer)), listOf(PROBE_TOOL))
        if (reply.parts.any { it is Part.ToolCall }) ProbeResult.ToolCalled else ProbeResult.NoToolCall
    } catch (e: ModelError) {
        ProbeResult.Failed(e)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ProbeResult.Failed(ModelError.BadResponse(e.message.orEmpty(), e))
    }
}

fun ProviderStore.listedOf(cfg: ProviderConfig): ListedModel? =
    provider(cfg.providerId)?.models?.firstOrNull { it.id == cfg.model }

suspend fun ProviderStore.listModels(kind: ProviderConfig.Kind, baseUrl: String, apiKey: String?, sessionHeader: String? = null): ModelListResult {
    val probeKey = apiKey?.let { KeyPool.shared.parseKeys(it).firstOrNull() ?: it }
    val listed = modelLister(kind, baseUrl, probeKey, headers(sessionHeader, ModelSession.fresh()))
    val noList = (listed as? ModelListResult.Failed)?.reason == ListFailure.NotSupported || (listed as? ModelListResult.Ok)?.models?.isEmpty() == true
    if (!noList) return listed
    return com.shlok.ezer.core.engine.model.ModelFacts.listed(baseUrl)?.let { ModelListResult.Ok(it, fromCatalog = true) } ?: listed
}

suspend fun ProviderStore.listModels(p: Provider): ModelListResult {
    if (p.kind != ProviderConfig.Kind.ChatGpt && p.kind != ProviderConfig.Kind.Xai) {
        val key = activeApiKey(p.id) ?: providerKeys(p.id).firstOrNull()
        return listModels(p.kind, p.baseUrl, key, p.sessionHeader)
    }
    val token = try {
        if (p.kind == ProviderConfig.Kind.ChatGpt) tokensFor(p.id).get(fresh = false) else accountTokensFor(p.id).get(fresh = false)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: ModelError.SignInExpired) {
        return ModelListResult.Failed(ListFailure.Auth)
    } catch (e: ModelError) {
        return ModelListResult.Failed(if (e is ModelError.Network || e is ModelError.Proxy) ListFailure.of(e) else ListFailure.Server)
    }
    val base = provider(p.id)?.baseUrl ?: p.baseUrl
    return listModels(p.kind, base, token, p.sessionHeader)
}
