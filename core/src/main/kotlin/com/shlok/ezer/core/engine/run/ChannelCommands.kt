package com.shlok.ezer.core.engine.run

import java.util.Locale

/** The few words that mean something in a chat before any model reads them. */
object ChannelCommands {
    private val stopping = listOf("stop", "cancel").flatMap { listOf(it, "$it task", "/$it") }.toSet() + "stop all"

    /** One, as European, Arabic and Persian keyboards write it. */
    private const val ONES = "1\u0661\u06F1"

    fun isStop(text: String): Boolean = text.trim().lowercase(Locale.ROOT) in stopping

    fun isApproval(text: String): Boolean = text.trim().singleOrNull()?.let { it in ONES } == true
}
