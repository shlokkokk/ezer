package com.shlok.ezer.voicecall.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.shlok.ezer.ui.components.BackupNotice
import com.shlok.ezer.ui.theme.EzerSpace
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.voicecall.VoiceCallSession

/** Which model failed and which one the call connects to now. Stopping it leaves the call at the error. */
@Composable
internal fun SwitchNotice(session: VoiceCallSession) {
    val switching by session.switching.collectAsStateWithLifecycle()
    BackupNotice(
        switching?.let { it.failed to it.next }, session::stopSwitching,
        Modifier.padding(horizontal = EzerTheme.rowInset, vertical = EzerSpace.S8),
    )
}
