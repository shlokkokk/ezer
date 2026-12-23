package com.shlok.ezer.chat

sealed interface ChatTarget {
    data class Message(val turnIndex: Int, val steerIndex: Int?) : ChatTarget
    data class Reply(val turnIndex: Int, val steerIndex: Int, val interrupted: Boolean) : ChatTarget
    data class Files(val turnIndex: Int) : ChatTarget
    data class Status(val turnIndex: Int) : ChatTarget
    data class Call(val callId: String) : ChatTarget
}
