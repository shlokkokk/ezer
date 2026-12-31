package com.shlok.ezer.chat

import android.content.Context
import android.widget.Toast
import com.shlok.ezer.core.engine.screen.user.CapturedScreen
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

object UserScreenSend {
    private const val TAG = "EzerUserScreenSend"

    fun send(
        context: Context,
        scope: CoroutineScope,
        shot: CapturedScreen,
        words: String,
        conversationId: () -> String,
        onExpired: () -> Unit,
        submit: (text: String, conversationId: String) -> Unit,
    ) {
        val appAccess = com.shlok.ezer.settings.AppAccessStore.of(context)
        val userScreens = UserScreenFiles.of(context)
        val access = appAccess.current()
        if (shot.sourcePackages.any { !access.canShare(it) }) {
            expired(context, onExpired)
            return
        }
        val id = conversationId()
        scope.launch {
            val saved = runCatching { userScreens.save(id, shot) }
                .onFailure { EzerLog.w(TAG, "could not save the screen", it) }.getOrNull() ?: return@launch
            val latest = appAccess.current()
            if (shot.sourcePackages.any { !latest.canShare(it) }) {
                expired(context, onExpired)
                return@launch
            }
            submit(UserScreenMessage.compose(saved.id, words), id)
        }
    }

    private fun expired(context: Context, onExpired: () -> Unit) {
        onExpired()
        Toast.makeText(context, S.data.appaccessShareExpired, Toast.LENGTH_SHORT).show()
    }
}
