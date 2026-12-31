package com.shlok.ezer.contracts

import android.content.Context
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.model.ConversationMeter
import com.shlok.ezer.core.engine.screen.user.UserScreenSource
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.engine.workspace.CheckedFile

data class ConversationBrief(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val archivedAt: Long? = null,
)

data class SharedAttachment(
    val name: String,
    val size: Long = 0,
    val savedAs: String = "",
    val uri: String = "",
    val sha256: String? = null,
)

data class MainModelRef(val isGroup: Boolean, val id: String)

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

interface ConversationOps : ConversationAccess {
    fun setTitle(conversationId: String, title: String): Boolean
    fun openConversation(conversationId: String)
    /** The chat a desk task belongs to, or null when that chat is gone. */
    fun availableDeskParent(id: String): String?
    fun meter(conversationId: String): ConversationMeter
    fun mainChoice(conversationId: String): MainModelRef?
    fun runMainChoice(conversationId: String): MainModelRef?
    fun runReasoningEffort(conversationId: String): String?
    suspend fun ensureTitle(conversationId: String, first: String, models: () -> List<ChatModel>, language: String? = null)
    fun appendWithFiles(conversationId: String, turn: Turn, files: List<SharedAttachment> = emptyList(), runEpoch: Long? = null): Boolean
    fun listBriefPage(offset: Int, limit: Int, pending: List<ConversationBrief>, includeArchived: Boolean): List<ConversationBrief>
    /** One readable line for a stored title, which can hold attachment, page or screen markers. */
    fun plainTitle(title: String): String
    fun userScreenSource(conversationId: String): UserScreenSource
    suspend fun keepSharedFile(conversationId: String, file: CheckedFile, name: String): SharedAttachment

    interface Owner {
        val conversationAccess: ConversationOps
    }

    companion object {
        fun of(context: Context): ConversationOps =
            (context.applicationContext as? Owner)?.conversationAccess
                ?: error("Application (${context.applicationContext.javaClass.name}) must implement ConversationOps.Owner")
    }
}
