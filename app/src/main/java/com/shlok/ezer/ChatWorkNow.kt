package com.shlok.ezer

import com.shlok.ezer.core.engine.frontdesk.DeskTaskPhase
import com.shlok.ezer.frontdesk.ChatWork

/** What runs in one chat: its own task and the ones it handed out. */
internal class ChatWorkNow(private val app: EzerApp) : ChatWork {
    private fun handedOut(conversation: String) = app.desks.existing(conversation)?.active?.value.orEmpty().filter { it.state in OPEN }

    override fun busy(conversation: String): Boolean =
        conversation in app.taskState.activeConversations.value || handedOut(conversation).isNotEmpty()

    override fun stop(conversation: String) {
        if (conversation in app.taskState.activeConversations.value) app.taskControl.stop(conversation)
        val desk = app.desks.existing(conversation) ?: return
        handedOut(conversation).forEach { desk.cancel(it.taskId) }
    }

    private companion object {
        val OPEN = setOf(DeskTaskPhase.Queued, DeskTaskPhase.Running, DeskTaskPhase.NeedsYou)
    }
}
