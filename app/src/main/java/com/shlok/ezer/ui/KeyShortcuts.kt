package com.shlok.ezer.ui

import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.shlok.ezer.chat.ui.ChatViewModel
import com.shlok.ezer.chat.ui.SearchNow
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.app
import com.shlok.ezer.strings.chat
import com.shlok.ezer.strings.design

/**
 * What a hardware keyboard can do on every page. Android asks for these only when the input box under the cursor had no use for
 * the keys, and with nothing but Ctrl held: on many keyboards Ctrl and Alt together write letters.
 */
internal enum class KeyShortcut(val key: Int, val label: () -> String) {
    NewChat(KeyEvent.KEYCODE_N, { S.design.chatNew }),
    Search(KeyEvent.KEYCODE_K, { S.chat.drawerSearchHint }),
    Settings(KeyEvent.KEYCODE_COMMA, { S.design.settingsTitle }),
    Stop(KeyEvent.KEYCODE_PERIOD, { S.app.keyStop });

    companion object {
        fun of(key: Int, onlyCtrl: Boolean, repeated: Boolean): KeyShortcut? = if (onlyCtrl && !repeated) entries.find { it.key == key } else null

        fun of(event: KeyEvent): KeyShortcut? = of(event.keyCode, event.hasModifiers(KeyEvent.META_CTRL_ON), event.repeatCount > 0)

        /** For the list Android shows for Search and /. */
        fun group(): KeyboardShortcutGroup = KeyboardShortcutGroup(
            com.shlok.ezer.strings.APP_NAME,
            entries.map { KeyboardShortcutInfo(it.label(), it.key, KeyEvent.META_CTRL_ON) } +
                KeyboardShortcutInfo(S.app.keySend, KeyEvent.KEYCODE_ENTER, KeyEvent.META_CTRL_ON),
        )
    }
}

/** While Ezer is being set up only the steps of that count. */
@Composable
internal fun KeyShortcutEffect(pressed: KeyShortcut?, settingUp: Boolean, nav: NavStack, chat: ChatViewModel, onDone: () -> Unit) = LaunchedEffect(pressed) {
    if (pressed == null) return@LaunchedEffect
    if (!settingUp) when (pressed) {
        KeyShortcut.NewChat -> { chat.newChatToWriteIn(); nav.reset() }
        KeyShortcut.Search -> { nav.reset(); SearchNow.ask() }
        KeyShortcut.Settings -> if (nav.current !is AppRoute.Settings) nav.push(AppRoute.Settings())
        KeyShortcut.Stop -> chat.stopAll()
    }
    onDone()
}
