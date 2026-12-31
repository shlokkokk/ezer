package com.shlok.ezer.settings

import com.shlok.ezer.core.engine.mcpclient.HttpMcpEndpoint
import com.shlok.ezer.core.engine.mcpclient.LegacySseMcpEndpoint
import com.shlok.ezer.core.engine.mcpclient.McpCatalog
import com.shlok.ezer.core.engine.mcpclient.McpEndpoint
import com.shlok.ezer.core.engine.mcpclient.McpOAuth
import com.shlok.ezer.core.engine.mcpclient.McpRpcEndpoint
import com.shlok.ezer.core.engine.mcpclient.ResilientMcpEndpoint
import com.shlok.ezer.core.engine.mcpclient.McpOAuthException
import com.shlok.ezer.core.engine.mcpclient.McpOAuthTokens
import com.shlok.ezer.core.engine.mcpclient.McpPackageSpec
import com.shlok.ezer.core.engine.mcpclient.McpPreset
import com.shlok.ezer.core.engine.mcpclient.McpPresetResolver
import com.shlok.ezer.core.engine.mcpclient.McpStdioLauncher
import com.shlok.ezer.core.engine.mcpclient.StdioMcpEndpoint
import com.shlok.ezer.core.engine.mcpclient.parseStdioCommand
import com.shlok.ezer.core.engine.mcpclient.McpClientException
import com.shlok.ezer.core.engine.mcpclient.McpConnection
import com.shlok.ezer.core.engine.mcpclient.McpTrust
import com.shlok.ezer.core.engine.net.LocalHosts
import com.shlok.ezer.core.engine.net.NetProxy
import com.shlok.ezer.core.engine.model.LoopbackCallback
import com.shlok.ezer.core.engine.model.finishRefresh
import com.shlok.ezer.core.engine.run.ResourceScope
import com.shlok.ezer.core.engine.workspace.DamagedFiles
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.core.workspace.SandboxError
import com.shlok.ezer.contracts.McpPackageProvisioner
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.Closeable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data

@Serializable
data class McpServerConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    /** restricted | trust-annotations */
    val trust: String = "restricted",
    val timeoutSec: Int = 60,
    val previewChars: Int = 4000,
    val maxCostUnits: Long? = null,
    val allowLocalHttp: Boolean = false,
    
    val transport: String = "streamable-http",
    
    val command: String = "",
    
    val auth: String = "token",
    
    val allowedTools: List<String>? = null,
    
    val headers: Map<String, String> = emptyMap(),
    
    val presetId: String? = null,
    
    val presetSnapshot: McpPreset? = null,
    
    val fieldValues: Map<String, String> = emptyMap(),
)

data class McpHealth(val ok: Boolean, val message: String?, val tools: List<String>, val atMs: Long)

data class McpConnections(
    val connections: List<McpConnection>,
    val close: () -> Unit,
    val failures: List<Pair<String, String>> = emptyList(),
)

data class McpTestResult(val serverName: String?, val instructions: String?, val tools: List<String>)

