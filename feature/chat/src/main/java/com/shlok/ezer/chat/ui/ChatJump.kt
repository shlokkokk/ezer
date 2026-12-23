package com.shlok.ezer.chat.ui

typealias ChatTarget = com.shlok.ezer.chat.ChatTarget

data class ChatJump(val conversationId: String, val target: ChatTarget, val serial: Long)
