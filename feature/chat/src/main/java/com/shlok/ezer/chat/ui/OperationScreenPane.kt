package com.shlok.ezer.chat.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.components.BarIconButton
import com.shlok.ezer.ui.components.TopBar
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.strings.chat

internal val LocalOperationScreenDocked = staticCompositionLocalOf { false }

@Composable
internal fun OperationScreenPane(frame: Bitmap?, mode: PipMode, onConversations: () -> Unit, onClose: () -> Unit,
    modifier: Modifier = Modifier, imageModifier: Modifier = Modifier, controls: (@Composable () -> Unit)? = null,
    titleModifier: Modifier = Modifier, statusText: String? = null, onViewport: (Int, Int) -> Unit = { _, _ -> }) {
    val colors = EzerTheme.colors
    val status = when (mode) {
        PipMode.Running -> S.taskEngine.running
        PipMode.NeedsYou -> S.taskEngine.screensNeedsYou
        PipMode.Done -> S.taskEngine.done
    }
    Column(modifier.fillMaxSize().background(colors.bg).imePadding().testTag("operation-screen-pane")) {
        TopBar(
            S.chat.pipScreen,
            left = EzerIcons.Menu, leftLabel = S.chat.menu, onLeft = onConversations,
            subtitle = statusText ?: status,
            titleModifier = titleModifier,
            subtitleColor = if (mode == PipMode.NeedsYou) colors.warn else colors.ok,
            right = {
                BarIconButton(EzerIcons.EyeOff, S.chat.screensHidePreview, onClose)
            },
        )
        Box(Modifier.weight(1f).fillMaxSize().padding(4.dp).onSizeChanged { onViewport(it.width, it.height) }.testTag("operation-screen-viewport"), contentAlignment = Alignment.Center) {
            if (frame != null) {
                val image = remember(frame) { frame.asImageBitmap() }
                Image(image, S.chat.pipScreen, Modifier.fillMaxSize().then(imageModifier).testTag("operation-screen-frame"),
                    contentScale = ContentScale.Fit)
            } else {
                Text(S.chat.screensWaiting, style = EzerType.Hint, color = colors.ink3)
            }
        }
        controls?.invoke()
    }
}
