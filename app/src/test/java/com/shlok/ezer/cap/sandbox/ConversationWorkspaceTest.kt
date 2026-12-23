package com.shlok.ezer.cap.sandbox

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import com.shlok.ezer.contracts.WorkspaceLookup
import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.contracts.WorkspaceKey

class ConversationWorkspaceTest {
    private class App(private val projects: Map<String, String>) : Application(), WorkspaceLookup, WorkspaceLookup.Owner {
        override val workspaceLookup get() = this
        override fun projectIdOf(conversationId: String) = projects[conversationId]
        override fun workspaceWireOf(conversationId: String) = error("not needed")
        override fun isShared(conversationId: String) = conversationId in projects
    }

    private fun context(app: Context) = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = app
    }

    @Test fun projectConversationsUseTheProjectWorkspace() {
        val context = context(App(mapOf("c1" to "proj_1")))
        assertEquals(WorkspaceKey.Project("proj_1"), workspaceKeyOf(context, "c1"))
        assertEquals(WorkspaceKey.Conversation("c2"), workspaceKeyOf(context, "c2"))
    }

    @Test fun conversationIdThatLooksLikeAProjectStaysAConversation() {
        assertEquals(WorkspaceKey.Conversation("p:proj_1"), workspaceKeyOf(context(App(emptyMap())), "p:proj_1"))
    }

    @Test fun withoutTheAppTheConversationKeepsItsOwnWorkspace() {
        assertEquals(WorkspaceKey.Conversation("c1"), workspaceKeyOf(context(Application()), "c1"))
    }
}
