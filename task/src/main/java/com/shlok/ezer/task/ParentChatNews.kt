package com.shlok.ezer.task

import com.shlok.ezer.contracts.ConversationOps
import com.shlok.ezer.contracts.DeskReportingOwner
import com.shlok.ezer.contracts.SharedAttachment
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data

/**
 * A plan made in a chat runs in the chat of the task that made it. The user looks at the chat above that one, so what came out is told there too.
 * While a task is followed by the front desk, the front desk tells it. This is for everything that runs there later.
 */
internal class ParentChatNews(private val conversations: ConversationOps) {
    /** Says [text] once per [key] in the chat [child] belongs to. False when there is no such chat or it was said before. */
    fun tell(child: String, key: String, text: String, output: Turn? = null, files: List<SharedAttachment> = emptyList()): Boolean {
        val said = text.trim().ifEmpty { return false }
        val parent = conversations.availableDeskParent(child)?.takeIf { it != child } ?: return false
        // Read first: a chat that is deleted from here on stays deleted.
        val epoch = conversations.epoch(parent)
        val runId = "$PREFIX$key"
        if (conversations.turns(parent).any { it.runId == runId }) return false
        return conversations.appendWithFiles(parent, Turn("", said, DeskTurn.REPORT_STATUS, runId = runId, deskTasks = listOf(child),
            miniapps = output?.miniapps.orEmpty(), photos = output?.photos.orEmpty(), videos = output?.videos.orEmpty(),
            audios = output?.audios.orEmpty()), files, runEpoch = epoch)
    }

    /** With the name of the plan in front, for news that does not explain itself. */
    fun tellAbout(child: String, key: String, goal: String, text: String): Boolean =
        tell(child, key, S.data.deskReportLine(title = nameOf(child, goal), result = text))

    /** How a task ended. One the user stopped is no news. */
    fun ended(child: String, key: String, goal: String, end: TaskState, output: Turn?, files: List<SharedAttachment>): Boolean = when (end) {
        is TaskState.Succeeded -> if (end.answer.isBlank()) false else tell(child, key, end.answer, output, files)
        is TaskState.Failed -> tell(child, key, S.data.deskReportLine(title = nameOf(child, goal), result = end.reason), output, files)
        else -> false
    }

    private fun nameOf(child: String, goal: String): String {
        val first = PageValues.plain(goal).lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val name = first.ifEmpty { conversations.title(child).orEmpty() }
        return if (name.length > MAX_NAME) name.take(MAX_NAME).trimEnd() + "…" else name
    }

    companion object {
        const val PREFIX = DeskTurn.RUN_PREFIX + "later:"
        private const val MAX_NAME = 80
    }
}

/** A feed of a mini app puts its result into the mini app, so the chat is left alone. */
internal fun TaskService.tellParentChat(run: TaskRun, store: ConversationOps, end: TaskState, output: Turn?, files: List<SharedAttachment>) {
    if (run.miniappFeed != null) return
    runCatching {
        // The first task of such a chat is always followed, also when it ends before the front desk has seen it start.
        if (run.triggerWindowKey == null && store.turns(run.conversationId).size < 2) return
        if (DeskReportingOwner.of(application).deskReportsEnding(run.key, end)) return
        ParentChatNews(store).ended(run.conversationId, run.triggerWindowKey ?: run.key, run.shownGoal, end, output, files)
    }.onFailure { EzerLog.w(TaskService.TAG, "could not tell the chat above", it) }
}