class McpServerStore(
    private val dir: File,
    cipher: KeyCipher,
    private val clientVersion: String,
    private val http: OkHttpClient = NetProxy.shared.client(
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(70, TimeUnit.SECONDS),
    ),
    
    private val stdio: McpStdioLauncher? = null,
    
    val catalog: McpCatalog = McpCatalog.Empty,
    
    private val packageProvisioner: McpPackageProvisioner? = null,
    
    val packageConsent: McpPackageConsent = McpPackageConsent(File(dir, "mcp-package-consent.json")),
) {
    private val file = File(dir, "mcp-servers.json")
    private val goodFile = File(dir, "mcp-servers.json.good")
    private val secretsFile = SecretMapFile(File(dir, "mcp-server-secrets.bin"), cipher)
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val _servers = MutableStateFlow(loadServers())
    val servers: StateFlow<List<McpServerConfig>> = _servers.asStateFlow()
    private val _savedTokenIds = MutableStateFlow(tokenIdsFrom(loadSecrets()))
    
    val savedTokenIds: StateFlow<Set<String>> = _savedTokenIds.asStateFlow()
    private val oauth = McpOAuth(http)
    private val tokenJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val fieldSecrets = McpFieldSecrets(::loadSecrets, ::saveSecrets)
    private val resolver = McpPresetResolver()
    private val _health = MutableStateFlow<Map<String, McpHealth>>(emptyMap())
    
    val health: StateFlow<Map<String, McpHealth>> = _health.asStateFlow()

    @Synchronized fun add(name: String, url: String, token: String? = null): Result<McpServerConfig> =
        add(McpServerConfig(name = name.trim(), url = url.trim()), token)

    @Synchronized fun add(config: McpServerConfig, token: String? = null): Result<McpServerConfig> {
        validate(config)?.let { return Result.failure(IllegalArgumentException(it)) }
        val next = _servers.value + config
        saveConfigs(next)
        _servers.value = next
        if (!token.isNullOrBlank()) setToken(config.id, token)
        return Result.success(config)
    }

    @Synchronized fun update(config: McpServerConfig): Result<McpServerConfig> {
        validate(config)?.let { return Result.failure(IllegalArgumentException(it)) }
        val previous = _servers.value.firstOrNull { it.id == config.id }
        val next = _servers.value.map { if (it.id == config.id) config else it }
        saveConfigs(next)
        _servers.value = next
        if (previous != null && connectionChanged(previous, config)) {
            _health.update { it - config.id }
        }
        return Result.success(config)
    }

    private fun connectionChanged(old: McpServerConfig, new: McpServerConfig): Boolean =
        old.url != new.url || old.transport != new.transport || old.command != new.command ||
            old.auth != new.auth || old.headers != new.headers ||
            old.allowLocalHttp != new.allowLocalHttp || old.allowedTools != new.allowedTools ||
            old.fieldValues != new.fieldValues

    @Synchronized fun remove(id: String) {
        val next = _servers.value.filterNot { it.id == id }
        saveConfigs(next)
        _servers.value = next
        _health.update { it - id }
        val secrets = loadSecrets().toMutableMap()
        val hadToken = secrets.remove(id) != null
        val hadOAuth = secrets.remove("oauth:$id") != null
        if (hadToken || hadOAuth) saveSecrets(secrets)
        fieldSecrets.clear(id)
    }

    @Synchronized fun setEnabled(id: String, enabled: Boolean) {
        val next = _servers.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
        saveConfigs(next)
        _servers.value = next
    }

    @Synchronized fun token(id: String): String? = loadSecrets()[id]?.takeIf { it.isNotBlank() }

    @Synchronized fun hasToken(id: String): Boolean = id in _savedTokenIds.value

    @Synchronized fun setToken(id: String, token: String?) {
        val secrets = loadSecrets().toMutableMap()
        val normalized = token?.trim()?.takeIf { it.isNotEmpty() }
        val changed = if (normalized == null) {
            secrets.remove(id) != null
        } else {
            secrets.put(id, normalized) != normalized
        }
        if (changed) {
            saveSecrets(secrets)
            _health.update { it - id }
        }
    }

    
    @Synchronized fun clearToken(id: String) = setToken(id, null)

    @Synchronized fun secret(configId: String, fieldId: String): String? = fieldSecrets.get(configId, fieldId)

    @Synchronized fun setSecret(configId: String, fieldId: String, value: String?) = fieldSecrets.set(configId, fieldId, value)

    @Synchronized fun secrets(configId: String): Map<String, String> = fieldSecrets.all(configId)

    /** Build a config from a catalog preset and its non-secret field values. Secrets are supplied later. */
    fun presetConfig(presetId: String, values: Map<String, String>): Result<McpServerConfig> {
        val preset = catalog.presets.find { it.id == presetId }
            ?: return Result.failure(IllegalArgumentException("unknown MCP preset $presetId"))
        val secretIds = preset.fields.filter { it.secret }.map { it.id }.toSet()
        val leaked = secretIds.intersect(values.keys)
        if (leaked.isNotEmpty()) {
            return Result.failure(IllegalArgumentException("secret fields must be supplied separately: ${leaked.sorted().joinToString()}"))
        }
        val resolved = resolver.resolveStructure(preset, values)
        val nonSecret = preset.fields.filter { !it.secret }.map { it.id }.toSet()
        return Result.success(
            McpServerConfig(
                name = preset.name,
                url = resolved.url,
                transport = preset.transport,
                command = resolved.argv.joinToString(" "),
                auth = preset.auth,
                headers = preset.headers,
                presetId = preset.id,
                presetSnapshot = preset,
                fieldValues = values.filterKeys { it in nonSecret },
            ),
        )
    }

    
    @Synchronized fun savePreset(config: McpServerConfig): Result<McpServerConfig> {
        validate(config)?.let { return Result.failure(IllegalArgumentException(it)) }
        val existing = config.presetId?.let { pid -> _servers.value.firstOrNull { it.presetId == pid } }
        val effective = if (existing != null) config.copy(id = existing.id) else config
        val next = if (existing != null) _servers.value.map { if (it.id == existing.id) effective else it } else _servers.value + effective
        saveConfigs(next)
        _servers.value = next
        if (existing != null) dropStaleSecrets(existing, effective)
        return Result.success(effective)
    }

    
    private fun dropStaleSecrets(old: McpServerConfig, new: McpServerConfig) {
        val declared = new.presetSnapshot?.fields?.map { it.id }?.toSet() ?: return
        (fieldSecrets.all(new.id).keys - declared).forEach { fieldSecrets.set(new.id, it, null) }
        val sameTarget = old.url == new.url && old.command == new.command &&
            old.transport == new.transport && old.auth == new.auth
        if (!sameTarget) {
            setToken(new.id, null)
            clearOAuth(new.id)
        }
    }

    /**
     * Connect a preset for the first time: save its config and secrets, then run the normal
     * connection test. On failure the config is kept but disabled, so the user can edit and retry.
     */
    suspend fun connectPreset(
        presetId: String,
        values: Map<String, String>,
        secrets: Map<String, String>,
    ): Result<McpTestResult> {
        val config = presetConfig(presetId, values).getOrElse { return Result.failure(it) }
        val saved = savePreset(config).getOrElse { return Result.failure(it) }
        val declared = saved.presetSnapshot?.fields?.filter { it.secret }?.map { it.id }?.toSet()
        secrets.forEach { (fieldId, value) ->
            if (value.isNotBlank() && (declared == null || fieldId in declared)) setSecret(saved.id, fieldId, value)
        }
        val result = test(saved)
        if (result.isFailure) setEnabled(saved.id, false)
        return result
    }

    /** Resolve a saved preset config from its snapshot plus current field secrets (never the live catalog). */
    private fun resolvedPreset(config: McpServerConfig): com.shlok.ezer.core.engine.mcpclient.ResolvedMcpPreset? {
        val snapshot = config.presetSnapshot ?: return null
        return resolver.resolve(snapshot, config.fieldValues + fieldSecrets.all(config.id))
    }

    
    private fun composeArgv(prefix: List<String>, command: List<String>): List<String> =
        if (prefix.isEmpty() || command.isEmpty()) command
        else listOf(prefix.first() + "/" + command.first()) + command.drop(1)

    
    fun acceptPackage(spec: McpPackageSpec) = packageConsent.accept(spec)

    
    fun packageAccepted(spec: McpPackageSpec): Boolean = packageConsent.accepted(spec)

    fun validate(config: McpServerConfig): String? {
        if (config.name.isBlank()) return "name is required"
        val maxTimeoutSec = if (config.transport == "stdio") 3600 else 600
        if (config.timeoutSec !in 1..maxTimeoutSec) return "timeout must be 1..$maxTimeoutSec seconds"
        config.presetSnapshot?.let { snapshot ->
            val secretIds = snapshot.fields.filter { it.secret }.map { it.id }.toSet()
            val leaked = secretIds.intersect(config.fieldValues.keys)
            if (leaked.isNotEmpty()) return "secret fields must not be stored in plain field values: ${leaked.sorted().joinToString()}"
            val declared = snapshot.fields.map { it.id }.toSet()
            val undeclared = config.fieldValues.keys - declared
            if (undeclared.isNotEmpty()) return "undeclared field values: ${undeclared.sorted().joinToString()}"
        } ?: run {
            if (config.fieldValues.isNotEmpty()) return "field values require a preset snapshot"
        }
        if (config.transport == "stdio") {
            if (config.command.isBlank()) return "command is required"
            if (config.command.length > 4000) return "command is too long"
            if (config.command.any { it == '\n' || it == '\u0000' }) return "command must be one line"
            return null
        }
        val url = config.url.toHttpUrlOrNull() ?: return "invalid URL"
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return "URL must not contain user info"
        if (isBlockedHost(url.host)) return "this host is not allowed"
        if (url.scheme == "http") {
            if (!config.allowLocalHttp) return "HTTP is only allowed for local/private servers after enabling it"
            if (!isLocalHost(url.host)) return "HTTP is only allowed for local/private hosts"
        } else if (url.scheme != "https") {
            return "URL must be https (or http for a local server)"
        }
        return null
    }

    suspend fun test(config: McpServerConfig, workspace: String = SETTINGS_WORKSPACE): Result<McpTestResult> {
        validate(config)?.let { return Result.failure(IllegalArgumentException(it)) }
        val endpoint = openOnce(config, workspace).getOrElse { e ->
            _health.update { it + (config.id to healthFailure(e)) }
            return Result.failure(e)
        }
        return try {
            val name = when (endpoint) {
                is HttpMcpEndpoint -> endpoint.serverName
                is LegacySseMcpEndpoint -> endpoint.serverName
                is StdioMcpEndpoint -> endpoint.serverName
                else -> null
            }
            val instructions = when (endpoint) {
                is HttpMcpEndpoint -> endpoint.instructions
                is LegacySseMcpEndpoint -> endpoint.instructions
                is StdioMcpEndpoint -> endpoint.instructions
                else -> null
            }
            val result = McpTestResult(name, instructions, endpoint.tools().map { it.name })
            _health.update { it + (config.id to McpHealth(true, null, result.tools, System.currentTimeMillis())) }
            Result.success(result)
        } finally {
            (endpoint as? Closeable)?.close()
        }
    }

    
    suspend fun testAll() = coroutineScope {
        _servers.value.filter { it.enabled }.map { config -> async { test(config) } }.awaitAll()
    }

    
    suspend fun connectionsFor(
        owner: ResourceScope,
        resultStore: com.shlok.ezer.core.engine.mcpclient.McpResultStore? = null,
        workspace: String = SETTINGS_WORKSPACE,
        budgetMs: Long = CONNECT_BUDGET_MS,
    ): McpConnections = owner.acquire(Dispatchers.IO, { c: McpConnections -> c.close() }) { connections(resultStore, workspace, budgetMs) }

    
    suspend fun connections(
        resultStore: com.shlok.ezer.core.engine.mcpclient.McpResultStore? = null,
        workspace: String = SETTINGS_WORKSPACE,
        budgetMs: Long = CONNECT_BUDGET_MS,
    ): McpConnections {
        val enabled = _servers.value.filter { it.enabled }
        val done = ConcurrentHashMap<String, Result<McpConnection>>()
        try {
            withTimeoutOrNull(budgetMs) {
                coroutineScope {
                    enabled.map { config -> async { done[config.id] = attempt(config, resultStore, workspace) } }.awaitAll()
                }
            }
        } catch (e: Throwable) {
            done.values.forEach { r -> r.getOrNull()?.let { (it.endpoint as? Closeable)?.let { c -> runCatching { c.close() } } } }
            throw e
        }
        val late = "did not connect within ${(budgetMs + 999) / 1000} s; skipped for this task"
        val attempts = enabled.map { config ->
            config to (done[config.id] ?: Result.failure<McpConnection>(McpClientException(late)).also {
                _health.update { h -> h + (config.id to McpHealth(false, late, emptyList(), System.currentTimeMillis())) }
            })
        }
        val connected = attempts.mapNotNull { (c, r) -> r.getOrNull()?.let { c to it } }
        val failures = attempts.mapNotNull { (c, r) -> r.exceptionOrNull()?.let { c.id to (it.message ?: it.javaClass.simpleName) } }
        val closed = java.util.concurrent.atomic.AtomicBoolean(false)
        return McpConnections(
            connections = connected.map { it.second },
            close = {
                if (closed.compareAndSet(false, true)) connected.forEach { (it.second.endpoint as? Closeable)?.let { c -> runCatching { c.close() } } }
            },
            failures = failures,
        )
    }

    
    private suspend fun attempt(
        config: McpServerConfig,
        resultStore: com.shlok.ezer.core.engine.mcpclient.McpResultStore?,
        workspace: String,
    ): Result<McpConnection> {
        val result = try {
            open(config, workspace)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        val connection: Result<McpConnection> = result.map { endpoint ->
            McpConnection(
                endpoint = endpoint,
                resultStore = resultStore,
                maxCostUnits = config.maxCostUnits,
                previewChars = config.previewChars,
                trust = if (config.trust == "trust-annotations") McpTrust.TrustAnnotations else McpTrust.Restricted,
                allowedTools = config.allowedTools?.toSet(),
                displayName = config.name,
            )
        }
        _health.update {
            it + (config.id to connection.fold(
                onSuccess = { c -> McpHealth(true, null, c.endpoint.tools().map { t -> t.name }, System.currentTimeMillis()) },
                onFailure = { e -> McpHealth(false, e.message ?: e.javaClass.simpleName, emptyList(), System.currentTimeMillis()) },
            ))
        }
        return connection
    }

    
    private suspend fun open(config: McpServerConfig, workspace: String): Result<McpEndpoint> =
        openOnce(config, workspace).map { first ->
            ResilientMcpEndpoint(first) { openOnce(config, workspace).getOrThrow() }
        }

    
    private suspend fun openOnce(
        config: McpServerConfig,
        workspace: String,
    ): Result<McpRpcEndpoint> = try {
        when (config.transport) {
            "stdio" -> {
                val launcher = stdio ?: throw IllegalStateException("stdio MCP servers are not available on this build")
                val resolved = if (config.presetId != null) resolvedPreset(config) else null
                val spec = config.presetSnapshot?.packageSpec
                val argv = if (spec != null) {
                    val provisioner = packageProvisioner
                        ?: throw SandboxError("mcp_package_unavailable", "Package installation is not available on this device.", recoverable = true)
                    composeArgv(
                        provisioner.prepare(workspace, spec, packageConsent.accepted(spec)),
                        resolved?.argv ?: emptyList(),
                    )
                } else {
                    resolved?.argv ?: parseStdioCommand(config.command)
                }
                val environment = resolved?.environment ?: emptyMap()
                StdioMcpEndpoint.connect(
                    serverId = config.id, command = argv, launcher = launcher, workspace = workspace,
                    environment = environment, timeoutSec = config.timeoutSec,
                    clientName = "Ezer", clientVersion = clientVersion,
                ).map { it as McpRpcEndpoint }
            }
            "http-sse" -> LegacySseMcpEndpoint.connect(
                serverId = config.id, url = config.url, http = http,
                timeoutSec = config.timeoutSec,
                clientName = "Ezer", clientVersion = clientVersion,
                headerSource = { authHeaders(config) },
            ).map { it as McpRpcEndpoint }
            else -> HttpMcpEndpoint.connect(
                serverId = config.id, url = config.url, http = http,
                timeoutSec = config.timeoutSec,
                clientName = "Ezer", clientVersion = clientVersion,
                headerSource = { authHeaders(config) },
            ).map { it as McpRpcEndpoint }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun authHeaders(config: McpServerConfig): Map<String, String> {
        if (config.transport == "stdio") return emptyMap()
        // Preset with declared fields: resolve Bearer, secret headers and non-secret headers from
        // the saved snapshot + current secrets, so no secret ever lives in the plain config.
        if (config.auth == "fields") {
            return resolvedPreset(config)?.headers ?: config.headers
        }
        return buildMap {
            putAll(config.headers)
            if (config.auth == "oauth") {
                put("Authorization", "Bearer ${freshOAuthTokens(config.id).accessToken}")
            } else if (config.auth == "token") {
                token(config.id)?.let { put("Authorization", "Bearer $it") }
            }
        }
    }

    private val refreshing = java.util.concurrent.ConcurrentHashMap<String, Mutex>()

    /** One refresh per server at a time: many servers accept a refresh token once, so a second one would sign the user out. */
    internal suspend fun freshOAuthTokens(id: String): McpOAuthTokens {
        fun saved() = oauthTokens(id) ?: throw McpOAuthException("oauth_login_required")
        saved().takeIf { it.isFresh() }?.let { return it }
        return finishRefresh {
            refreshing.getOrPut(id) { Mutex() }.withLock {
                val tokens = saved()
                if (tokens.isFresh()) tokens else oauth.refresh(tokens).also { replaceOAuthTokens(id, tokens, it) }
            }
        }
    }

    @Synchronized fun oauthTokens(id: String): McpOAuthTokens? =
        loadSecrets()["oauth:$id"]?.let { runCatching { tokenJson.decodeFromString<McpOAuthTokens>(it) }.getOrNull() }

    /** The user may have signed out, or in again, while the refresh was running. */
    @Synchronized private fun replaceOAuthTokens(id: String, before: McpOAuthTokens, after: McpOAuthTokens) {
        if (oauthTokens(id) == before) setOAuthTokens(id, after)
    }

    @Synchronized fun setOAuthTokens(id: String, tokens: McpOAuthTokens) {
        val secrets = loadSecrets().toMutableMap()
        secrets["oauth:$id"] = tokenJson.encodeToString(tokens)
        saveSecrets(secrets)
    }

    @Synchronized fun clearOAuth(id: String) {
        val secrets = loadSecrets().toMutableMap()
        if (secrets.remove("oauth:$id") != null) saveSecrets(secrets)
    }

    
    suspend fun authorize(config: McpServerConfig, openBrowser: (String) -> Unit): Result<McpOAuthTokens> {
        validate(config)?.let { return Result.failure(IllegalArgumentException(it)) }
        val serverUrl = config.url.toHttpUrlOrNull() ?: return Result.failure(IllegalArgumentException("invalid URL"))
        return try {
            val callback = withContext(Dispatchers.IO) { LoopbackCallback.open() }
            Result.success(callback.use { cb ->
                val server = oauth.discover(serverUrl)
                val redirect = cb.redirectUri(LoopbackCallback.HOST)
                val registration = oauth.register(server, redirect)
                val attempt = oauth.newAttempt(redirect)
                openBrowser(oauth.authorizeUrl(server, registration, attempt, server.resource))
                var tokens: McpOAuthTokens? = null
                var failure: Exception? = null
                cb.await(
                    timeoutMs = 5 * 60_000L,
                    accept = { it["state"] == attempt.state },
                ) { params ->
                    try {
                        val error = oauth.readCallbackError(params, attempt)
                        if (error != null) {
                            failure = error
                            oauthPage(false)
                        } else {
                            tokens = oauth.exchange(server, registration, oauth.readCode(params, attempt), attempt, server.resource)
                            tokens?.let { setOAuthTokens(config.id, it) }
                            oauthPage(true)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failure = e
                        oauthPage(false)
                    }
                } ?: throw McpOAuthException("oauth_timeout")
                failure?.let { throw it }
                tokens ?: throw McpOAuthException("oauth_no_token")
            })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun healthFailure(e: Throwable): McpHealth =
        McpHealth(false, e.message ?: e.javaClass.simpleName, emptyList(), System.currentTimeMillis())

    
    internal fun oauthPage(ok: Boolean): String {
        val text = (if (ok) S.data.mcpOauthPageOk else S.data.mcpOauthPageFailed)
        return "<html><body><h3>Ezer</h3><p>$text</p></body></html>"
    }

    /** The saved servers, or the last list that could be read. A file that cannot be read is set aside, never overwritten. */
    private fun loadServers(): List<McpServerConfig> {
        fun read(from: File) = json.decodeFromString<List<McpServerConfig>>(from.readText())
        if (!file.isFile) return emptyList()
        return runCatching { read(file) }
            .onSuccess { if (!goodFile.isFile) runCatching { atomicWrite(goodFile) { file.readText() } } }
            .getOrElse { e ->
                EzerLog.e("EzerMcp", "${file.name} cannot be read", e)
                runCatching { DamagedFiles.quarantine(file, DamagedFiles.Quarantine.CopyCorrupt) }
                runCatching { read(goodFile) }.getOrDefault(emptyList()).also { if (it.isNotEmpty()) runCatching { saveConfigs(it) } }
            }
    }

    private fun saveConfigs(configs: List<McpServerConfig>) {
        atomicWrite(file) { json.encodeToString(configs) }
        runCatching { atomicWrite(goodFile) { json.encodeToString(configs) } }
    }

    private fun loadSecrets(): Map<String, String> = secretsFile.load()

    private fun saveSecrets(secrets: Map<String, String>) {
        secretsFile.save(secrets)
        _savedTokenIds.value = tokenIdsFrom(secrets)
    }

    private fun tokenIdsFrom(secrets: Map<String, String>): Set<String> =
        secrets.entries
            .filter { (k, v) -> !k.startsWith("oauth:") && !k.startsWith("field:") && v.isNotBlank() }
            .mapTo(mutableSetOf()) { it.key }

    private fun atomicWrite(target: File, text: () -> String) {
        dir.mkdirs()
        AtomicFiles.write(target, text(), durable = true)
    }

    private fun isLocalHost(host: String): Boolean = LocalHosts.isPrivateOrMesh(host)

    interface Owner {
        val mcpServers: McpServerStore
    }

    companion object {
        fun of(context: android.content.Context): McpServerStore = (context.applicationContext as? Owner)?.mcpServers
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement McpServerStore.Owner")

        const val SETTINGS_WORKSPACE = "mcp-settings"
        
        const val CONNECT_BUDGET_MS = 15_000L
    }

    private fun isBlockedHost(host: String): Boolean =
        host == "169.254.169.254" || host == "metadata.google.internal" ||
            host.startsWith("169.254.") || host == "0.0.0.0" || host == "::" || host == "[::]" ||
            host.startsWith("fd00:ec2:") || host.startsWith("fe80:")
}
