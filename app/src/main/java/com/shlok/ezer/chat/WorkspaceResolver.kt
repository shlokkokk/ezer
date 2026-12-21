package com.shlok.ezer.chat

import android.content.Context
import com.shlok.ezer.EzerApp
import com.shlok.ezer.cap.sandbox.WorkspaceKey
import com.shlok.ezer.contracts.WorkspaceLookup
import java.util.concurrent.ConcurrentHashMap

class WorkspaceResolver(
    private val conversations: ConversationStore,
    private val projects: ProjectStore,
    private val draftProject: (String) -> String? = { null },
) : WorkspaceLookup {
    private val draftProjects = ConcurrentHashMap<String, String>()

    fun setDraftProject(conversationId: String, projectId: String?) {
        if (projectId == null) draftProjects.remove(conversationId)
        else draftProjects[conversationId] = projectId
    }

    override fun projectIdOf(conversationId: String): String? =
        (conversations.projectId(conversationId) ?: draftProjects[conversationId] ?: draftProject(conversationId))
            ?.takeIf { projects.get(it) != null }

    fun resolve(conversationId: String): WorkspaceKey =
        projectIdOf(conversationId)?.let(WorkspaceKey::Project) ?: WorkspaceKey.Conversation(conversationId)

    override fun workspaceWireOf(conversationId: String): String = resolve(conversationId).wire

    override fun isShared(conversationId: String): Boolean = projectIdOf(conversationId) != null

    interface Owner {
        val workspaceResolver: WorkspaceResolver
    }

    companion object {
        fun resolveFor(context: Context, conversationId: String): WorkspaceKey =
            (context.applicationContext as? Owner)?.workspaceResolver?.resolve(conversationId)
                ?: WorkspaceKey.Conversation(conversationId)

        fun resolver(context: Context): (String) -> WorkspaceKey = { id -> resolveFor(context, id) }
    }
}
