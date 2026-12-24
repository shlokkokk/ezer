package com.shlok.ezer.chat.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.strings.design
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

/** Below a changed message: "Edited" opens what it said before, and "Answer again" is there while the answer is the old one. */
@Composable
internal fun EditedLine(key: String, history: List<String>, answerIsOld: Boolean, turnIndex: Int, maxWidth: Dp) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    val context = LocalContext.current
    val answerAgain = LocalResendEditedTurn.current?.takeIf { answerIsOld && turnIndex >= 0 }
    var open by rememberSaveable(key, history.size) { mutableStateOf(false) }
    Row {
        if (answerAgain != null) Text(
            S.chat.editedResend,
            Modifier.clip(EzerShapes.Pill).clickable(role = Role.Button) { answerAgain(turnIndex) }
                .padding(horizontal = 8.dp, vertical = 6.dp).testTag("user-edited-resend-$turnIndex"),
            style = EzerType.Hint, color = c.ink2,
        )
        Text(
            if (open) S.chat.hideEdits else S.chat.editedBadge,
            Modifier.clip(EzerShapes.Pill)
                .then(if (history.isEmpty()) Modifier else Modifier.clickable(role = Role.Button) { open = !open })
                .padding(horizontal = 8.dp, vertical = 6.dp).testTag("user-edited-history-$turnIndex"),
            style = EzerType.Hint, color = c.ink3,
        )
    }
    AnimatedVisibility(
        open && history.isNotEmpty(),
        enter = expandVertically(EzerMotion.standard(reduce), Alignment.Top) + fadeIn(EzerMotion.quick(reduce)),
        exit = shrinkVertically(EzerMotion.standard(reduce), Alignment.Top) + fadeOut(EzerMotion.quick(reduce)),
    ) {
        val tallest = with(androidx.compose.ui.platform.LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } * 0.28f
        Column(
            Modifier.widthIn(max = maxWidth).heightIn(max = tallest).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // The newest first: it is what the message said just before.
            history.asReversed().forEach { before ->
                val words = EditableMessageParts.parse(before).words.ifBlank { before }
                Text(
                    words,
                    Modifier.clip(EzerShapes.UserBubble).border(1.dp, c.edge, EzerShapes.UserBubble)
                        .clickable(onClickLabel = S.design.chatCopy) { copyMessage(context, words) }
                        .padding(horizontal = 13.dp, vertical = 8.dp),
                    style = EzerType.Caption, color = c.ink3,
                )
            }
        }
    }
}
