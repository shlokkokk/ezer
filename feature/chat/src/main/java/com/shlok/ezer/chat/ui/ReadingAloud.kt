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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.strings.design
import com.shlok.ezer.ui.MarkdownModel
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voice.VoicePlayback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The message that is being read out, until its last word is spoken. */
internal class ReadingAloud(
    private val scope: CoroutineScope, private val playback: StateFlow<VoicePlayback>, private val stopVoice: () -> Unit,
) {
    data class Now(val key: String, val text: String)

    private val _now = MutableStateFlow<Now?>(null)
    val now: StateFlow<Now?> = _now.asStateFlow()
    private var job: Job? = null

    /** [read] comes back once the last part has been handed to the player. */
    fun start(key: String, text: String, failed: (Exception) -> Unit, read: suspend (String) -> Unit) {
        job?.cancel()
        val mine = Now(key, text)
        _now.value = mine
        job = scope.launch {
            try {
                read(text)
                val end = playback.first { it !is VoicePlayback.Loading && it !is VoicePlayback.Playing }
                if (end is VoicePlayback.Error) failed(IllegalStateException(end.message))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(e)
            } finally {
                _now.compareAndSet(mine, null)
            }
        }
    }

    fun stop() {
        forget()
        stopVoice()
    }

    /** Something else takes the player. */
    fun forget() {
        job?.cancel()
        job = null
        _now.value = null
    }
}

/** Says what is being read and stops it. */
@Composable
internal fun ReadingBar(now: ReadingAloud.Now?, loading: Boolean, onStop: () -> Unit, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    // The text stays while the bar folds away.
    var last by remember { mutableStateOf(now) }
    if (now != null) last = now
    AnimatedVisibility(
        now != null, modifier,
        enter = if (reduce) EnterTransition.None else expandVertically(EzerMotion.standard(false)) + fadeIn(),
        exit = if (reduce) ExitTransition.None else shrinkVertically(EzerMotion.standard(false)) + fadeOut(),
    ) {
        val shown = last ?: return@AnimatedVisibility
        val words = remember(shown.text) { ChatCopy.plainTitle(MarkdownModel.toPlainText(shown.text)) }
        Row(
            Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(EzerShapes.Card).background(c.fill).padding(start = 16.dp).testTag("reading-bar"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(EzerIcons.Sound, null, Modifier.size(20.dp), tint = c.accent)
            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                Text(
                    if (loading) S.chat.readingStarts else S.chat.readingNow, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = EzerType.BodyStrong, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(words, style = EzerType.Caption, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(EzerShapes.Pill)
                    .clickable(role = Role.Button, enabled = now != null, onClick = onStop).testTag("reading-stop").padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) { Text(S.design.chatAudioStop, style = EzerType.Label, color = c.accent) }
        }
    }
}

@Composable
internal fun ReadingNotice(vm: ChatViewModel) {
    val now by vm.reading.collectAsStateWithLifecycle()
    val playback by vm.voice.collectAsStateWithLifecycle()
    ReadingBar(now, loading = playback !is VoicePlayback.Playing, onStop = vm::stopSpeaking)
}
