package com.shlok.ezer.settings

import com.shlok.ezer.core.engine.model.ModelSwitches
import com.shlok.ezer.core.engine.model.DecisionModelWithBackups
import com.shlok.ezer.core.engine.model.NamedDecisionModel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import android.content.Context
import com.shlok.ezer.core.model.decision.DecisionConfig
import com.shlok.ezer.core.model.decision.DecisionModel
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.model.KeyPool
import com.shlok.ezer.core.model.decision.DecisionProtocol
import com.shlok.ezer.core.engine.model.GoogleDecisionModel
import com.shlok.ezer.core.engine.model.SystemOneDecisionModel
import com.shlok.ezer.core.model.usage.UsagePurpose
import com.shlok.ezer.core.model.usage.UsageSink
import com.shlok.ezer.core.model.usage.UsageSource
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import kotlinx.coroutines.flow.Flow
import com.shlok.ezer.core.engine.net.NetProxy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** Independent, opt-in decision service. Its key never enters the public state or the provider store. */
class DecisionSettings(
    private val dir: File,
    private val cipher: KeyCipher,
    private val usage: UsageSink = UsageSink { _, _ -> },
    
    private val geminiKeyRotation: () -> ProviderKeyRotation? = { null },
    /** The keys of a saved account at the same host as an endpoint, so its key is not typed twice. */
    private val savedKeys: (endpoint: String) -> ProviderKeyRotation? = { null },
    private val geminiKeyProvider: () -> String? = { null },
) {
    private val file = File(dir, "decision-model.bin")
    private val mutable = MutableStateFlow(runCatching { read()?.first }.getOrNull() ?: DecisionConfig())
    val state: StateFlow<DecisionConfig> = mutable.asStateFlow()
    private val mutableBackups = MutableStateFlow(runCatching { record()?.let(::backupsIn) }.getOrNull().orEmpty().map { it.first })

    /** Tried in this order when the service in [state] fails. */
    val backups: StateFlow<List<DecisionConfig>> = mutableBackups.asStateFlow()

    @Synchronized fun apiKey(): String = runCatching {
        read()?.takeIf { it.first == state.value }?.second.orEmpty()
    }.getOrDefault("")

    fun storedGeminiApiKey(): String = runCatching { geminiKeyProvider()?.trim().orEmpty() }.getOrDefault("")

    private fun effectiveApiKey(config: DecisionConfig, explicitKey: String): String {
        val trimmed = explicitKey.trim()
        if (trimmed.isNotEmpty()) return trimmed
        return if (config.protocol == DecisionProtocol.Google) storedGeminiApiKey() else savedKey(config.endpoint)
    }

    /** The key a saved account would lend to [endpoint], or blank when there is none. */
    fun savedKey(endpoint: String): String =
        if (!DecisionConfig.isValidEndpoint(endpoint.trim())) "" else runCatching { savedKeys(endpoint.trim())?.nextKey?.invoke()?.trim().orEmpty() }.getOrDefault("")

    fun canSave(config: DecisionConfig, apiKey: String): Boolean = valid(config, effectiveApiKey(config, apiKey))

    fun canTest(config: DecisionConfig, apiKey: String): Boolean =
        valid(config.copy(enabled = true), effectiveApiKey(config, apiKey))

    /** Write the complete encrypted record before publishing it to new tasks. No network request is made. */
    @Synchronized fun save(config: DecisionConfig, apiKey: String) {
        val next = config.copy(endpoint = config.endpoint.trim(), model = config.model.trim())
        val key = apiKey.trim()
        require(canSave(next, key)) { "Invalid decision model configuration" }
        // A service cannot be its own backup.
        val rest = runCatching { record()?.let(::backupsIn) }.getOrNull().orEmpty().filterNot { it.first.sameService(next) }
        write(next, key, rest)
    }

    /** Replaces the backups. Each needs a key of its own, a saved account at its host, or a saved Gemini key. */
    @Synchronized fun saveBackups(backups: List<Pair<DecisionConfig, String>>) {
        val clean = backups.map { (c, k) -> c.copy(enabled = true, endpoint = c.endpoint.trim(), model = c.model.trim()) to k.trim() }
            .filterNot { it.first.sameService(state.value) }.distinctBy { it.first.endpoint to it.first.model }.take(MAX_BACKUPS)
        require(clean.all { canSave(it.first, it.second) }) { "Invalid backup decision model" }
        write(state.value, apiKey(), clean)
    }

    /** The backups with the keys typed for them. */
    @Synchronized fun backupsWithKeys(): List<Pair<DecisionConfig, String>> = runCatching { record()?.let(::backupsIn) }.getOrNull().orEmpty()

    private fun DecisionConfig.sameService(other: DecisionConfig) = endpoint == other.endpoint && model == other.model

    private fun write(next: DecisionConfig, key: String, backups: List<Pair<DecisionConfig, String>>) {
        val bytes = buildJsonObject {
            entry(next, key)
            if (backups.isNotEmpty()) put("backups", buildJsonArray { backups.forEach { (c, k) -> add(buildJsonObject { entry(c, k) }) } })
        }.toString().toByteArray(Charsets.UTF_8)
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        try {
            AtomicFiles.write(file, cipher.encrypt(bytes), durable = false, temp = tmp)
            mutable.value = next
            mutableBackups.value = backups.map { it.first }
            KeyPool.shared.register(EXPLICIT_KEY_POOL, KeyPool.shared.parseKeys(key))
        } finally { bytes.fill(0); tmp.delete() }
    }

    /** Disabled, corrupt, unreadable or incomplete settings fall back to the existing models. */
    @Synchronized fun createModel(switches: ModelSwitches? = null): DecisionModel? {
        val config = state.value
        if (!config.enabled) return null
        val all = (listOf(config to apiKey()) + backupsWithKeys()).mapIndexedNotNull { i, (c, key) ->
            if (!canSave(c, key)) null
            else runCatching { NamedDecisionModel(c.model, testModel(c, key, if (i == 0) EXPLICIT_KEY_POOL else "$EXPLICIT_KEY_POOL-$i")) }.getOrNull()
        }
        return if (all.isEmpty()) null else if (all.size == 1) all.single().model else DecisionModelWithBackups(all, switches)
    }

    
    fun testModel(config: DecisionConfig, apiKey: String): DecisionModel = testModel(config, apiKey, EXPLICIT_KEY_POOL)

    private fun testModel(config: DecisionConfig, apiKey: String, pool: String): DecisionModel = PageValues.rendering(adapter(config, apiKey, pool))

    private fun adapter(config: DecisionConfig, apiKey: String, poolId: String): DecisionModel {
        val resolvedKey = effectiveApiKey(config, apiKey)
        val protocol = if (config.protocol == DecisionProtocol.Google) {
            DecisionProtocol.Google
        } else {
            DecisionConfig.inferredProtocol(config.endpoint, config.model)
        }
        val normalized = config.copy(enabled = true, protocol = protocol)
        require(valid(normalized, resolvedKey)) { "Invalid decision model configuration" }
        val endpoint = normalized.endpoint.trim()
        val model = normalized.model.trim()
        val explicitKeys = KeyPool.shared.parseKeys(apiKey)
        val key = explicitKeys.firstOrNull() ?: resolvedKey
        val pool = when {
            explicitKeys.isNotEmpty() -> explicitKeyRotation(explicitKeys, poolId)
            protocol == DecisionProtocol.Google -> geminiKeyRotation()
            else -> savedKeys(endpoint)
        }
        return when (protocol) {
            DecisionProtocol.Google -> {
                val source = UsageSource("google-decision", "Google", model, UsagePurpose.Other)
                GoogleDecisionModel(endpoint, key, model, NetProxy.shared.client(),
                    onUsage = { tokens, attempts -> usage.record(source, tokens, attempts) },
                    keySupplier = pool?.nextKey, keyLedger = pool?.keyLedger)
            }
            DecisionProtocol.SystemOne -> {
                val source = UsageSource("jev-decision", "Jev", model, UsagePurpose.Other)
                SystemOneDecisionModel(endpoint, key, model, NetProxy.shared.client(),
                    onUsage = { tokens, attempts -> usage.record(source, tokens, attempts) },
                    keySupplier = pool?.nextKey, keyLedger = pool?.keyLedger)
            }
        }
    }

    
    private fun explicitKeyRotation(keys: List<String>, poolId: String): ProviderKeyRotation {
        KeyPool.shared.register(poolId, keys)
        return ProviderKeyRotation(
            nextKey = { KeyPool.shared.getActiveKey(poolId) ?: keys.first() },
            keyLedger = KeyPool.shared.ledger(poolId),
        )
    }

    
    fun explicitKeys(): List<String> = KeyPool.shared.parseKeys(apiKey())

    
    val rejectedKeys: Flow<Set<String>> = KeyPool.shared.rejected.map { it[EXPLICIT_KEY_POOL].orEmpty() }

    
    fun reactivateKeys() = KeyPool.shared.reactivate(EXPLICIT_KEY_POOL)

    private fun JsonObjectBuilder.entry(config: DecisionConfig, key: String) {
        put("enabled", config.enabled)
        put("endpoint", config.endpoint)
        put("model", config.model)
        put("protocol", config.protocol.name)
        put("apiKey", key)
    }

    private fun record(): JsonObject? {
        if (!file.isFile) return null
        val bytes = cipher.decrypt(file.readBytes())
        return try { Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as JsonObject } finally { bytes.fill(0) }
    }

    /** A backup that cannot be read is dropped alone; the others and the main service stay. */
    private fun backupsIn(o: JsonObject): List<Pair<DecisionConfig, String>> =
        (o["backups"] as? JsonArray).orEmpty().mapNotNull { runCatching { entryIn(it as JsonObject) }.getOrNull() }.take(MAX_BACKUPS)

    private fun read(): Pair<DecisionConfig, String>? {
        val (config, key) = entryIn(record() ?: return null)
        // Without a key of its own the saved account may be gone by now. The service stays shown, only createModel() skips it.
        check(canSave(config, key) || key.isBlank() && canSave(config.copy(enabled = false), key)) { "Invalid decision model configuration" }
        return config to key
    }

    private fun entryIn(o: JsonObject): Pair<DecisionConfig, String> {
        fun string(name: String) = (o.getValue(name) as JsonPrimitive).content
        val enabled = (o.getValue("enabled") as JsonPrimitive).booleanOrNull ?: error("Invalid enabled state")
        val endpoint = string("endpoint")
        val model = string("model")
        val protocol = (o["protocol"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { raw ->
            DecisionProtocol.entries.firstOrNull { it.name == raw }
        } ?: DecisionConfig.inferredProtocol(endpoint, model)
        return DecisionConfig(enabled, endpoint, model, protocol) to string("apiKey")
    }

    companion object {
        @Volatile private var instance: DecisionSettings? = null
        const val MAX_BACKUPS = 3
        private const val EXPLICIT_KEY_POOL = "decision-explicit-keys"

        fun get(context: Context): DecisionSettings = instance ?: synchronized(this) {
            val app = context.applicationContext
            instance ?: DecisionSettings(
                File(app.filesDir, "settings"),
                KeystoreKeyCipher("ezer-decision-key"),
                (app as? UsageOwner)?.usage ?: UsageSink { _, _ -> },
                geminiKeyRotation = { ProviderStore.get(app).geminiDeveloperKeyRotation() },
                geminiKeyProvider = { ProviderStore.get(app).geminiDeveloperApiKey() },
                savedKeys = { ProviderStore.get(app).keysAtHostOf(it) },
            ).also { instance = it }
        }

        fun valid(config: DecisionConfig, apiKey: String): Boolean =
            DecisionConfig.isValidEndpoint(config.endpoint.trim()) &&
                !(config.protocol == DecisionProtocol.Google && DecisionConfig.isAiPlatformEndpoint(config.endpoint)) &&
                config.model.isNotBlank() &&
                config.model.none(Char::isISOControl) &&
                apiKey.trim().all { it.code in 33..126 } &&
                (!config.enabled || apiKey.isNotBlank())
    }
}

interface UsageOwner {
    val usage: UsageSink
}
