package com.shlok.ezer.settings

import com.shlok.ezer.core.model.ModelGroup
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.OpenAiServiceTier
import kotlinx.serialization.json.add
import java.io.IOException

fun ProviderStore.choose(role: ModelRole, choice: RoleChoice): Boolean {
    return synchronized(this) {
        if (choice is RoleChoice.Model && configById(choice.configId)?.canUseForChat() != true) return false
        if (choice is RoleChoice.Group && !groupUsable(choice.groupId, role)) return false
        val next = _roles.value.with(role, choice) ?: return false
        if (choice is RoleChoice.Model) {
            _configs.value = _configs.value.map { c ->
                if (c.id != choice.configId) c
                else if (role == ModelRole.Main) c.copy(capabilities = c.capabilities.copy(toolCalls = true))
                else c
            }
        }
        _roles.value = next
        dropMainFromFallbacks()
        prune()
        writeConfig()
        return true
    }
}

fun ProviderStore.ensureConfigId(providerId: String, model: String, caps: Capabilities): String? {
    return synchronized(this) {
        val p = provider(providerId) ?: return null
        val name = model.trim()
        if (name.isEmpty()) return null
        val existing = _configs.value.firstOrNull { it.providerId == p.id && it.model == name }
        if (existing != null) {
            if (!existing.capabilities.toolCalls) {
                _configs.value = _configs.value.map { c ->
                    if (c.id == existing.id) c.copy(capabilities = c.capabilities.copy(toolCalls = true)) else c
                }
                writeConfig()
            }
            return existing.id
        }
        val id = newId()
        save(ProviderConfig(id, p.kind, p.baseUrl, name, caps.copy(toolCalls = true), p.name, p.id), null)
        return id
    }
}

internal fun ProviderStore.dropRoleFromFallbacks(role: ModelRole) {
    val roleId = _roles.value.resolve(role) ?: return
    val current = _roles.value.fallbacks(role)
    if (roleId !in current) return
    _roles.value = _roles.value.withFallbacks(role, current.filter { it != roleId })
}

internal fun ProviderStore.dropMainFromFallbacks() {
    dropRoleFromFallbacks(ModelRole.Main)
}

fun ProviderStore.isMainModel(providerId: String, model: String): Boolean =
    configFor(ModelRole.Main)?.let { it.providerId == providerId && it.model == model } == true

fun ProviderStore.setFallback(role: ModelRole, slot: Int, configId: String?): Boolean {
    return synchronized(this) {
        if (slot < 0 || slot >= MAX_FALLBACKS) return false
        if (configId != null && configById(configId)?.canUseForChat() != true) return false
        val current = _roles.value.fallbacks(role)
        val next = when {
            configId == null -> if (slot in current.indices) current.toMutableList().apply { removeAt(slot) } else return true
            configId in current -> {
                val rest = current.filter { it != configId }
                rest.toMutableList().apply { add(minOf(slot, rest.size), configId) }
            }
            slot in current.indices -> current.toMutableList().apply { this[slot] = configId }
            current.size < MAX_FALLBACKS -> current + configId
            else -> return false
        }
        if (next == current) return true
        _roles.value = _roles.value.withFallbacks(role, next)
        dropRoleFromFallbacks(role)
        prune()
        writeConfig()
        return true
    }
}

internal fun <T> movedFallbacks(chain: List<T>, from: Int, to: Int): List<T>? {
    if (from !in chain.indices || to !in chain.indices) return null
    if (from == to) return chain
    return chain.toMutableList().apply { add(to, removeAt(from)) }
}

fun ProviderStore.moveFallback(role: ModelRole, from: Int, to: Int): Boolean {
    return synchronized(this) {
        val current = _roles.value.fallbacks(role)
        val next = movedFallbacks(current, from, to) ?: return false
        if (next == current) return true
        _roles.value = _roles.value.withFallbacks(role, next)
        writeConfig()
        return true
    }
}

fun ProviderStore.group(id: String): ModelGroup? = _groups.value.firstOrNull { it.id == id }

fun ProviderStore.groupFor(role: ModelRole): ModelGroup? = _roles.value.resolveGroup(role)?.let(::group)

fun ProviderStore.groupUsable(groupId: String, role: ModelRole): Boolean =
    group(groupId)?.usableFor(role) { id -> _configs.value.firstOrNull { it.id == id }?.capabilities } == true

fun ProviderStore.groupUsable(group: ModelGroup, role: ModelRole): Boolean =
    group.usableFor(role) { id -> _configs.value.firstOrNull { it.id == id }?.capabilities }

fun ProviderStore.saveGroup(group: ModelGroup): Boolean {
    return synchronized(this) {
        if (group.members.any { m -> _configs.value.none { it.id == m.configId } }) return false
        val before = group(group.id)?.members?.mapTo(hashSetOf()) { it.configId }.orEmpty()
        if (group.members.any { m -> m.configId !in before && configById(m.configId)?.canUseForChat() != true }) return false
        val usedRoles = ModelRole.entries.filter { role -> (_roles.value[role] as? RoleChoice.Group)?.groupId == group.id }
        if (usedRoles.any { role -> !group.usableFor(role) { id -> _configs.value.firstOrNull { it.id == id }?.capabilities } }) return false
        val i = _groups.value.indexOfFirst { it.id == group.id }
        _groups.value = if (i >= 0) _groups.value.toMutableList().also { it[i] = group } else _groups.value + group
        repairGroupRoles()
        _roles.value = _roles.value.keepOnly(_configs.value.map { it.id }.toSet(), usableGroupIds())
        prune()
        writeConfig()
        return true
    }
}

