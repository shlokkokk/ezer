package com.shlok.ezer.chat.ui

import androidx.compose.foundation.layout.fillMaxWidth
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.EzerShapes
import androidx.compose.ui.unit.Dp
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.settings.RecommendedTask
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalTime

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmptyState(
    conversation: String?,
    modifier: Modifier = Modifier,
    sides: Dp = EzerTheme.dims.margin,
    reduceMotion: Boolean = false,
    
    fieldFocused: Boolean = false,
    onPick: (RecommendedTask) -> Unit,
) {
    val context = LocalContext.current
    val hour = remember(conversation) { LocalTime.now().hour }
    val seed = remember(conversation) { System.nanoTime() }
    val ideas by produceState(emptyList<Idea>(), seed) {
        value = withContext(Dispatchers.IO) { loadEmptyIdeas(context, kotlin.random.Random(seed)) }
    }
    val keyboardStaying = WindowInsets.imeAnimationTarget.getBottom(LocalDensity.current) > 0
    val typing = fieldFocused && keyboardStaying
    EmptyPage(ChatCopy.greeting(hour), ideas, showIdeas = !typing, modifier, sides, reduceMotion) { idea ->
        PromoSeen.mark(context, idea.promoId ?: PromoSeen.TRIED)
        onPick(idea.task)
    }
}

@Composable
internal fun EmptyPage(
    greeting: String,
    ideas: List<Idea>,
    showIdeas: Boolean,
    modifier: Modifier = Modifier,
    sides: Dp = EzerTheme.dims.margin,
    reduceMotion: Boolean = false,
    onPick: (Idea) -> Unit,
) {
    val c = EzerTheme.colors
    Column(
        modifier.fillMaxSize().padding(horizontal = sides),
        // Close to the thumb and the message box, not floating in the middle.
        verticalArrangement = Arrangement.Bottom,
    ) {
        val style = EzerType.LargeTitle.copy(fontSize = EzerTheme.dims.pageTitle)
        Text(greeting, style = style, color = c.ink3)
        Text(ChatCopy.EMPTY_PROMPT, Modifier.padding(bottom = 12.dp), style = style, color = c.ink)
        AnimatedVisibility(
            visible = showIdeas && ideas.isNotEmpty(),
            enter = if (reduceMotion) EnterTransition.None else fadeIn(tween(240, easing = EzerMotion.Decelerate)) + expandVertically(tween(320, easing = EzerMotion.Decelerate)),
            exit = if (reduceMotion) ExitTransition.None else fadeOut(tween(160)) + shrinkVertically(tween(320, easing = EzerMotion.Decelerate)),
        ) {
            Column(Modifier.padding(bottom = 8.dp)) {
                ideas.forEach { idea ->
                    IdeaRow(idea) {
                        onPick(idea)
                    }
                }
            }
        }
    }
}

@Composable
private fun IdeaRow(idea: Idea, onClick: () -> Unit) {
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(EzerShapes.Chip)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp)
            .testTag("empty-idea"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(idea.icon, null, Modifier.size(22.dp), tint = c.ink3)
        Text(idea.task.title, Modifier.weight(1f), style = EzerType.Body, color = c.ink, maxLines = 4, overflow = TextOverflow.Ellipsis)
    }
}
