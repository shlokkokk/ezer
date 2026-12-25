package com.shlok.ezer.core.engine.mcpclient

import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Reads the catalog and refuses every preset that could send a secret to the wrong place or run something unexpected. */
object McpCatalogParser {
    private val json = Json

    /** One bad preset fails the whole catalog. */
    fun parse(text: String): McpCatalog = read(text).also { catalog ->
        val ids = HashSet<String>()
        catalog.presets.forEach { preset ->
            PresetRules.fault(preset)?.let { throw IllegalArgumentException("preset ${preset.id}: $it") }
            require(ids.add(preset.id)) { "preset ${preset.id}: the id is used twice" }
        }
    }

    /** A bad preset is left out, and so is every later one with its id. The file itself still has to be in order. */
    fun parseLenient(text: String): McpCatalog = read(text).let { catalog ->
        catalog.copy(presets = catalog.presets.distinctBy { it.id }.filter { PresetRules.fault(it) == null })
    }

    private fun read(text: String): McpCatalog = json.decodeFromString(McpCatalog.serializer(), text).also {
        require(it.formatVersion == McpCatalog.CurrentFormatVersion) { "catalog format ${it.formatVersion} is not supported" }
    }
}

internal object PresetRules {
    private const val STDIO = "stdio"
    private val TRANSPORTS = setOf("streamable-http", "http-sse", STDIO)
    private val LOGINS = setOf("none", "oauth", "fields")
    private val ECOSYSTEMS = setOf("npm", "pypi")
    private val PRESET_ID = Regex("[a-z0-9][a-z0-9.-]*")
    private val FIELD_ID = Regex("[A-Za-z0-9_-]+")
    /** No `^`, `*` or `1.x`, which fetch something else every week. */
    private val EXACT_VERSION = Regex("[0-9](?!.*\\.[xX](?:\\.|$))[0-9A-Za-z.+-]*")
    private val HEADER_NAME = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
    private val VARIABLE_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
    val PLACEHOLDER = Regex("\\{\\{([A-Za-z0-9_-]+)\\}\\}")
    private val FIXED_BY_APP = setOf(
        "authorization", "accept", "content-type", "content-length", "host", "mcp-session-id", "mcp-protocol-version",
    )

    /** What is wrong with the preset, or null. */
    fun fault(p: McpPreset): String? = when {
        !PRESET_ID.matches(p.id) -> "the id is not valid"
        p.name.isBlank() || p.category.isBlank() || !p.summary.says() -> "a text is missing"
        !isHttps(p.officialSource) -> "the source must be https"
        p.transport !in TRANSPORTS -> "unknown transport ${p.transport}"
        p.auth !in LOGINS -> "unknown auth ${p.auth}"
        p.headers.any { (name, value) -> !usable(name) || value.isBlank() || broken(value) || "{{" in value } -> "a header that is not allowed"
        p.fields.distinctBy { it.id }.size != p.fields.size -> "two fields have the same id"
        else -> (if (p.transport == STDIO) programFault(p) else addressFault(p))
            ?: p.fields.firstNotNullOfOrNull { f -> (fieldFault(p, f) ?: targetFault(p, f))?.let { "field ${f.id}: $it" } }
            ?: templateFault(p)
    }

    private fun addressFault(p: McpPreset): String? = when {
        !isHttps(PLACEHOLDER.replace(p.endpoint, "x")) -> "the address must be https"
        p.packageSpec != null -> "a remote server has no package"
        p.command.isNotEmpty() -> "a remote server has no command"
        else -> null
    }

    private fun programFault(p: McpPreset): String? {
        val spec = p.packageSpec
        return when {
            p.command.isEmpty() || p.command.any { it.isBlank() } -> "the command is not complete"
            p.endpoint.isNotEmpty() -> "a program has no address"
            spec == null -> null
            spec.ecosystem !in ECOSYSTEMS -> "unknown ecosystem ${spec.ecosystem}"
            spec.name.isBlank() || !EXACT_VERSION.matches(spec.version) -> "the package needs a name and an exact version"
            !isHttps(spec.source) -> "the source of the package must be https"
            else -> null
        }
    }

    private fun fieldFault(p: McpPreset, f: McpPresetField): String? = when {
        !FIELD_ID.matches(f.id) -> "the id is not valid"
        !f.label.says() -> "the label is missing"
        f.secret && p.auth != "fields" -> "a secret needs auth fields"
        else -> null
    }

    /** Secrets never go into an address or a command: both end up in logs and lists of programs. */
    private fun targetFault(p: McpPreset, f: McpPresetField): String? {
        val remote = p.transport != STDIO
        val right = when (f.target) {
            "bearer" -> remote && f.secret && f.name.isEmpty()
            "header" -> remote && usable(f.name)
            "env" -> !remote && VARIABLE_NAME.matches(f.name)
            "url" -> remote && !f.secret && f.required && f.name.isEmpty() && f.id in used(p.endpoint)
            "argv" -> !remote && !f.secret && f.required && f.name.isEmpty() && p.command.any { f.id in used(it) }
            else -> false
        }
        return if (right) null else "it cannot be used for ${f.target}"
    }

    private fun templateFault(p: McpPreset): String? {
        val target = if (p.transport == STDIO) "argv" else "url"
        val known = p.fields.filter { it.target == target }.map { it.id }
        val templates = p.command + p.endpoint
        return when {
            templates.any { "{{" in PLACEHOLDER.replace(it, "") } -> "a broken placeholder"
            templates.any { t -> used(t).any { it !in known } } -> "a placeholder that nothing fills"
            else -> null
        }
    }

    private fun McpCopy.says() = resolve("en").isNotBlank()

    /** With a small `https`, as it is saved and compared elsewhere. */
    private fun isHttps(url: String) = url.startsWith("https://") && url.toHttpUrlOrNull() != null

    private fun usable(header: String) = HEADER_NAME.matches(header) && header.lowercase() !in FIXED_BY_APP

    fun broken(value: String) = value.any { it == '\r' || it == '\n' || it == '\u0000' }

    private fun used(template: String) = PLACEHOLDER.findAll(template).map { it.groupValues[1] }.toSet()
}
