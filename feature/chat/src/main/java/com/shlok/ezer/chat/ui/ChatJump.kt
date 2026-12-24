package com.shlok.ezer.chat.ui

import com.shlok.ezer.chat.ChatTarget


data class ChatJump(val conversationId: String, val target: ChatTarget, val serial: Long)
