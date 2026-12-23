package com.shlok.ezer.chat.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.shlok.ezer.cap.sandbox.WorkspaceKey
import com.shlok.ezer.core.miniapp.MiniAppMark
import com.shlok.ezer.settings.Problem

/** Pages and actions of other features that the chat shows. The app fills them in. */
class ChatSlots(
    val miniAppCards: @Composable (marks: List<MiniAppMark>) -> Unit = {},
    val exportDialog: @Composable (conversationId: String, title: String, onDismiss: () -> Unit) -> Unit = { _, _, _ -> },
    val onOpenTerminal: (conversationId: String, title: String?) -> Unit = { _, _ -> },
    val onOpenProjectTerminal: (project: WorkspaceKey, title: String?) -> Unit = { _, _ -> },
    val problemTitle: (Problem) -> String = { "" },
)

val LocalChatSlots = staticCompositionLocalOf { ChatSlots() }
