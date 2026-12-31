package com.shlok.ezer.chat.ui

import com.shlok.ezer.ui.components.rememberAsk
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.ui.components.BarIconButton
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

/** Whether a task of another chat than [shown] waits for the user. */
@Composable
internal fun ChatViewModel.anotherChatWaits(shown: String?): Boolean = waitingChats.collectAsStateWithLifecycle().value.any { it != shown }

/** A task at work: what it is doing now, and a way to stop it without opening it. */
@Composable
internal fun LiveRow(item: DrawerConversation, onOpen: () -> Unit, onStop: (() -> Unit)?, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    val ask = rememberAsk()
    Row(
        modifier.drawerArrives().padding(horizontal = DrawerRowOuter + 4.dp, vertical = 4.dp).fillMaxWidth()
            .clip(EzerShapes.Card).border(1.dp, c.edge, EzerShapes.Card)
            .clickable(role = Role.Button, onClick = onOpen).testTag("conversation-row")
            .heightIn(min = 64.dp).padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(if (item.waiting) c.warnSolid else c.accent, CircleShape))
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp)) {
            Text(item.title, style = EzerType.Body.copy(fontWeight = FontWeight.Medium), color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // The next step pushes the last one up, so a change is noticed without anything blinking.
            AnimatedContent(
                item.subtitle, Modifier.padding(top = 2.dp),
                transitionSpec = {
                    if (reduce) ContentTransform(fadeIn(snap()), fadeOut(snap()))
                    else ContentTransform(
                        slideInVertically(EzerMotion.standard<IntOffset>(false)) { it } + fadeIn(EzerMotion.quick(false)),
                        slideOutVertically(EzerMotion.standard<IntOffset>(false)) { -it } + fadeOut(EzerMotion.quick(false)),
                        sizeTransform = SizeTransform(clip = true),
                    )
                }, label = "live-step",
            ) { step -> Text(step, Modifier.fillMaxWidth(), style = EzerType.Hint, color = if (item.waiting) c.warn else c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        if (onStop != null) BarIconButton(EzerIcons.Stop, S.chat.drawerLiveStop(title = item.title), { ask(stopTaskQuestion(item.title), onStop) }, modifier = Modifier.testTag("drawer-live-stop"))
    }
}
