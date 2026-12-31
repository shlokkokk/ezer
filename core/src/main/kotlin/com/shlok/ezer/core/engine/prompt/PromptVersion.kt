package com.shlok.ezer.core.engine.prompt

import com.shlok.ezer.core.model.ToolSpec
import java.security.MessageDigest

/** A short mark that changes with every word the model gets to begin with, so that two records can be compared. */
object PromptVersion {
    private const val BYTES = 6

    fun of(system: String, tools: List<ToolSpec>): String {
        val hash = MessageDigest.getInstance("SHA-256").apply { update(system.toByteArray()) }
        for (tool in tools) hash.update("\n\n${tool.name}\n${tool.description}\n${tool.parametersJsonSchema}".toByteArray())
        return hash.digest().take(BYTES).joinToString("") { "%02x".format(it) }
    }
}
