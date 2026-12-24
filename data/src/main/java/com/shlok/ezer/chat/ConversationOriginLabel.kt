package com.shlok.ezer.chat

import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data

fun originLabel(origin: ConversationSummary.Origin?): String? = when (origin) {
    is ConversationSummary.Origin.Via -> S.data.chatSourceVia(source = origin.name)
    ConversationSummary.Origin.Computer -> S.data.chatSourceMcp
    null -> null
}
