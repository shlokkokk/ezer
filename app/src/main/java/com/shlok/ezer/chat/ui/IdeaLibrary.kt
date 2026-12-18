package com.shlok.ezer.chat.ui

import android.content.Context
import org.json.JSONObject
import java.util.Locale

internal object IdeaLibrary {
    private const val ASSET_PATH = "chat/empty_ideas.json"

    
    data class Entry(val scene: String, val packages: List<String>, val text: String)

    @Volatile private var cached: JSONObject? = null

    private fun root(context: Context): JSONObject =
        cached ?: JSONObject(context.assets.open(ASSET_PATH).use { it.readBytes().toString(Charsets.UTF_8) }).also { cached = it }

    fun load(context: Context, locale: Locale): List<Entry> = runCatching {
        val root = root(context)
        val key = languageKey(locale)
        val list = root.getJSONArray("intl")
        (0 until list.length()).mapNotNull { i ->
            val e = list.getJSONObject(i)
            val texts = e.getJSONObject("text")
            val text = texts.optString(key).ifEmpty { texts.optString("en") }
            val pkgs = e.getJSONArray("packages").let { a -> (0 until a.length()).map(a::getString) }
            text.takeIf { it.isNotEmpty() }?.let { Entry(e.getString("scene"), pkgs, it) }
        }
    }.getOrDefault(emptyList())

    
    internal fun languageKey(locale: Locale): String = locale.language.let { if (it == "in") "id" else it }
}