fun ProviderStore.deleteGroup(groupId: String) {
    synchronized(this) {
        _groups.value = _groups.value.filterNot { it.id == groupId }
        _roles.value = _roles.value.keepOnly(_configs.value.map { it.id }.toSet(), usableGroupIds())
        prune()
        writeConfig()
    }
}

fun ProviderStore.ensureConfig(providerId: String, model: String, caps: Capabilities): String? {
    return synchronized(this) {
        val p = provider(providerId) ?: return null
        if (model.isBlank()) return null
        _configs.value.firstOrNull { it.providerId == p.id && it.model == model }?.let { return it.id }
        val id = newId()
        save(ProviderConfig(id, p.kind, p.baseUrl, model, caps, p.name, p.id), null)
        return id
    }
}

internal fun ProviderStore.usableGroupIds(): Set<String> = _groups.value.filter { g ->
    g.enabledMembers.any { m -> _configs.value.any { it.id == m.configId } }
}.map { it.id }.toSet()

internal fun ProviderStore.repairGroupRoles() {
    var roles = _roles.value
    for (role in ModelRole.entries) {
        val choice = roles[role]
        if (choice !is RoleChoice.Group || groupUsable(choice.groupId, role)) continue
        roles = when (role) {
            ModelRole.Main -> roles.copy(main = null, mainGroup = null)
            ModelRole.Vision -> roles.copy(vision = RoleChoice.Off)
            ModelRole.Light -> roles.copy(light = RoleChoice.SameAsMain)
        }
    }
    _roles.value = roles
}

fun ProviderStore.setReasoningEffort(role: ModelRole, effort: String?): Boolean {
    return synchronized(this) {
        if (_roles.value[role] !is RoleChoice.Model && _roles.value[role] !is RoleChoice.Group) return false
        val cfgs = groupFor(role)?.enabledMembers?.mapNotNull { m -> _configs.value.firstOrNull { it.id == m.configId } }
            ?: listOfNotNull(configFor(role))
        if (cfgs.isEmpty()) return false
        if (effort != null && cfgs.none { cfg ->
                val options = ReasoningOptions.of(cfg, listedOf(cfg))
                options != null && effort in options.levels
            }) return false
        _roles.value = _roles.value.copy(reasoningEfforts =
            if (effort == null) _roles.value.reasoningEfforts - role else _roles.value.reasoningEfforts + (role to effort))
        writeConfig()
        return true
    }
}

fun ProviderStore.setModelContext(configId: String, settings: ModelContextSettings): Boolean {
    return synchronized(this) {
        val cfg = _configs.value.firstOrNull { it.id == configId } ?: return false
        val p = provider(cfg.providerId) ?: return false
        if (!settings.validFor(cfg.capabilities.contextTokens)) return false
        val saved = if (settings == ModelContextSettings()) p.contextSettings - cfg.model
            else p.contextSettings + (cfg.model to settings)
        return saveProviderSettings(p.copy(contextSettings = saved))
    }
}

fun ProviderStore.setModelServiceTier(providerId: String, model: String, tier: OpenAiServiceTier?): Boolean {
    return synchronized(this) {
        val p = provider(providerId) ?: return false
        if (model.isBlank() || !p.supportsServiceTier(model)) return false
        val tiers = if (tier == null) p.serviceTiers - model else p.serviceTiers + (model to tier)
        return saveProviderSettings(p.copy(serviceTiers = tiers))
    }
}

internal fun ProviderStore.saveProviderSettings(p: Provider): Boolean {
    val updated = _providers.value.map { if (it.id == p.id) p else it }
    try {
        writeAtomically(configFile, configJson(updated))
    } catch (_: Exception) {
        return false
    }
    _providers.value = updated
    return true
}

fun ProviderStore.setModelVision(providerId: String, model: String, sees: Boolean): Boolean {
    return synchronized(this) {
        val p = provider(providerId) ?: return false
        _providers.value = _providers.value.map { if (it.id == p.id) p.copy(visionOverrides = p.visionOverrides + (model to sees)) else it }
        writeConfig()
        return true
    }
}

internal fun ProviderStore.saveRoleSelection(
    providers: List<Provider>, configs: List<ProviderConfig>, roles: RoleChoices, groups: List<ModelGroup> = _groups.value,
): Boolean {
    try {
        writeAtomically(configFile, configJson(providers, configs, roles, groups))
    } catch (_: IOException) {
        return false
    }
    _providers.value = providers
    _configs.value = configs
    _groups.value = groups
    _roles.value = roles
    return true
}

fun ProviderStore.setVisionGroundingVerified(verified: Boolean) {
    synchronized(this) {
        val ids = _roles.value.resolveConfig(ModelRole.Vision)?.let { setOf(it) }
            ?: groupFor(ModelRole.Vision)?.enabledMembers?.map { it.configId }?.toSet()
            ?: return
        _configs.value = _configs.value.map { c ->
            if (c.id in ids) c.copy(capabilities = c.capabilities.copy(groundingVerified = verified)) else c
        }
        writeConfig()
    }
}
