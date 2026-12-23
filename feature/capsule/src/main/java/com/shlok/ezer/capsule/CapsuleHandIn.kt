package com.shlok.ezer.capsule

import com.shlok.ezer.chat.UserScreenSend
import com.shlok.ezer.core.screen.user.CapturedScreen
import kotlinx.coroutines.launch

internal fun CapsuleController.handIn(shot: CapturedScreen?, words: String, sent: (CardInputKind) -> Unit): Boolean {
    if (sendBlocked()) return false
    scope.launch {
        val chat = loadIdle()
        val card = CapsuleCards.of(model.cardRuns(), follow, chat)
        val input = card?.let(CapsuleCards::input)?.kind
        val (target, kind) = if (card != null && input != null) card to input else chat to CardInputKind.Start
        if (shot == null) {
            submit(target, kind, words, CapsuleCards.conversationOf(target))
            refresh()
            sent(kind)
            return@launch
        }
        UserScreenSend.send(
            context, scope, shot, words,
            conversationId = { CapsuleCards.conversationOf(target) ?: com.shlok.ezer.chat.ConversationStore.shared(context).newConversation() },
            onExpired = {},
        ) { text, conversationId ->
            submit(target, kind, text, conversationId)
            refresh()
            sent(kind)
        }
    }
    return true
}
