package com.shlok.ezer.calls.ui

import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.components.Question
import android.media.MediaPlayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.calls.CallRecordings
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.calls

internal class CallRecordingAccess(
    val exists: (String) -> Boolean,
    
    val open: (String, File) -> File?,
    val delete: suspend (String) -> Unit,
)

@Composable
internal fun CallRecordingPlayer(id: String, access: CallRecordingAccess) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var present by remember(id) { mutableStateOf(access.exists(id)) }
    var player by remember(id) { mutableStateOf<MediaPlayer?>(null) }
    var loading by remember(id) { mutableStateOf(false) }
    val temp = remember(id) { CallRecordings.playbackCopy(context) }
    fun stop() {
        player?.runCatching { stop(); release() }
        player = null
        temp.delete()
    }
    DisposableEffect(id) { onDispose { stop() } }
    if (!present) return
    val ask = rememberAsk()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        EzerButton(
            text = (if (player != null) S.calls.recordingStop else S.calls.recordingPlay),
            onClick = {
                if (player != null) stop()
                else if (!loading) scope.launch {
                    loading = true
                    // The page can be left meanwhile. The readable copy must not outlive it.
                    val file = try {
                        withContext(Dispatchers.IO) { runCatching { access.open(id, temp) }.getOrNull() }
                    } catch (e: CancellationException) {
                        temp.delete()
                        throw e
                    }
                    loading = false
                    if (file == null) { temp.delete(); present = access.exists(id); return@launch }
                    player = runCatching {
                        MediaPlayer().apply {
                            setDataSource(file.path)
                            setOnCompletionListener { stop() }
                            prepare()
                            start()
                        }
                    }.getOrNull()
                    if (player == null) temp.delete()
                }
            },
            enabled = !loading,
            kind = ButtonKind.Tonal,
            size = ButtonSize.Small,
            modifier = Modifier.weight(1f).testTag("call-record-recording-play"),
        )
        EzerButton(
            text = S.calls.recordingDelete,
            onClick = {
                ask(Question(S.calls.recordingDeleteTitle, S.calls.recordingDeleteBody, S.calls.recordingDelete)) {
                    stop()
                    scope.launch { access.delete(id); present = false }
                }
            },
            kind = ButtonKind.Text,
            size = ButtonSize.Small,
            modifier = Modifier.weight(1f).testTag("call-record-recording-delete"),
        )
    }
}
