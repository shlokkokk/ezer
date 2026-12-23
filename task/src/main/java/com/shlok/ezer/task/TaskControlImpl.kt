package com.shlok.ezer.task

import android.content.Context
import com.shlok.ezer.contracts.TaskControl

/**
 * Default [TaskControl] implementation delegating to [TaskService] and [TaskCenterState].
 * Keeps `ActionPass` and the action executor strictly inside `task`.
 */
class TaskControlImpl(
    private val context: Context,
    private val taskState: TaskCenterState,
    private val cancelFollowUpAction: (messageId: String) -> Boolean,
) : TaskControl {
    override fun start(goal: String, conversationId: String) {
        TaskService.start(context, goal, conversationId)
    }

    override fun steer(conversationId: String, messageId: String, text: String) {
        TaskService.start(context, text, conversationId, messageId)
    }

    override fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean): Boolean =
        TaskService.enqueueFollowUp(context, conversationId, messageId, text, startIfIdle = startIfIdle)

    override fun cancelFollowUp(conversationId: String, messageId: String): Boolean =
        cancelFollowUpAction(messageId)

    override fun drainFollowUps(conversationId: String) {
        TaskService.drainFollowUps(context, conversationId)
    }

    override fun withdrawSteer(conversationId: String, messageId: String): Boolean =
        taskState.run(conversationId)?.withdrawSteer(messageId) ?: false

    private fun key(conversationId: String): String? = taskState.run(conversationId)?.key

    override fun stop(conversationId: String) {
        key(conversationId)?.let { TaskService.cancel(context, it) }
    }

    override fun resume(conversationId: String) {
        key(conversationId)?.let { TaskService.resume(context, it) }
    }

    override fun takeOver(conversationId: String) {
        key(conversationId)?.let { TaskService.takeOver(context, runKey = it) }
    }

    override fun handBack(conversationId: String) {
        key(conversationId)?.let { TaskService.handBack(context, runKey = it) }
    }

    override fun finishedMyself(conversationId: String) {
        key(conversationId)?.let { TaskService.finishedMyself(context, runKey = it) }
    }

    override fun skip(conversationId: String) {
        key(conversationId)?.let { TaskService.skip(context, runKey = it) }
    }

    override fun answer(conversationId: String, text: String) {
        key(conversationId)?.let { TaskService.answer(context, text, it) }
    }

    override fun approve(conversationId: String, key: Int) {
        key(conversationId)?.let { TaskService.approve(context, key, it) }
    }

    override fun approveForTask(conversationId: String, key: Int) {
        key(conversationId)?.let { TaskService.approveForTask(context, key, it) }
    }

    override fun decline(conversationId: String, key: Int) {
        key(conversationId)?.let { TaskService.decline(context, key, it) }
    }
}
