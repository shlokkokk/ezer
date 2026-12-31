package com.shlok.ezer.settings

import com.shlok.ezer.core.engine.agent.model.GroupPool
import com.shlok.ezer.core.engine.agent.model.PoolMember
import com.shlok.ezer.core.engine.agent.model.RetryingChatModel
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.model.AnthropicModel
import com.shlok.ezer.core.engine.model.ClientHeaders
import com.shlok.ezer.core.engine.model.GeminiModel
import com.shlok.ezer.core.engine.model.ModelFacts
import com.shlok.ezer.core.engine.model.ModelSession
import com.shlok.ezer.core.engine.model.OpenAiCompatModel
import com.shlok.ezer.core.engine.model.OutputLimit
import com.shlok.ezer.core.engine.model.ResponsesModel
import com.shlok.ezer.core.engine.model.metered
import com.shlok.ezer.core.model.BearerToken
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.MemberKey
import com.shlok.ezer.core.model.ModelEndpoint
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelGroup
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.usage.UsagePurpose
import com.shlok.ezer.core.model.usage.UsageSource
import com.shlok.ezer.settings.ProviderStore.Companion.XAI_ACCOUNT
import com.shlok.ezer.settings.ProviderStore.Companion.adapterFor
import com.shlok.ezer.settings.ProviderStore.Companion.get
import com.shlok.ezer.settings.ProviderStore.Companion.http
import java.util.concurrent.TimeUnit

fun ProviderStore.configFor(role: ModelRole): ProviderConfig? = configFor(role, _roles.value)

fun ProviderStore.configFor(role: ModelRole, choices: RoleChoices): ProviderConfig? {
    val id = choices.resolveConfig(role)
        ?: choices.resolveGroup(role)?.let(::group)?.enabledMembers?.firstOrNull()?.configId ?: return null
    val cfg = _configs.value.firstOrNull { it.id == id } ?: return null
    val sees = role == ModelRole.Vision || ModelOptions.seesImages(cfg.capabilities.vision,
        provider(cfg.providerId)?.visionOverrides?.get(cfg.model), usedForVision = choices.resolveConfig(ModelRole.Vision) == cfg.id)
    return if (sees == cfg.capabilities.vision) cfg else cfg.copy(capabilities = cfg.capabilities.copy(vision = sees))
}

fun ProviderStore.usableMainChoice(choice: ModelChoice?): ModelChoice? = when (choice) {
    is ModelChoice.Model -> choice.takeIf { c ->
        _configs.value.any { it.id == c.configId && it.canUseForChat() && it.capabilities.toolCalls }
    }
    is ModelChoice.Group -> choice.takeIf { groupUsable(it.groupId, ModelRole.Main) }
    null -> null
}

fun ProviderStore.effectiveRoles(
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): RoleChoices {
    val current = _roles.value.let { r ->
        if (mainEffort == null) r else r.copy(reasoningEfforts = r.reasoningEfforts + (ModelRole.Main to mainEffort))
    }.let { r ->
        if (effortCap == null) r
        else r.copy(reasoningEfforts = ModelRole.entries.mapNotNull { role -> effortCap(r.reasoningEfforts[role])?.let { role to it } }.toMap())
    }
    return when (val usable = usableMainChoice(mainOverride)) {
        is ModelChoice.Model -> current.copy(main = usable.configId, mainGroup = null)
        is ModelChoice.Group -> current.copy(main = null, mainGroup = usable.groupId)
        null -> current
    }
}

fun ProviderStore.untestedMainProvider(mainOverride: ModelChoice? = null): Provider? {
    val choices = effectiveRoles(mainOverride)
    val cfg = configFor(ModelRole.Main, choices) ?: return null
    val candidates = choices.resolveGroup(ModelRole.Main)?.let(::group)?.enabledMembers
        ?.mapNotNull { m -> _configs.value.firstOrNull { it.id == m.configId } } ?: listOf(cfg)
    return candidates.firstNotNullOfOrNull { c -> provider(c.providerId)?.takeIf { it.untested(c.model) } }
}

fun ProviderStore.modelFor(
    role: ModelRole,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
): ChatModel? {
    val primary = primaryModelFor(role, session, mainOverride, mainEffort) ?: return null
    return RetryingChatModel(listOf(primary) + fallbackChain(role, session, mainOverride, mainEffort))
}

fun ProviderStore.primaryModelFor(
    role: ModelRole,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): ChatModel? {
    val choices = effectiveRoles(mainOverride, mainEffort, effortCap)
    choices.resolveGroup(role)?.let(::group)?.let { group ->
        if (!groupUsable(group, role)) return null
        return groupModelFor(role, group, session, choices)
    }
    val cfg = configFor(role, choices) ?: return null
    val effort = choices.reasoningEffort(role)?.takeIf { ReasoningOptions.of(cfg, listedOf(cfg))?.levels?.contains(it) == true }
    return meteredWith(cfg, role, session, UsagePurpose.of(role), {},
        effortOverride = effort, useRoleEffort = false)
}

