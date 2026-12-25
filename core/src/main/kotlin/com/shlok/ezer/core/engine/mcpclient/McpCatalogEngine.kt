package com.shlok.ezer.core.engine.mcpclient

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

@Serializable
data class McpCatalog(
    val formatVersion: Int,
    val presets: List<McpPreset>,
) {
    companion object {
        const val CurrentFormatVersion = 1
    }
}

@Serializable
data class McpPreset(
    val id: String,
    val name: String,
    val summary: McpCopy,
    val category: String,
    val transport: String,
    val auth: String,
    val endpoint: String = "",
    val command: List<String> = emptyList(),
    val fields: List<McpPresetField> = emptyList(),
    val packageSpec: McpPackageSpec? = null,
    val officialSource: String,
    val headers: Map<String, String> = emptyMap(),
)

@Serializable
data class McpPresetField(
    val id: String,
    val label: McpCopy,
    val secret: Boolean,
    val required: Boolean,
    val help: McpCopy? = null,
    val target: String,
    val name: String = "",
)

@Serializable(with = McpCopyMapSerializer::class)
data class McpCopy(val values: Map<String, String>) {
    fun resolve(languageTag: String): String {
        val tag = languageTag.trim()
        values[tag]?.let { return it }
        val base = tag.substringBefore('-').substringBefore('_')
        if (base.isNotEmpty()) values[base]?.let { return it }
        values["en"]?.let { return it }
        values["default"]?.let { return it }
        return values.values.firstOrNull().orEmpty()
    }
}

object McpCopyMapSerializer : KSerializer<McpCopy> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("McpCopy")

    override fun deserialize(decoder: Decoder): McpCopy {
        val input = decoder as? JsonDecoder ?: error("McpCopy requires JSON")
        val obj = input.decodeJsonElement() as? JsonObject ?: error("McpCopy must be a JSON object")
        return McpCopy(obj.mapValues { it.value.jsonPrimitive.contentOrNull.orEmpty() })
    }

    override fun serialize(encoder: Encoder, value: McpCopy) {
        val out = encoder as? JsonEncoder ?: error("McpCopy requires JSON")
        out.encodeJsonElement(JsonObject(value.values.mapValues { JsonPrimitive(it.value) }))
    }
}

@Serializable
data class McpPackageSpec(
    val ecosystem: String,
    val name: String,
    val version: String,
    val source: String,
)

data class ResolvedMcpPreset(
    val url: String,
    val argv: List<String>,
    val headers: Map<String, String>,
    val environment: Map<String, String>,
    val auth: String,
)

object McpCatalogParser {
    private val strictJson = Json { ignoreUnknownKeys = false; isLenient = false }
    private val ALLOWED_TRANSPORTS = setOf("streamable-http", "http-sse", "stdio")
    private val ALLOWED_AUTH = setOf("none", "oauth", "fields")
    private val ALLOWED_TARGETS = setOf("bearer", "header", "env", "url", "argv")
    private val ALLOWED_ECOSYSTEMS = setOf("npm", "pypi")
    private val FORBIDDEN_HEADERS = setOf(
        "authorization",
        "accept",
        "content-type",
        "content-length",
        "host",
        "mcp-session-id",
        "mcp-protocol-version",
    )

    fun parse(text: String): McpCatalog {
        val catalog = strictJson.decodeFromString(McpCatalog.serializer(), text)
        require(catalog.formatVersion == McpCatalog.CurrentFormatVersion) {
            "Unsupported MCP catalog formatVersion: ${catalog.formatVersion}"
        }
        val seenIds = mutableSetOf<String>()
        for (preset in catalog.presets) {
            validatePreset(preset)
            require(seenIds.add(preset.id)) { "Duplicate preset id: ${preset.id}" }
        }
        return catalog
    }

    fun parseLenient(text: String): McpCatalog {
        val catalog = strictJson.decodeFromString(McpCatalog.serializer(), text)
        require(catalog.formatVersion == McpCatalog.CurrentFormatVersion) {
            "Unsupported MCP catalog formatVersion: ${catalog.formatVersion}"
        }
        val seenIds = mutableSetOf<String>()
        val kept = catalog.presets.filter { preset ->
            val valid = runCatching { validatePreset(preset) }.isSuccess
            valid && seenIds.add(preset.id)
        }
        return catalog.copy(presets = kept)
    }

