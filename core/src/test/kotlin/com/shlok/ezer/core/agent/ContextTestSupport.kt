package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.context.ContextBuilder
import com.shlok.ezer.core.engine.agent.context.ContextKind
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part

internal fun List<Message>.withoutRuntime(): List<Message> = map(ContextBuilder::withoutRuntimeState).filter { it.parts.isNotEmpty() }

internal fun Message.plainText(): String = ContextBuilder.withoutRuntimeState(this).let { m ->
    ContextBuilder.bodyOf(m) ?: m.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
}

internal fun List<Message>.contextBodies(vararg kinds: ContextKind): List<String> =
    withoutRuntime().filter { ContextBuilder.kindOf(it) in kinds }.mapNotNull { ContextBuilder.bodyOf(it) }

internal fun List<Message>.runtimeStates(): List<String> = flatMap { it.parts }.filterIsInstance<Part.Text>()
    .filter { ContextBuilder.kindOf(it.text) == ContextKind.RuntimeState }
    .map { ContextBuilder.bodyOf(com.shlok.ezer.core.model.Message(com.shlok.ezer.core.model.Role.User, listOf(it), com.shlok.ezer.core.model.Author.Ezer))!! }
