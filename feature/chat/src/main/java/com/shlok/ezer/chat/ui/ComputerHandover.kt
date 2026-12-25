package com.shlok.ezer.chat.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerSheet
import com.shlok.ezer.ui.components.tapPaths
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

/** Null while there is nothing to offer: no chat yet, or a computer already has it. */
internal fun ChatViewModel.offerToComputer(ui: ChatUi): (() -> Unit)? {
    val id = ui.conversationId ?: return null
    val handovers = handovers ?: return null
    return { handovers.offer(id) }
}

/** Ezer works on it again, starting with what waited in line. */
private fun ChatViewModel.takeBackFromComputer(id: String) {
    if (handovers?.takeBack(id) == true) actions.drainFollowUps(id)
}

/** Says that a computer works on this chat. Writing in the chat takes it back too. */
@Composable
internal fun ComputerNotice(vm: ChatViewModel, ui: ChatUi) {
    val handovers = vm.handovers ?: return
    val state by handovers.state.collectAsStateWithLifecycle()
    val id = ui.conversationId
    ComputerBanner(id?.let { state.held[it] }?.label) { if (id != null) vm.takeBackFromComputer(id) }
}

@Composable
internal fun ComputerBanner(holder: String?, onTakeBack: () -> Unit) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    // The name stays while the notice folds away.
    var last by remember { mutableStateOf(holder) }
    if (holder != null) last = holder
    AnimatedVisibility(
        holder != null, Modifier.padding(bottom = 6.dp),
        enter = if (reduce) EnterTransition.None else expandVertically(EzerMotion.standard(false)) + fadeIn(),
        exit = if (reduce) ExitTransition.None else shrinkVertically(EzerMotion.standard(false)) + fadeOut(),
    ) {
        Row(
            Modifier.fillMaxWidth().clip(EzerShapes.Card).background(c.fill).padding(start = 16.dp).testTag("computer-notice"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f).padding(vertical = 10.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Text(S.chat.onComputer(name = last.orEmpty()), style = EzerType.BodyStrong, color = c.ink)
                Text(S.chat.onComputerNote, style = EzerType.Caption, color = c.ink3)
            }
            Box(
                Modifier.heightIn(min = EzerSize.Touch).clip(EzerShapes.Pill)
                    .clickable(role = Role.Button, enabled = holder != null, onClick = onTakeBack).testTag("computer-back").padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) { Text(S.chat.onComputerBack, style = EzerType.Label, color = c.accent) }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun ToComputerSheet(onDismiss: () -> Unit) = EzerSheet(onDismissRequest = onDismiss) { ToComputerContent() }

@Composable
internal fun ToComputerContent() {
    val c = EzerTheme.colors
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    Column(
        Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().navigationBarsPadding()
            .padding(horizontal = EzerTheme.rowInset).padding(bottom = 16.dp).testTag("to-computer"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(S.chat.toComputer, Modifier.semantics { heading() }, style = EzerType.Heading, color = c.ink)
        Text(S.chat.toComputerSay, style = EzerType.Body, color = c.ink2)
        Text(
            S.chat.toComputerWords, Modifier.fillMaxWidth().clip(EzerShapes.Card).background(c.fill).padding(16.dp),
            style = EzerType.BodyStrong, color = c.ink,
        )
        EzerButton(if (copied) S.chat.toComputerCopied else S.chat.toComputerCopy, {
            copyMessage(context, S.chat.toComputerWords)
            copied = true
        }, Modifier.fillMaxWidth().testTag("to-computer-copy"))
        Text(tapPaths(S.chat.toComputerNote), style = EzerType.Caption, color = c.ink3)
    }
}
