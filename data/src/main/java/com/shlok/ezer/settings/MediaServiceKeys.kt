package com.shlok.ezer.settings

import android.content.SharedPreferences
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal class MediaServiceKeys(
    private val prefs: SharedPreferences,
    private val prefsKey: String,
    private val cipher: KeyCipher?,
) {
    fun get(id: String): String? {
        val stored = all()[id] ?: return null
        val c = cipher ?: return stored
        return runCatching { String(c.decrypt(Base64.getDecoder().decode(stored)), Charsets.UTF_8) }.getOrNull()
    }

    fun set(id: String, key: String?) {
        val next = all().toMutableMap()
        val clean = key?.trim()?.ifEmpty { null }
        if (clean == null) next.remove(id)
        else next[id] = cipher?.let { Base64.getEncoder().encodeToString(it.encrypt(clean.toByteArray(Charsets.UTF_8))) } ?: clean
        prefs.edit().putString(prefsKey, JsonObject(next.mapValues { JsonPrimitive(it.value) }).toString()).apply()
    }

    private fun all(): Map<String, String> {
        val raw = prefs.getString(prefsKey, null) ?: return emptyMap()
        return runCatching {
            Json.parseToJsonElement(raw).jsonObject.mapValues { it.value.jsonPrimitive.content }
        }.getOrDefault(emptyMap())
    }
}
