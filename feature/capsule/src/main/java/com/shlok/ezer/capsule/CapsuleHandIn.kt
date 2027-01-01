package com.shlok.ezer.capsule

import com.shlok.ezer.chat.UserScreenSend
import com.shlok.ezer.core.engine.screen.user.CapturedScreen
import kotlinx.coroutines.launch

/** What was said or typed in the assistant panel. See [CapsuleCards.handedIn] for where it goes. */
fun CapsuleController.handIn(shot: CapturedScreen?, words: String, sent: (CardInputKind) -> Unit): Boolean {
    if (sendBlocked()) return false
    scope.launch {
        val (target, kind) = CapsuleCards.handedIn(model.cardRuns(), follow)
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