    private fun validatePreset(p: McpPreset) {
        require(p.id.isNotBlank()) { "preset id must not be blank" }
        require(p.transport in ALLOWED_TRANSPORTS) { "invalid transport: ${p.transport}" }
        require(p.auth in ALLOWED_AUTH) { "invalid auth: ${p.auth}" }
        for (k in p.headers.keys) {
            require(k.lowercase() !in FORBIDDEN_HEADERS) { "forbidden fixed header: $k" }
        }
        if (p.transport != "stdio") {
            require(p.endpoint.startsWith("https://")) { "remote preset must use https: ${p.id}" }
            require(p.packageSpec == null) { "remote preset must not declare packageSpec: ${p.id}" }
        } else {
            p.packageSpec?.let { spec ->
                require(spec.ecosystem in ALLOWED_ECOSYSTEMS) { "invalid package ecosystem: ${spec.ecosystem}" }
                require(spec.version.isNotBlank()) { "package version must be exact" }
            }
        }
        for (f in p.fields) {
            require(f.target in ALLOWED_TARGETS) { "invalid field target: ${f.target}" }
            if (f.secret) {
                require(f.target in setOf("bearer", "header", "env")) { "secret field cannot target ${f.target}" }
                require(p.auth == "fields") { "secret field requires auth=fields" }
            }
            if (f.target == "url") {
                require(f.required) { "url field must be required: ${f.id}" }
                require(p.endpoint.contains("{{${f.id}}}")) { "url field not used in template: ${f.id}" }
            }
            if (f.target == "argv") {
                require(f.required) { "argv field must be required: ${f.id}" }
                require(p.command.any { it.contains("{{${f.id}}}") }) { "argv field not used in template: ${f.id}" }
            }
        }
    }
}

class McpPresetResolver {
    fun resolve(preset: McpPreset, values: Map<String, String>): ResolvedMcpPreset =
        resolveInternal(preset, values, includeSecrets = true)

    fun resolveStructure(preset: McpPreset, values: Map<String, String>): ResolvedMcpPreset =
        resolveInternal(preset, values, includeSecrets = false)

    private fun resolveInternal(
        preset: McpPreset,
        values: Map<String, String>,
        includeSecrets: Boolean,
    ): ResolvedMcpPreset {
        var url = preset.endpoint
        var argv = preset.command.toList()
        val headers = LinkedHashMap<String, String>(preset.headers)
        val env = LinkedHashMap<String, String>()

        for (f in preset.fields) {
            if (f.secret && !includeSecrets) continue
            val raw = values[f.id].orEmpty()
            require(!raw.contains('\u0000')) { "field ${f.id} contains null byte" }
            if (f.required && raw.isBlank()) {
                require(!includeSecrets || !f.secret) { "missing required field: ${f.id}" }
                if (f.target == "url" || f.target == "argv") {
                    throw IllegalArgumentException("missing required field: ${f.id}")
                }
            }
            if (raw.isEmpty()) continue
            when (f.target) {
                "url" -> {
                    val encoded = URLEncoder.encode(raw, StandardCharsets.UTF_8.name()).replace("+", "%20")
                    url = url.replace("{{${f.id}}}", encoded)
                }
                "argv" -> {
                    argv = argv.map { it.replace("{{${f.id}}}", raw) }
                }
                "bearer" -> {
                    require(!raw.contains('\r') && !raw.contains('\n')) { "header value contains line break" }
                    headers["Authorization"] = "Bearer $raw"
                }
                "header" -> {
                    require(!raw.contains('\r') && !raw.contains('\n')) { "header value contains line break" }
                    val name = f.name.ifBlank { f.id }
                    headers[name] = raw
                }
                "env" -> {
                    val name = f.name.ifBlank { f.id }
                    env[name] = raw
                }
            }
        }
        return ResolvedMcpPreset(url, argv, headers, env, preset.auth)
    }
}
