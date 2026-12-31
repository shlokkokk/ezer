package com.shlok.ezer.calls

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import java.util.UUID

class OwnerQuestions(
    private val write: (conversationId: String, turn: Turn) -> Unit,
    private val askedLine: (question: String, notified: Boolean) -> String,
    private val answeredLine: () -> String,
    private val withdrawnLine: () -> String,
) {
    class Handle(val token: String, val conversationId: String?, val question: String)

    private class Entry(val handle: Handle, val onAnswer: (String) -> Unit)

    private val open = LinkedHashMap<String, Entry>()

    
    fun open(conversationId: String?, question: String, notified: Boolean, onAnswer: (String) -> Unit): Handle {
        val handle = Handle(UUID.randomUUID().toString(), conversationId, question)
        synchronized(open) { open[handle.token] = Entry(handle, onAnswer) }
        conversationId?.let { write(it, Turn(userText = "", outcome = askedLine(question, notified), status = DeskTurn.REPORT_STATUS)) }
        return handle
    }

    
    fun question(token: String): String? = synchronized(open) { open[token]?.handle?.question }

    
    fun answer(token: String, text: String): Boolean {
        val reply = text.trim().takeIf { it.isNotEmpty() } ?: return false
        val entry = synchronized(open) { open.remove(token) } ?: return false
        deliver(entry, reply)
        return true
    }

    
    fun answerIn(conversationId: String, text: String): Boolean {
        val reply = text.trim().takeIf { it.isNotEmpty() } ?: return false
        val entry = synchronized(open) {
            open.values.lastOrNull { it.handle.conversationId == conversationId }?.also { open.remove(it.handle.token) }
        } ?: return false
        deliver(entry, reply)
        return true
    }

    
    fun cancel(token: String) {
        synchronized(open) { open.remove(token) }
    }

    
    fun withdraw(token: String) {
        val entry = synchronized(open) { open.remove(token) } ?: return
        entry.handle.conversationId?.let { write(it, Turn(userText = "", outcome = withdrawnLine(), status = DeskTurn.REPORT_STATUS)) }
    }

    private fun deliver(entry: Entry, reply: String) {
        entry.handle.conversationId?.let { write(it, Turn(userText = reply, outcome = answeredLine(), status = DeskTurn.REPORT_STATUS)) }
        entry.onAnswer(reply)
    }

    interface Owner {
        val ownerQuestions: OwnerQuestions
    }

    companion object {
        fun of(context: android.content.Context): OwnerQuestions = (context.applicationContext as? Owner)?.ownerQuestions
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement OwnerQuestions.Owner")
    }
}
