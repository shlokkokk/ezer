package com.shlok.ezer.chat

import com.shlok.ezer.cap.sandbox.ProcRunner
import com.shlok.ezer.core.workspace.AtomicFiles
import com.shlok.ezer.settings.KeyCipher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

class ProjectEnvStore(private val dir: File, private val cipher: KeyCipher) {
    private val cache = HashMap<String, Map<String, String>>()

    @Synchronized
    fun get(projectId: String): Map<String, String> {
        if (!ProjectStore.isValidId(projectId)) return emptyMap()
        cache[projectId]?.let { return it }
        val read = runCatching {
            val f = file(projectId).takeIf { it.isFile } ?: return@runCatching emptyMap()
            val o = Json.parseToJsonElement(String(cipher.decrypt(f.readBytes()), Charsets.UTF_8)) as JsonObject
            o.mapNotNull { (k, v) -> v.jsonPrimitive.contentOrNull?.let { k to it } }.toMap()
        }.getOrDefault(emptyMap())
        cache[projectId] = read
        return read
    }

    
    @Synchronized
    fun set(projectId: String, vars: Map<String, String>): Result<Unit> = runCatching {
        require(ProjectStore.isValidId(projectId)) { "invalid project id" }
        vars.forEach { (k, v) ->
            require(ProcRunner.isAllowedEnvName(k)) { k }
            require('\u0000' !in v) { k }
        }
        val f = file(projectId)
        if (vars.isEmpty()) {
            f.delete()
        } else {
            dir.mkdirs()
            val plain = JsonObject(vars.mapValues { JsonPrimitive(it.value) }).toString().toByteArray(Charsets.UTF_8)
            AtomicFiles.write(f, cipher.encrypt(plain), durable = true)
        }
        cache[projectId] = vars.toMap()
    }

    @Synchronized
    fun delete(projectId: String) {
        if (!ProjectStore.isValidId(projectId)) return
        cache.remove(projectId)
        file(projectId).delete()
    }

    private fun file(projectId: String) = File(dir, "$projectId.bin")

    interface Owner {
        val projectEnv: ProjectEnvStore
    }

    companion object {
        fun of(context: android.content.Context): ProjectEnvStore = (context.applicationContext as? Owner)?.projectEnv
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement ProjectEnvStore.Owner")

        internal const val DIRECTORY = "projects/env"
        internal const val KEY_ALIAS = "ezer-project-env"

        internal fun isEnvironmentFile(relativePath: String): Boolean =
            relativePath.startsWith("$DIRECTORY/") && relativePath.endsWith(".bin") &&
                ProjectStore.isValidId(relativePath.removePrefix("$DIRECTORY/").removeSuffix(".bin"))

        
        fun parse(text: String): Result<Map<String, String>> = runCatching {
            val out = LinkedHashMap<String, String>()
            text.lines().forEachIndexed { i, line ->
                if (line.isBlank() || line.trimStart().startsWith("#")) return@forEachIndexed
                val eq = line.indexOf('=')
                val name = if (eq > 0) line.substring(0, eq).trim() else ""
                require(ProcRunner.isAllowedEnvName(name)) { (i + 1).toString() }
                out[name] = line.substring(eq + 1)
            }
            out
        }

        fun format(vars: Map<String, String>): String = vars.entries.joinToString("\n") { "${it.key}=${it.value}" }
    }
}
