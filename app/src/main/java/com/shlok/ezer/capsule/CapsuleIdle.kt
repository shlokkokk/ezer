package com.shlok.ezer.capsule

import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.CurrentChat

object CapsuleIdle {
    fun chat(current: CurrentChat?, recent: CardView.Chat?, title: (String) -> String? = { null }): CardView.Chat = when (current) {
        null -> recent ?: CardView.Chat(null)
        CurrentChat.Fresh -> CardView.Chat(null, fresh = true)
        is CurrentChat.Open -> CardView.Chat(current.id, title = title(current.id), current = true)
    }

    
    fun started(store: ConversationStore, conversationId: String) {
        runCatching { store.setCurrent(CurrentChat.Open(conversationId)) }
    }
}
