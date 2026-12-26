package com.shlok.ezer.core.engine.run

object ChannelCommands {
    private val STOP_PHRASES: Set<String> = setOf(
        "stop",
        "stop task",
        "cancel",
        "cancel task",
        "stop all",
        "/stop",
        "/cancel",
    )

    private val APPROVAL_TEXTS: Set<String> = setOf(
        "1",
        "\u0661", // Arabic-Indic digit 1
        "\u06F1", // Extended Arabic-Indic digit 1
    )

    fun isStop(text: String): Boolean = text.trim().lowercase() in STOP_PHRASES

    fun isApproval(text: String): Boolean = text.trim() in APPROVAL_TEXTS
}