fun ProviderStore.readTimeoutMsFor(role: ModelRole): Long? {
    val choices = effectiveRoles()
    val configs = choices.resolveGroup(role)?.let(::group)?.let { g ->
        if (!groupUsable(g, role)) return null
        g.members.filter { it.enabled }.mapNotNull { m -> _configs.value.firstOrNull { it.id == m.configId }?.takeIf { provider(it.providerId) != null } }
    } ?: listOfNotNull(configFor(role, choices))
    return configs.maxOfOrNull { cfg ->
        val seconds = provider(cfg.providerId)?.contextSettings?.get(cfg.model)?.readTimeoutSeconds?.takeIf { it in MODEL_READ_TIMEOUT_SECONDS }
        (seconds ?: DEFAULT_MODEL_READ_TIMEOUT_SECONDS) * 1_000L
    }
}

internal fun ProviderStore.groupModelFor(
    role: ModelRole,
    group: ModelGroup,
    session: ModelSession,
    choices: RoleChoices = _roles.value,
): ChatModel? {
    val members = group.members.filter { it.enabled }.mapNotNull { m ->
        val cfg = _configs.value.firstOrNull { it.id == m.configId } ?: return@mapNotNull null
        val p = provider(cfg.providerId) ?: return@mapNotNull null
        val effort = memberReasoningEffort(cfg, p, m.reasoningEffort ?: choices.reasoningEffort(role))
        val model = meteredWith(cfg, role, session, UsagePurpose.of(role), {},
            effortOverride = effort, useRoleEffort = false)
        PoolMember(
            key = MemberKey(p.id, cfg.model), model = model, priority = m.priority,
            weight = m.weight.takeIf { it > 0 } ?: 1, costRank = m.costRank, providerName = p.name,
        )
    }
    if (members.isEmpty()) return null
    return GroupPool(
        group, members, health, sticky,
        stickyKey = "${group.id}/${session.id}",
        weightedWeights = weights.forGroup(group.id),
    )
}

internal fun ProviderStore.memberReasoningEffort(cfg: ProviderConfig, p: Provider, effort: String?): String? {
    if (effort == null) return null
    val levels = ReasoningOptions.of(cfg, listedOf(cfg))?.levels ?: return null
    return effort.takeIf { it in levels }
}

fun ProviderStore.configById(configId: String): ProviderConfig? = _configs.value.firstOrNull { it.id == configId }

internal fun ProviderStore.asRole(cfg: ProviderConfig, role: ModelRole): ProviderConfig {
    val sees = role == ModelRole.Vision || ModelOptions.seesImages(cfg.capabilities.vision,
        provider(cfg.providerId)?.visionOverrides?.get(cfg.model), usedForVision = _roles.value.resolve(ModelRole.Vision) == cfg.id)
    return if (sees == cfg.capabilities.vision) cfg else cfg.copy(capabilities = cfg.capabilities.copy(vision = sees))
}

fun ProviderStore.modelForRoleConfig(
    role: ModelRole,
    configId: String,
    session: ModelSession = ModelSession.fresh(),
    roleEffort: String? = _roles.value.reasoningEffort(role),
): ChatModel? {
    val raw = configById(configId) ?: return null
    if (!raw.canUseForChat() && configId !in _roles.value.referenced) return null
    val p = provider(raw.providerId)
    val source = UsageSource(raw.providerId, p?.name ?: raw.name, raw.model, UsagePurpose.of(role))
    val listed = listedOf(raw)
    val settings = p?.contextSettings?.get(raw.model)
    val adjusted = asRole(raw, role)
    val configured = if (settings == null) adjusted.copy(capabilities = adjusted.capabilities.copy(
        compactionEveryRounds = TEMP_COMPACTION_EVERY_ROUNDS,
    )) else adjusted.copy(capabilities = adjusted.capabilities.copy(
        contextTokens = settings.windowTokens ?: adjusted.capabilities.contextTokens,
        compactionTriggerTokens = settings.triggerTokens,
        compactionEveryRounds = TEMP_COMPACTION_EVERY_ROUNDS,
    ))
    val effort = roleEffort?.takeIf { ReasoningOptions.of(configured, listed)?.levels?.contains(it) == true }
    return modelFactory(configured, apiKey(raw.id), listed?.endpoint, ClientSetup(
        headers(p?.sessionHeader, session), reasoningEffort = effort, thinkingTypes = listed?.thinkingTypes,
        readTimeoutSeconds = settings?.readTimeoutSeconds,
        serviceTier = p?.requestedServiceTier(raw.model, listed?.endpoint),
    )).metered(source, usage)
}

fun ProviderStore.fallbackChain(
    role: ModelRole,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): List<ChatModel> {
    val models = ArrayList<ChatModel>()
    val choices = effectiveRoles(mainOverride, mainEffort, effortCap)
    val rolePrimaryId = choices.resolve(role)
    val borrowed = choices[role] == RoleChoice.SameAsMain
    for (id in choices.activeFallbacks(role)) {
        if (id == rolePrimaryId) continue
        // Picked for Main, so it may be blind. A model picked as a backup for images is taken at its word.
        if (borrowed && role == ModelRole.Vision && !canSeeImages(id)) continue
        val m = modelForRoleConfig(role, id, session, choices.reasoningEffort(role)) ?: continue
        models += m
    }
    return models
}

