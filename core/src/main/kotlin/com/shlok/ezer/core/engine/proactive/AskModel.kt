package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.engine.screen.Untrusted
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** What came of one question to the model. */
internal sealed interface Asked {
    class Answer(val text: String) : Asked

    /** The daily limit for work in the background is used up. */
    data object BudgetExhausted : Asked

    /** [late]: no answer in time. [unreachable]: no connection. */
    class Failed(val unreachable: Boolean = false, val late: Boolean = false) : Asked
}

/** Asks the model one thing, without tools and without a conversation. When the caller is cancelled, so is this; nothing else is thrown. */
internal suspend fun ChatModel.askOnce(prompt: String, input: String, timeoutMs: Long): Asked = try {
    val question = Message(Role.User, listOf(Part.Text(input)), Author.Ezer)
    val reply = withTimeoutOrNull(timeoutMs) { complete(Prompts.role(prompt), listOf(question), emptyList()) }
    if (reply == null) Asked.Failed(late = true) else Asked.Answer(reply.parts.filterIsInstance<Part.Text>().joinToString("", transform = Part.Text::text))
} catch (_: ModelError.ProactiveBudgetExceeded) {
    Asked.BudgetExhausted
} catch (e: Exception) {
    currentCoroutineContext().ensureActive()
    Asked.Failed(unreachable = e !is CancellationException && (e is ModelError.Network || e is ModelError.Proxy || e is IOException))
}

private val TAG = Regex("<\\s*/?\\s*untrusted", RegexOption.IGNORE_CASE)

/** Words of a notification cannot close the tag they are put in. */
internal fun withoutTag(s: String): String = s.replace(TAG, "(untrusted")

/** Marks [s] for the model as something others wrote. */
internal fun quoted(s: String): String = Untrusted.wrap(withoutTag(s))
