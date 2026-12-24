package com.shlok.ezer.mcp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.chat.ChatTitleFormat
import com.shlok.ezer.chat.ConversationSummary
import com.shlok.ezer.i18n.conversationTime
import com.shlok.ezer.chat.originLabel
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.mcp

@Composable
internal fun ExternalConversationsScreen(
    conversations: List<ConversationSummary>,
    onOpen: ((String) -> Unit)?,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val now = System.currentTimeMillis()
    PageScaffold(S.mcp.externalTitle, onBack) {
        GroupCard(Modifier.testTag("external-conversations"), note = S.mcp.externalFoot) {
            if (conversations.isEmpty()) ListRow(null, S.mcp.externalEmpty, first = true)
            conversations.forEachIndexed { i, s ->
                val sub = listOfNotNull(originLabel(s.origin), s.updatedAt.takeIf { it != 0L }?.let { conversationTime(it, now) }).joinToString(" · ")
                ListRow(
                    null, ChatTitleFormat.plainTitle(s.title), sub, first = i == 0, titleMaxLines = 1,
                    onClick = onOpen?.let { open -> { open(s.id) } },
                    modifier = Modifier.testTag("external-conversation-$i"),
                )
            }
        }
    }
}

internal fun externalConversations(all: List<ConversationSummary>): List<ConversationSummary> =
    all.filter { it.origin != null }.sortedByDescending { it.updatedAt }
