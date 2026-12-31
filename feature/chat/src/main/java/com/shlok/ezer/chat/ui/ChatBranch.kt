package com.shlok.ezer.chat.ui

import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.core.engine.agent.talk.AttachedPage
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage

internal fun canBranchAt(exchanges: List<Exchange>, turn: Int, blocked: Boolean): Boolean =
    !blocked && turn in exchanges.indices && exchanges[turn].status.branchable

internal fun canRetryAt(exchanges: List<Exchange>, turn: Int, blocked: Boolean): Boolean =
    canBranchAt(exchanges, turn, blocked) && exchanges[turn].goal.isNotBlank()

private fun turnOf(key: String, prefix: String): Int? =
    if (key.startsWith(prefix)) key.removePrefix(prefix).toIntOrNull() else null

internal fun branchableTurn(exchanges: List<Exchange>, key: String, blocked: Boolean): Int? =
    turnOf(key, "r")?.takeIf { canBranchAt(exchanges, it, blocked) }

internal val ExchangeStatus.branchable: Boolean
    get() = when (this) {
        is ExchangeStatus.Done, is ExchangeStatus.Failed, is ExchangeStatus.Cancelled -> true
        else -> false
    }

data class BranchRetry(
    val conversationId: String,
    val prefill: String,
    val needsReattach: Boolean,
    val failures: List<com.shlok.ezer.chat.RetryAttachmentResult> = emptyList(),
    val screenNeedsReattach: Boolean = false,
)

internal fun retryableTurn(exchanges: List<Exchange>, key: String, blocked: Boolean): Int? =
    turnOf(key, "u")?.takeIf { canRetryAt(exchanges, it, blocked) }

internal fun retryText(raw: String): String =
    UserScreenMessage.parse(AttachmentMessage.parse(QuoteMessage.words(AttachedPage.words(PageValues.plain(raw)))).words).words.trim()

internal fun needsReattach(raw: String): Boolean {
    val attached = AttachmentMessage.parse(QuoteMessage.words(AttachedPage.words(raw)))
    return attached.hasAttachments || UserScreenMessage.parse(attached.words).hasScreen
}

/**
 * Decomposes a sent user message `goal` into its editable text + quote and any attached
 * web-page / attachment / screen metadata that must be preserved across in-place edits.
 */
internal data class EditableMessageParts(
    val page: AttachedPage.Page?,
    val quote: QuoteMessage.Quote?,
    val files: List<Pair<String, String>>,
    val screens: List<String>,
    val words: String,
) {
    val hasNonTextPayload: Boolean
        get() = page != null || files.isNotEmpty() || screens.isNotEmpty()

    fun canSave(newWords: String): Boolean = newWords.trim().isNotEmpty() || hasNonTextPayload

    
    fun compose(newWords: String, newQuote: QuoteMessage.Quote?): String {
        var body = screens.foldRight(PageValues.plain(newWords).trim()) { id, acc -> UserScreenMessage.compose(id, acc) }
        if (files.isNotEmpty()) body = com.shlok.ezer.core.engine.agent.talk.AttachmentLines.compose(body, files)
        body = QuoteMessage.compose(newQuote, body)
        if (page != null) body = AttachedPage.compose(page, body)
        return body
    }

    
    fun withoutFiles(): String = copy(files = emptyList()).compose(words, quote)

    companion object {
        fun canSave(rawGoal: String, newWords: String): Boolean = parse(rawGoal).canSave(newWords)

        fun parse(raw: String): EditableMessageParts {
            val paged = AttachedPage.parse(raw)
            val quoted = QuoteMessage.parse(paged.words)
            val attached = com.shlok.ezer.core.engine.agent.talk.AttachmentLines.parse(quoted.words)
            val screened = UserScreenMessage.parse(attached.words)
            return EditableMessageParts(
                page = paged.page,
                quote = quoted.quote,
                files = attached.files,
                screens = screened.screens,
                words = PageValues.plain(screened.words),
            )
        }
    }
}
