package com.shlok.ezer.core.run

import java.util.Locale

object ChannelCommands {
    private val STOP = setOf("stop", "stop task", "cancel", "cancel task", "stop all", "/stop", "/cancel")

    fun isStop(text: String): Boolean = text.trim().lowercase(Locale.ROOT) in STOP

    
    fun isApproval(text: String): Boolean = text.trim() in APPROVE

    private val APPROVE = setOf("1", "١", "۱")
}
