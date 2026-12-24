package com.shlok.ezer.settings

import android.content.Context
import com.shlok.ezer.diag.EzerLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

/** Values for plugin scripts and prompt hooks. They often hold keys, so they are encrypted and stay out of the cloud backup. */
class EnvVarStore(dir: File, cipher: KeyCipher) {
    private val file = SecretMapFile(File(dir, "env-vars.bin"), cipher)
    private val plainFile = File(dir, "env-vars.json")
    @Volatile private var cached: Map<String, String>? = null
    private val _changes = MutableStateFlow(emptyMap<String, String>())

    
    val changes: StateFlow<Map<String, String>> get() = _changes.asStateFlow()

    @Synchronized fun all(): Map<String, String> {
        cached?.let { return it }
        val m = read() ?: return emptyMap()
        cached = m
        _changes.value = m
        return m
    }

    
    fun set(k: String, v: String, previousKey: String? = null) {
        synchronized(this) {
            val next = all().toMutableMap()
            if (previousKey != null && previousKey != k) next.remove(previousKey)
            if (v.isEmpty()) next.remove(k) else next[k] = v
            write(next)
        }
    }

    fun remove(k: String) {
        synchronized(this) {
            val next = all().toMutableMap()
            next.remove(k)
            write(next)
        }
    }

    fun clear() {
        synchronized(this) { write(emptyMap()) }
    }

    /** Null when they cannot be read right now. The next call tries again. */
    private fun read(): Map<String, String>? {
        // Newer than the locked one: it comes from a backup of an older version that was restored just now.
        if (plainFile.isFile && plainFile.lastModified() > file.writtenAt) return moveFromPlain()
        val saved = file.load()
        if (!file.readable()) return null
        plainFile.delete() // closed between the two steps of the move
        return saved
    }

    /** Until December 2026 they lay in a plain file. It goes only after the locked one can be read back. */
    private fun moveFromPlain(): Map<String, String> {
        val obj = runCatching { Json.parseToJsonElement(plainFile.readText()) as? JsonObject }.getOrNull() ?: return emptyMap()
        val values = obj.entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
        runCatching {
            file.save(values)
            if (file.load() == values) plainFile.delete()
        }.onFailure { EzerLog.w("EzerEnvVars", "could not lock the environment variables, will try again", it) }
        return values
    }

    private fun write(m: Map<String, String>) {
        file.save(m)
        plainFile.delete()
        cached = m
        _changes.value = m
    }

    companion object {
        const val KEY_ALIAS = "ezer-env-vars"
        private val Json = Json { ignoreUnknownKeys = true }

        @Volatile private var instance: EnvVarStore? = null

        fun get(context: Context): EnvVarStore = instance ?: synchronized(this) {
            instance ?: EnvVarStore(File(context.applicationContext.filesDir, "settings"), KeystoreKeyCipher(KEY_ALIAS)).also { instance = it }
        }
    }
}
