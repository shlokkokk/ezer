package com.shlok.ezer.plugin

import com.shlok.ezer.core.tool.PluginToolSpec
import com.shlok.ezer.core.engine.skills.PluginSkills
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File

class PluginRegistry(
    private val filesDir: File,
    private val scope: CoroutineScope,
    private val appVersion: String,
    private val log: (String, Throwable?) -> Unit = { _, _ -> },
) {
    private val root = File(filesDir, "plugins")
    private val file = File(root, REGISTRY)
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    private val lock = Any()
    private val _plugins = MutableStateFlow<List<PluginRecord>>(emptyList())

    val plugins: StateFlow<List<PluginRecord>> = _plugins.asStateFlow()

    fun installer() = PluginInstaller(filesDir, appVersion)

    private val skills = PluginSkillsProvider({ _plugins.value }, root, log)

    
    val skillsProvider: PluginSkills get() = skills

    init {
        reload()
    }

    
    fun skillsSnapshot(): PluginSkills = skills.snapshot()

    fun enabledPlugins(): List<PluginRecord> = _plugins.value.filter { it.enabled }

    fun record(id: String): PluginRecord? = _plugins.value.firstOrNull { it.id == id }

    fun manifest(id: String): PluginManifest? {
        if (!PluginManifest.ID.matches(id)) return null
        return runCatching { PluginManifest.parse(File(File(root, id), PluginInstaller.MANIFEST).readText()) }
            .onFailure { log("could not read manifest of $id", it) }
            .getOrNull()
    }

    
    fun toolSpecs(): List<PluginToolSpec> = enabledPlugins().flatMap { record ->
        val m = manifest(record.id) ?: return@flatMap emptyList<PluginToolSpec>()
        val dir = pluginDir(record.id) ?: return@flatMap emptyList<PluginToolSpec>()
        m.tools.map { tool ->
            PluginToolSpec(
                name = pluginToolName(record.id, tool.name),
                description = tool.description,
                scriptPath = tool.script ?: "",
                scriptDir = dir,
                inputSchema = tool.inputSchema ?: JsonObject(emptyMap()),
                timeoutSec = tool.timeoutSec.coerceIn(1, MAX_TOOL_SECONDS),
                risk = tool.risk.toRisk(),
            )
        }
    }.let { all ->
        // Two plugins can end up with the same name, and a task cannot start with a name that is there twice.
        val names = HashSet<String>()
        all.filter { spec -> names.add(spec.name).also { if (!it) log("left out a second tool named ${spec.name}", null) } }
    }

    
    fun reload() = synchronized(lock) {
        root.mkdirs()
        val stored = readRegistry()
        val known = stored.associateBy { it.id }
        val found = mutableListOf<PluginRecord>()
        val dirs = root.listFiles()
            ?.filter { it.isDirectory && it.name != STAGING && it.name != TRASH }
            .orEmpty()
            .sortedBy { it.name }
        for (dir in dirs) {
            val manifest = runCatching { PluginManifest.parse(File(dir, PluginInstaller.MANIFEST).readText()) }
                .onFailure { log("could not read ${dir.name}/manifest.json", it) }
                .getOrNull() ?: continue
            if (manifest.id != dir.name) {
                log("ignoring ${dir.name}: manifest id is ${manifest.id}", null)
                continue
            }
            if (manifest.validate(appVersion).isNotEmpty()) continue
            val old = known[manifest.id]
            found += PluginRecord(
                id = manifest.id,
                name = manifest.name,
                version = manifest.version,
                enabled = old?.enabled ?: true,
                installedAt = old?.installedAt ?: dir.lastModified(),
                skillNames = manifest.skills.map { it.name },
                description = manifest.description,
                permissions = manifest.permissions,
            )
        }
        val next = found.sortedBy { it.name.lowercase() }
        _plugins.value = next
        if (next != stored) writeRegistry(next)
    }

    
    fun install(record: PluginRecord) = synchronized(lock) {
        val old = _plugins.value.firstOrNull { it.id == record.id }
        val merged = record.copy(
            enabled = old?.enabled ?: true,
            installedAt = old?.installedAt ?: record.installedAt,
        )
        val next = (_plugins.value.filter { it.id != merged.id } + merged).sortedBy { it.name.lowercase() }
        _plugins.value = next
        writeRegistry(next)
    }

    fun setEnabled(id: String, enabled: Boolean) = synchronized(lock) {
        val next = _plugins.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
        _plugins.value = next
        writeRegistry(next)
    }

    
    fun uninstall(id: String): Boolean = synchronized(lock) {
        if (!PluginManifest.ID.matches(id)) return@synchronized false
        val next = _plugins.value.filter { it.id != id }
        if (next.size == _plugins.value.size) return@synchronized false
        File(root, id).deleteRecursively()
        _plugins.value = next
        writeRegistry(next)
        true
    }

    fun pluginDir(id: String): File? =
        if (PluginManifest.ID.matches(id) && _plugins.value.any { it.id == id }) File(root, id) else null

    private fun readRegistry(): List<PluginRecord> {
        if (!file.isFile) return emptyList()
        return runCatching { json.decodeFromString<RegistryFile>(file.readText()).plugins }
            .onFailure { log("could not read $REGISTRY", it) }
            .getOrDefault(emptyList())
    }

    private fun writeRegistry(records: List<PluginRecord>) {
        root.mkdirs()
        val ok = AtomicFiles.write(file, json.encodeToString(RegistryFile(plugins = records)), durable = true, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry)
        check(ok) { "cannot write $REGISTRY" }
    }

    @Serializable
    private data class RegistryFile(val schema: Int = 1, val plugins: List<PluginRecord> = emptyList())

    interface Owner {
        val plugins: PluginRegistry
    }

    companion object {
        private const val REGISTRY = "registry.json"
        private const val STAGING = ".staging"
        private const val TRASH = ".trash"

        fun of(context: android.content.Context): PluginRegistry = (context.applicationContext as? Owner)?.plugins
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement PluginRegistry.Owner")
    }
}

private const val MAX_TOOL_SECONDS = 3600
private const val MAX_TOOL_NAME = 64

/**
 * Model services take letters, digits, `_` and `-`, 64 at most, and refuse the whole request for one other name.
 * A name that had to be changed ends with a mark of the original, so two of them never become the same.
 */
internal fun pluginToolName(plugin: String, tool: String): String {
    val full = "plugin_${plugin.replace('.', '_')}_$tool"
    val clean = full.replace(Regex("[^a-zA-Z0-9_-]"), "_")
    if (clean == full && full.length <= MAX_TOOL_NAME) return full
    val mark = "_%08x".format(full.hashCode())
    return clean.take(MAX_TOOL_NAME - mark.length) + mark
}
