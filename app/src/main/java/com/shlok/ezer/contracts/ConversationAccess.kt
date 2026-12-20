package com.shlok.ezer.contracts

import com.shlok.ezer.core.agent.Turn

/**
 * Narrow read/write contract over persisted conversations for callers outside `chat`.
 * Keeps Android types and storage internals out of cross-feature contracts.
 */
interface ConversationAccess {
    fun newConversation(): String
    fun title(conversationId: String): String?
    fun epoch(conversationId: String): Long
    fun deskParent(id: String): String?
    fun turns(conversationId: String): List<Turn>
    fun append(conversationId: String, turn: Turn, runEpoch: Long? = null): Boolean
    fun updateTurn(conversationId: String, runId: String, transform: (Turn) -> Turn)
}
