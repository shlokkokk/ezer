package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part

/**
 * Ensures pinned context/rule messages dropped by aggressive compression are restored.
 */
object ContextRecovery {
    fun ensure(messages: List<Message>, pinned: List<Message>): List<Message> {
        if (pinned.isEmpty()) return messages
        val existingTexts = messages.flatMap { m -> m.parts.filterIsInstance<Part.Text>().map { it.text } }.toSet()
        val missing = pinned.filter { pm ->
            val texts = pm.parts.filterIsInstance<Part.Text>().map { it.text }
            texts.isNotEmpty() && texts.none { it in existingTexts }
        }
        return if (missing.isEmpty()) messages else missing + messages
    }
}
