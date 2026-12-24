package com.shlok.ezer.voicecall.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.voice.R
import com.shlok.ezer.i18n.elapsedClock
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voicecall.VoiceCallState

@Composable
fun VoiceCallController.liveCall(): VoiceCallHolder? {
    val call = (stage as? VoiceCallStage.InCall)?.call ?: return null
    val state by call.session.state.collectAsState()
    return call.takeIf { state !is VoiceCallState.Ended }
}

@Composable
fun VoiceCallBar(call: VoiceCallHolder, onClick: () -> Unit) {
    val c = EzerTheme.colors
    val state by call.session.state.collectAsState()
    val startedAt = (state as? VoiceCallState.Active)?.startedAt
    val clock by produceState("", startedAt) {
        if (startedAt == null) return@produceState
        while (true) {
            value = elapsedClock(System.currentTimeMillis() - startedAt)
            kotlinx.coroutines.delay(500)
        }
    }
    Row(
        Modifier.fillMaxWidth().background(c.ok).clickable(role = Role.Button, onClick = onClick)
            .statusBarsPadding().height(36.dp).padding(horizontal = 16.dp).testTag("voicecall-bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(EzerIcons.Wave, null, Modifier.size(15.dp), tint = Color.White)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.voicecall_bar), style = EzerType.Label, color = Color.White, maxLines = 1)
        if (clock.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(clock, style = EzerType.Label, color = Color.White.copy(alpha = 0.85f), maxLines = 1)
        }
    }
}
