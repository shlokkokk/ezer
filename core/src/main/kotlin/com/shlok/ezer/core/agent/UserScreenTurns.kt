package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.screen.user.UserScreen
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage
import com.shlok.ezer.core.engine.screen.user.UserScreenPrompt
import com.shlok.ezer.core.engine.screen.user.UserScreenSource
import com.shlok.ezer.core.model.Part
import java.time.ZoneId
import kotlinx.coroutines.CancellationException

internal class UserScreenTurns(
    private val source: UserScreenSource?,
    private val zone: ZoneId,
    private val seesImages: Boolean,
    
    private val canAskVision: Boolean,
    private val image: (ByteArray) -> Part,
    
    private val seen: (UserScreen) -> Unit = {},
    /** Takes codes and passwords out of a line of text. */
    private val hide: (String) -> String = { it },
) {
    
    class Rendered(val said: String, val images: List<Part>, val details: List<Pair<String, String>>, val words: String)

    private val cache = HashMap<String, UserScreen?>()

    /** Screens with a code on them. Their picture would show it, so only the text goes along. */
    private val covered = HashSet<String>()

    
    suspend fun render(raw: String): Rendered? {
        val p = UserScreenMessage.parse(raw)
        if (!p.hasScreen) return null
        val screens = p.screens.map { it to load(it) }
        screens.forEach { (_, s) -> s?.let(seen) }
        val said = screens.mapIndexed { i, (id, s) -> UserScreenPrompt.said(id, s, if (i == screens.lastIndex) p.words else "", zone) }
            .joinToString("\n")
        val images = if (!seesImages) emptyList() else screens.mapNotNull { (id, s) ->
            if (s == null || s.blocked || id in covered) null else read { source?.image(id) }?.let(image)
        }
        val details = screens.mapNotNull { (_, s) ->
            s?.let { "user's screen · ${it.app}" to UserScreenPrompt.detail(it, p.words.isEmpty(), canAskVision && !it.blocked, zone) }
        }
        return Rendered(said, images, details, p.words)
    }

    
    suspend fun collapse(turns: List<Turn>): List<Turn> {
        if (turns.none { t -> UserScreenMessage.has(t.userText) || t.steers.any(UserScreenMessage::has) }) return turns
        turns.flatMap { listOf(it.userText) + it.steers }.flatMap { UserScreenMessage.parse(it).screens }.distinct().forEach { load(it) }
        fun one(text: String) = UserScreenPrompt.collapse(text, { cache[it] }, zone)
        return turns.map { t -> t.copy(userText = one(t.userText), steers = t.steers.map(::one)) }
    }

    
    suspend fun asText(raw: String): String {
        val r = render(raw) ?: return raw
        return (listOf(r.said) + r.details.map { it.second }).joinToString("\n\n")
    }

    private suspend fun load(id: String): UserScreen? = cache.getOrPut(id) {
        read { source?.screen(id) }?.let { s ->
            s.copy(lines = s.lines.map { it.copy(text = hide(it.text)) }).also { if (it != s) covered += id }
        }
    }

    private inline fun <T> read(block: () -> T?): T? =
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
}
