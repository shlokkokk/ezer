package com.shlok.ezer.capsule

import com.shlok.ezer.chat.UserScreenSend
import com.shlok.ezer.core.engine.screen.user.CapturedScreen
import kotlinx.coroutines.launch

/** The chat of the task that takes words from the assistant panel now. Null is a new chat. */
fun CapsuleController.wordsGoTo(): String? = CapsuleCards.conversationOf(CapsuleCards.handedIn(model.cardRuns(), follow).first)

/** What was said or typed in the assistant panel. See [CapsuleCards.handedIn] for where it goes. [task] was settled when the user began: a task that asks later is not answered by it. */
fun CapsuleController.handIn(shot: CapturedScreen?, words: String, task: String?, sent: (CardInputKind) -> Unit): Boolean {
    if (sendBlocked()) return false
    scope.launch {
        val (target, kind) = CapsuleCards.handedIn(model.cardRuns().filter { it.run.conversationId == task }, task)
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
