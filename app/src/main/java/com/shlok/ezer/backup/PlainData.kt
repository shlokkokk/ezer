package com.shlok.ezer.backup

import android.content.Context
import com.shlok.ezer.core.workspace.AtomicFiles
import com.shlok.ezer.settings.KeyCipher
import com.shlok.ezer.settings.KeystoreKeyCipher
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.AEADBadTagException

object PlainData {
    
    val FILES: Map<String, String> = mapOf(
        "memory/memory.bin" to "ezer-memory",
        "memory/profile.bin" to "ezer-memory",
        "task_memory/task_memory.bin" to "ezer-memory",
        "proactive/topics.bin" to "ezer-proactive-topics",
        "proactive/contacts.bin" to "ezer-proactive-contacts",
        "proactive/digest.bin" to "ezer-proactive-digest",
        "call-history-v2.enc" to "ezer-call-history",
    )

    
    val PREFS: Map<String, Pair<String, String>> = mapOf(
        "ezer_call_persona" to ("encrypted_persona_v1" to "ezer-call-persona"),
        "ezer_call_templates" to ("encrypted_templates_v1" to "ezer-call-templates"),
        "ezer_call_instructions" to ("encrypted_rules_v1" to "ezer-call-instructions"),
        "ezer_call_history" to ("encrypted_calls_v1" to "ezer-call-history"),
    )

    val ALIASES: Set<String> = FILES.values.toSet() + PREFS.values.map { it.second }

    private const val STATE = "plain_data"
    private const val MIGRATED = "migrated_v1"

    
    fun codec(alias: String): KeyCipher = Codec { legacy(alias) }

    
    fun cipher(alias: String): KeyCipher = if (alias in ALIASES) codec(alias) else KeystoreKeyCipher(alias)

    internal class Codec(private val legacy: () -> KeyCipher?) : KeyCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain.copyOf()
        override fun decrypt(data: ByteArray): ByteArray = legacy()?.let { plainOf(data, it) } ?: data.copyOf()
    }

    
    internal fun plainOf(data: ByteArray, legacy: KeyCipher): ByteArray? {
        if (data.size < 12 + 16) return null
        return try {
            legacy.decrypt(data)
        } catch (e: AEADBadTagException) {
            null
        }
    }

    private fun legacy(alias: String): KeyCipher? =
        if (keyStore().containsAlias(alias)) KeystoreKeyCipher(alias) else null

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    
    fun migrate(context: Context) {
        val state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        if (state.getBoolean(MIGRATED, false)) return
        val ks = keyStore()
        var done = true
        for (alias in ALIASES) {
            if (!ks.containsAlias(alias)) continue
            val ok = runCatching { migrateAlias(context, alias, KeystoreKeyCipher(alias)) }.getOrDefault(false)
            if (ok) runCatching { ks.deleteEntry(alias) } else done = false
        }
        if (done) state.edit().putBoolean(MIGRATED, true).apply()
    }

    
    internal fun migrateAlias(context: Context, alias: String, legacy: KeyCipher): Boolean {
        for ((path, a) in FILES) if (a == alias) {
            if (!migrateFile(File(context.filesDir, path), legacy)) return false
        }
        for ((name, entry) in PREFS) if (entry.second == alias) {
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val stored = prefs.getString(entry.first, null) ?: continue
            val plain = plainOf(Base64.getMimeDecoder().decode(stored), legacy) ?: continue
            if (!prefs.edit().putString(entry.first, Base64.getEncoder().encodeToString(plain)).commit()) return false
        }
        return true
    }

    
    internal fun migrateFile(file: File, legacy: KeyCipher): Boolean {
        if (!file.isFile) return true
        val plain = plainOf(file.readBytes(), legacy) ?: return true
        return AtomicFiles.write(file, plain, durable = true, temp = File(file.parentFile, "${file.name}.plain-tmp"))
    }
}
