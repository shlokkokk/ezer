package com.shlok.ezer.core.engine.agent.context

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.screen.user.UserScreen
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage
import com.shlok.ezer.core.engine.screen.user.UserScreenPrompt
import com.shlok.ezer.core.engine.screen.user.UserScreenSource
import com.shlok.ezer.core.model.Part
import java.time.ZoneId
import kotlinx.coroutines.CancellationException

/** Puts the screens that the user handed in with a message in front of the model. The message itself only holds their numbers. */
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
    /** [said]: the message with a short word for each screen. [details]: what each one says, with where it was. [words]: the user's own. */
    class Rendered(val said: String, val images: List<Part>, val details: List<Pair<String, String>>, val words: String)

    /** [covered]: there was a code on it. A picture would show that code, so only the text goes along. */
    private class Handed(val screen: UserScreen?, val covered: Boolean)
    private val handed = HashMap<String, Handed>()

    /** Null when there is no screen with the message. */
    suspend fun render(raw: String): Rendered? {
        val message = UserScreenMessage.parse(raw)
        if (!message.hasScreen) return null
        val all = message.screens.map { it to load(it) }
        val screens = all.mapNotNull { (id, h) -> h.screen?.let { Triple(id, it, h.covered) } }
        screens.forEach { seen(it.second) }
        return Rendered(
            // The user's words stand once, behind the last screen.
            all.mapIndexed { i, (id, h) -> UserScreenPrompt.said(id, h.screen, if (i == all.lastIndex) message.words else "", zone) }.joinToString("\n"),
            screens.filter { (_, s, covered) -> seesImages && !s.blocked && !covered }.mapNotNull { (id) -> orNull { source?.image(id) }?.let(image) },
            screens.map { (_, s) -> "user's screen · ${s.app}" to UserScreenPrompt.detail(s, message.words.isEmpty(), canAskVision && !s.blocked, zone) },
            message.words,
        )
    }

    /** In earlier turns a screen is only a short word. */
    suspend fun collapse(turns: List<Turn>): List<Turn> {
        val ids = turns.flatMap { it.steers + it.userText }.filter(UserScreenMessage::has).flatMap { UserScreenMessage.parse(it).screens }
        if (ids.isEmpty()) return turns
        ids.distinct().forEach { load(it) }
        fun short(text: String) = UserScreenPrompt.collapse(text, { handed[it]?.screen }, zone)
        return turns.map { it.copy(userText = short(it.userText), steers = it.steers.map(::short)) }
    }

    /** All of it as one text, for a message that comes while the task runs. */
    suspend fun asText(raw: String): String = render(raw)?.let { r -> (listOf(r.said) + r.details.map { it.second }).joinToString("\n\n") } ?: raw

    private suspend fun load(id: String): Handed = handed[id] ?: orNull { source?.screen(id) }.let { s ->
        val safe = s?.copy(lines = s.lines.map { it.copy(text = hide(it.text)) })
        Handed(safe, safe != s)
    }.also { handed[id] = it }

    private inline fun <T> orNull(read: () -> T?): T? = try { read() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
}
