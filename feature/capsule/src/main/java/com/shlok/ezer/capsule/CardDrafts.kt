package com.shlok.ezer.capsule

/**
 * What is typed on the card and not sent yet, for each conversation. The card can change to another task by itself or by a tap;
 * words and screenshots never go along, so they cannot reach a task they were not meant for.
 */
class CardDrafts {
    /** The conversation the words on the card belong to. Null is a new chat. */
    var owner: String? = null
        private set
    private val waiting = HashMap<String?, CardInputUi>()

    /** The card shows [conversationId] now: puts [shown] away and gives back what was typed there. */
    fun moveTo(conversationId: String?, shown: CardInputUi): CardInputUi {
        if (conversationId == owner) return shown
        if (shown.canSend) waiting[owner] = shown.copy(open = false)
        owner = conversationId
        return waiting.remove(conversationId) ?: CardInputUi()
    }

    /** The user took the words along to [conversationId]. */
    fun carryTo(conversationId: String?) {
        owner = conversationId
    }

    /** A deleted chat. Words on the card stay for a new one. */
    fun forget(conversationId: String) {
        waiting.remove(conversationId)
        if (owner == conversationId) owner = null
    }

    /** Words stay when the card closes, screenshots do not. */
    fun cardClosed() {
        waiting.entries.removeAll { it.value.draft.isBlank() }
        waiting.replaceAll { _, input -> input.collapsed() }
    }
}
