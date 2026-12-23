package com.shlok.ezer.contracts

/**
 * Narrow control contract for starting, steering, and managing task runs from `chat` and other features.
 * Intentionally carries no Android types, `ActionPass`, or executor references.
 */
interface TaskControl {
    fun start(goal: String, conversationId: String)
    fun steer(conversationId: String, messageId: String, text: String)
    fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean): Boolean
    fun cancelFollowUp(conversationId: String, messageId: String): Boolean
    fun drainFollowUps(conversationId: String)
    fun withdrawSteer(conversationId: String, messageId: String): Boolean
    fun stop(conversationId: String)
    fun resume(conversationId: String)
    fun takeOver(conversationId: String)
    fun handBack(conversationId: String)
    fun finishedMyself(conversationId: String)
    fun skip(conversationId: String)
    fun answer(conversationId: String, text: String)
    fun approve(conversationId: String, key: Int)
    fun approveForTask(conversationId: String, key: Int)
    fun decline(conversationId: String, key: Int)
}
