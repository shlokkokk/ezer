package com.shlok.ezer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.shlok.ezer.chat.ui.AttachmentMessage
import com.shlok.ezer.chat.ui.ChatSlots
import com.shlok.ezer.chat.ui.ScreenCopy
import com.shlok.ezer.export.ExportConversationDialog
import com.shlok.ezer.miniapp.ui.MiniAppCards
import com.shlok.ezer.platform.findActivity
import com.shlok.ezer.settings.ui.StatusCopy
import com.shlok.ezer.ui.terminal.TerminalLauncher

@Composable
internal fun rememberEzerChatSlots(): ChatSlots {
    val context = LocalContext.current
    return remember(context) {
        ChatSlots(
            miniAppCards = { marks -> MiniAppCards(marks) },
            exportDialog = { id, title, onDismiss ->
                ExportConversationDialog(id, title, onDismiss, plainText = { ScreenCopy.plain(AttachmentMessage.plain(it)) })
            },
            onOpenTerminal = { id, title -> context.findActivity()?.let { TerminalLauncher.open(it, id, title) } },
            onOpenProjectTerminal = { key, title -> context.findActivity()?.let { TerminalLauncher.openWorkspace(it, key, title) } },
            problemTitle = { StatusCopy.banner(it).title },
        )
    }
}
