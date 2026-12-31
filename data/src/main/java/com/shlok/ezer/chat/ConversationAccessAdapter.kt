package com.shlok.ezer.chat

import android.content.Context
import com.shlok.ezer.contracts.ConversationBrief
import com.shlok.ezer.contracts.ConversationOps
import com.shlok.ezer.contracts.MainModelRef
import com.shlok.ezer.contracts.SharedAttachment
import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.model.ConversationMeter
import com.shlok.ezer.core.engine.screen.user.UserScreenSource
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.engine.workspace.CheckedFile
import com.shlok.ezer.settings.ModelChoice

/** Bridges [ConversationStore], [UserScreenFiles], and [KeptFiles] to [ConversationAccess] without leaking `chat` internals. */
class ConversationAccessAdapter(
    private val store: ConversationStore,
    private val context: Context? = null,
    private val userScreens: UserScreenFiles? = null,
) : ConversationOps {
    override fun newConversation(): String = store.newConversation()
    override fun title(conversationId: String): String? = store.title(conversationId)
    override fun setTitle(conversationId: String, title: String): Boolean = store.setTitle(conversationId, title)
    override fun openConversation(conversationId: String) = store.setCurrent(CurrentChat.Open(conversationId))
    override fun epoch(conversationId: String): Long = store.epoch(conversationId)
    override fun deskParent(id: String): String? = store.deskParent(id)
    override fun turns(conversationId: String): List<Turn> = store.turns(conversationId)
    override fun meter(conversationId: String): ConversationMeter = store.meter(conversationId)
    override fun availableDeskParent(id: String): String? = store.availableDeskParent(id)
    override fun mainChoice(conversationId: String): MainModelRef? = store.settings(conversationId).main?.toRef()
    override fun runMainChoice(conversationId: String): MainModelRef? = store.runMainChoice(conversationId)?.toRef()
    override fun runReasoningEffort(conversationId: String): String? = store.runReasoningEffort(conversationId)

    private fun ModelChoice.toRef(): MainModelRef = when (this) {
        is ModelChoice.Model -> MainModelRef(isGroup = false, id = configId)
        is ModelChoice.Group -> MainModelRef(isGroup = true, id = groupId)
    }

    override suspend fun ensureTitle(conversationId: String, first: String, models: () -> List<ChatModel>, language: String?) =
        ConversationTitler.ensure(store, conversationId, first, models, language)

    override fun append(conversationId: String, turn: Turn, runEpoch: Long?): Boolean =
        store.append(conversationId, turn, runEpoch)

    override fun appendWithFiles(conversationId: String, turn: Turn, files: List<SharedAttachment>, runEpoch: Long?): Boolean =
        store.append(
            conversationId,
            turn,
            files.map { SharedFile(it.name, it.size, it.savedAs, it.uri, it.sha256) },
            runEpoch = runEpoch,
        )

    override fun updateTurn(conversationId: String, runId: String, transform: (Turn) -> Turn) =
        store.updateTurn(conversationId, runId, transform)

    override fun listBriefPage(
        offset: Int,
        limit: Int,
        pending: List<ConversationBrief>,
        includeArchived: Boolean,
    ): List<ConversationBrief> = store.listPage(
        offset,
        limit,
        pending.map { ConversationSummary(it.id, it.title, it.updatedAt, archivedAt = it.archivedAt) },
        includeArchived = includeArchived,
    ).map { ConversationBrief(it.id, it.title, it.updatedAt, it.archivedAt) }

    override fun plainTitle(title: String): String = ChatTitleFormat.plainTitle(title)

    override fun userScreenSource(conversationId: String): UserScreenSource =
        requireNotNull(userScreens) { "userScreens not provided" }.source(conversationId)

    override suspend fun keepSharedFile(conversationId: String, file: CheckedFile, name: String): SharedAttachment {
        val kept = KeptFiles.keep(requireNotNull(context) { "context not provided" }, conversationId, file, name)
        return SharedAttachment(kept.name, kept.size, kept.savedAs, kept.uri, kept.sha256)
    }
}