private fun ProviderStore.canSeeImages(configId: String): Boolean {
    val cfg = configById(configId) ?: return false
    return ModelOptions.seesImages(cfg.capabilities.vision, provider(cfg.providerId)?.visionOverrides?.get(cfg.model), usedForVision = false)
}

fun ProviderStore.mainFallbackChain(
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
): List<ChatModel> = fallbackChain(ModelRole.Main, session, mainOverride, mainEffort)

fun ProviderStore.visionFallbackChain(
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
): List<ChatModel> = fallbackChain(ModelRole.Vision, session, mainOverride, mainEffort)

fun ProviderStore.lightFallbackChain(
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
): List<ChatModel> = fallbackChain(ModelRole.Light, session, mainOverride, mainEffort)

fun ProviderStore.mainProviderId(mainOverride: ModelChoice? = null): String? =
    configFor(ModelRole.Main, effectiveRoles(mainOverride))?.providerId

internal fun ProviderStore.headers(sessionHeader: String?, session: ModelSession) = ClientHeaders.of(userAgent, sessionHeader, session)

fun ProviderStore.clientHeaders(p: Provider): Map<String, String> = headers(p.sessionHeader, ModelSession.fresh())

internal fun ProviderStore.buildModel(cfg: ProviderConfig, apiKey: String?, endpoint: ModelEndpoint?, setup: ClientSetup): ChatModel =
    PageValues.rendering(adapter(cfg, apiKey, endpoint, setup))

private fun ProviderStore.adapter(cfg: ProviderConfig, apiKey: String?, endpoint: ModelEndpoint?, setup: ClientSetup): ChatModel {
    val (kind, adapterBase) = adapterFor(cfg, endpoint)
    val baseUrl = if (cfg.kind == ProviderConfig.Kind.Xai) {
        provider(cfg.providerId)?.baseUrl?.takeIf { it.isNotBlank() } ?: adapterBase
    } else adapterBase
    val defaultHttp = http
    val http = setup.readTimeoutSeconds
        ?.takeIf { it in MODEL_READ_TIMEOUT_SECONDS }
        ?.let { seconds -> defaultHttp.newBuilder().readTimeout(seconds.toLong(), TimeUnit.SECONDS).build() }
        ?: defaultHttp
    val pool = keyRotation(cfg.providerId)
    val caps = cfg.capabilities.let { c ->
        if (c.maxOutputTokens != null) c
        else c.copy(maxOutputTokens = provider(cfg.providerId)?.baseUrl?.let { ModelFacts.outputTokens(it, cfg.model) })
    }
    return when (kind) {
        ProviderConfig.Kind.OpenAiCompat ->
            OpenAiCompatModel(
                baseUrl, apiKey, cfg.model, caps, http, endpoint?.reasoningField, setup.headers,
                reasoningEffort = setup.reasoningEffort,
                keySupplier = pool?.nextKey,
                keyLedger = pool?.keyLedger,
            )
        ProviderConfig.Kind.Anthropic -> AnthropicModel(
            baseUrl, apiKey.orEmpty(), cfg.model, caps, http,
            maxTokens = setup.maxOutputTokens,
            headers = setup.headers, reasoningEffort = setup.reasoningEffort, thinkingTypes = setup.thinkingTypes,
            keySupplier = pool?.nextKey,
            keyLedger = pool?.keyLedger,
        )
        ProviderConfig.Kind.Gemini ->
            GeminiModel(
                baseUrl, apiKey.orEmpty(), cfg.model, caps, http, setup.headers, setup.maxOutputTokens,
                reasoningEffort = setup.reasoningEffort,
                keySupplier = pool?.nextKey,
                keyLedger = pool?.keyLedger,
            )
        ProviderConfig.Kind.OpenAiResponses ->
            ResponsesModel(baseUrl, BearerToken.fixed(apiKey), cfg.model, caps, http, headers = setup.headers,
                reasoningEffort = setup.reasoningEffort, serviceTier = setup.serviceTier,
                keySupplier = pool?.nextKey,
                keyLedger = pool?.keyLedger)
        ProviderConfig.Kind.ChatGpt ->
            ResponsesModel(baseUrl, tokensFor(cfg.providerId), cfg.model, caps, http, chatGptPlan = true, headers = setup.headers,
                reasoningEffort = setup.reasoningEffort, serviceTier = setup.serviceTier)
        ProviderConfig.Kind.Xai ->
            ResponsesModel(baseUrl, accountTokensFor(cfg.providerId), cfg.model, caps, http, headers = setup.headers,
                reasoningEffort = setup.reasoningEffort, accountLogin = XAI_ACCOUNT)
    }
}
