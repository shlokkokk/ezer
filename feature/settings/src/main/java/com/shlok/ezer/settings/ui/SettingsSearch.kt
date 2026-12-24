package com.shlok.ezer.settings.ui

import com.shlok.ezer.settings.ui.models.ModelsPlace
import java.text.Normalizer

enum class SettingsModelRoute { Usage, Speech, Voice, CallMode, VoiceServices, Image, Video, VoicePacks, RealtimeVoice, CallThink }

internal sealed interface SettingsDestination {
    data class Page(val page: SettingsPage, val item: String? = null) : SettingsDestination
    data object Models : SettingsDestination
    data class ModelsAt(val place: ModelsPlace) : SettingsDestination

    /** Named by the shell. */
    data class Extra(val extra: SettingsSearchExtra) : SettingsDestination
    data class ModelRoute(val route: SettingsModelRoute) : SettingsDestination
    data object Plans : SettingsDestination
    data object Files : SettingsDestination
    data object MiniApps : SettingsDestination
    data object Calls : SettingsDestination
    data object Personas : SettingsDestination
    data object Memory : SettingsDestination
    data object Skills : SettingsDestination
    data object Proxy : SettingsDestination
    data object About : SettingsDestination
}

internal enum class SettingsRequirement {
    
    Recovery,
    
    Sandbox,
    
    McpServers,
    
    Root,
    
    Developer,
    
    Personas,
    
    Memory,
    
    ModelSubPages,
}

internal data class SettingsSearchEntry(
    val id: String,
    val destination: SettingsDestination,
    val title: () -> String,
    val path: List<() -> String> = emptyList(),
    val requires: SettingsRequirement? = null,
    val aliases: List<() -> String> = emptyList(),
)

internal data class SettingsSearchItem(
    val entry: SettingsSearchEntry,
    val title: String,
    val path: String,
    val aliases: List<String> = emptyList(),
)

internal data class SettingsSearchHit(
    val item: SettingsSearchItem,
    val titleMatches: List<IntRange>,
    val pathMatches: List<IntRange>,
    /** The one that was opened last among all that match. */
    val again: Boolean = false,
)

internal object SettingsSearch {
    /**
     * The best match first. Before all others comes the one that was opened last, see [recent], if its title has what was typed:
     * who looks for the same thing again should not have to look twice.
     */
    fun search(items: List<SettingsSearchItem>, query: String, recent: List<String> = emptyList()): List<SettingsSearchHit> {
        val words = fold(query).split(WHITESPACE).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return items.mapNotNull { item -> score(item, words) }
            .sortedWith(compareBy<Pair<SettingsSearchHit, Int>> { it.second }.thenBy { it.first.item.title.length })
            .map { it.first }
            .let { hits ->
                val again = hits.filter { it.titleMatches.isNotEmpty() && it.item.entry.id in recent }.minByOrNull { recent.indexOf(it.item.entry.id) }
                if (again == null) hits else listOf(again.copy(again = true)) + (hits - again)
            }
    }

    private fun score(item: SettingsSearchItem, words: List<String>): Pair<SettingsSearchHit, Int>? {
        val title = fold(item.title)
        val path = fold(item.path)
        val aliases = item.aliases.map(::fold)
        var total = 0
        for (w in words) {
            val at = title.indexOf(w)
            total += when {
                at == 0 -> 0
                at > 0 && wordStartIn(title, w) -> 1
                at > 0 -> 2
                path.contains(w) -> 3
                aliases.any { it.contains(w) } -> 4
                else -> return null
            }
        }
        return SettingsSearchHit(item, ranges(title, words), ranges(path, words)) to total
    }

    private fun wordStartIn(text: String, word: String): Boolean {
        var at = text.indexOf(word)
        while (at >= 0) {
            if (at == 0 || !text[at - 1].isLetterOrDigit()) return true
            at = text.indexOf(word, at + 1)
        }
        return false
    }

    
    private fun ranges(text: String, words: List<String>): List<IntRange> {
        val found = buildList {
            for (w in words) {
                var at = text.indexOf(w)
                while (at >= 0) {
                    add(at until at + w.length)
                    at = text.indexOf(w, at + 1)
                }
            }
        }.sortedBy { it.first }
        val merged = mutableListOf<IntRange>()
        for (r in found) {
            val last = merged.lastOrNull()
            if (last != null && r.first <= last.last + 1) merged[merged.lastIndex] = last.first..maxOf(last.last, r.last)
            else merged += r
        }
        return merged
    }

    
    fun fold(text: String): String = buildString(text.length) { for (c in text) append(foldChar(c)) }

    private fun foldChar(c: Char): Char {
        if (c == 'đ' || c == 'Đ') return 'd'
        if (c == 'ı') return 'i'
        val base = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)
        val stripped = if (base.length > 1 && base[0].code < LATIN_END && base.drop(1).all { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }) base[0] else c
        return stripped.lowercaseChar()
    }

    private const val LATIN_END = 0x0250
    private val WHITESPACE = Regex("\\s+")
}
