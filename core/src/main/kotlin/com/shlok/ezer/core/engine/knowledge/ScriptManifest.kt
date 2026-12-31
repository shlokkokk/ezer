package com.shlok.ezer.core.engine.knowledge

import com.shlok.ezer.core.engine.workspace.WorkspacePaths as SandboxPaths
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class ScriptEntry(
    val file: String,
    val runnable: Boolean,
    val needs: List<String> = emptyList(),
    val network: Boolean = false,
    val reason: String? = null,
    val interpreter: String? = null,
)

object ScriptManifest {
    const val NEEDS_NETWORK =
        "needs network access: the user can turn on \"Allow scripts to go online\" in Ezer's settings"

    private val INTERPRETERS = mapOf(
        "py" to "/usr/bin/python3",
        "mjs" to "/usr/bin/node",
        "js" to "/usr/bin/node",
        "cjs" to "/usr/bin/node",
        "sh" to "/bin/sh",
        "bash" to "/bin/bash",
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    fun encode(entries: List<ScriptEntry>): String = json.encodeToString(entries)

    fun parse(text: String): List<ScriptEntry> = try {
        val raw = json.decodeFromString<List<ScriptEntry>>(text)
        raw.filter { e ->
            // Inside its own folder. "../other/run.sh" would name a script of another guide.
            e.file.isNotBlank() && !e.file.startsWith("/") &&
                SandboxPaths.normalize(e.file, "${SandboxPaths.SKILLS}/x")?.startsWith("${SandboxPaths.SKILLS}/x/") == true
        }
    } catch (_: SerializationException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    fun interpreterFor(file: String): String? {
        val dot = file.lastIndexOf('.')
        if (dot < 0 || dot == file.lastIndex) return null
        return INTERPRETERS[file.substring(dot + 1).lowercase()]
    }

    fun effectiveRunnable(e: ScriptEntry, networkAllowed: Boolean): Pair<Boolean, String?> = when {
        !e.runnable -> false to (e.reason ?: "cannot be run for now")
        (e.interpreter ?: interpreterFor(e.file)) == null -> false to "unsupported script type"
        e.network && !networkAllowed -> false to NEEDS_NETWORK
        else -> true to null
    }
}
