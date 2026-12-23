package com.shlok.ezer.chat.ui

import com.shlok.ezer.contracts.TaskRunNotes

interface TaskActions {
    fun start(goal: String, conversationId: String)
    
    fun steer(conversationId: String, messageId: String, text: String) = start(text, conversationId)
    
    fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean = true): Boolean {
        start(text, conversationId)
        return true
    }
    
    fun cancelFollowUp(conversationId: String, messageId: String): Boolean = false
    
    fun drainFollowUps(conversationId: String) {}
    fun withdrawSteer(conversationId: String, messageId: String): Boolean = false
    
    fun show(conversationId: String) {}

    fun cancelIn(conversationId: String)
    fun resumeIn(conversationId: String)
    fun takeOverIn(conversationId: String)
    fun handBackIn(conversationId: String)
    fun finishedMyselfIn(conversationId: String)
    fun skipIn(conversationId: String)
    fun answerIn(conversationId: String, text: String)
    
    fun approveIn(conversationId: String, key: Int)
    fun declineIn(conversationId: String, key: Int)
    
    fun approveForTaskIn(conversationId: String, key: Int) = approveIn(conversationId, key)
    
    fun togglePipSoundIn(conversationId: String) {}
}

interface LearningActions {
    suspend fun undo(token: String): Boolean
    fun viewSkill(draftId: String)
    suspend fun restoreSkill(name: String)
    suspend fun deleteSkill(name: String)
    
    suspend fun save(notes: TaskRunNotes)
}
