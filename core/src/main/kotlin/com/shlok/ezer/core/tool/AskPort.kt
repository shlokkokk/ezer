package com.shlok.ezer.core.tool

internal interface AskPort {
    suspend fun awaitAnswer(prompt: String, options: List<String>?): String?

    /** Whether the user wants to be asked before a message goes out. */
    val asksFirst: Boolean get() = false
}
